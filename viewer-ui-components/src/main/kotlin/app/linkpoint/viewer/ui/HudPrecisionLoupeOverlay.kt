package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveHudOverlayBadgeColors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val HUD_LOUPE_ZOOM_FACTOR = 4f
private val HUD_LOUPE_DIAMETER_DP = 144.dp
private val HUD_LOUPE_OFFSET_ABOVE_FINGER_DP = 96.dp
private val HUD_LOUPE_EDGE_MARGIN_DP = 12.dp
private val HUD_LOUPE_CYBERPUNK_CROSSHAIR_HALO_PAD_DP = 2.dp

/**
 * Resolved stroke and optional backing contrast halo tokens for the projected full-lens crosshair
 * inside [HudPrecisionLoupeOverlay].
 */
@Immutable
data class HudLoupeCrosshairStyle(
    val strokeColor: Color,
    val haloColor: Color?,
    val strokeWidth: Dp,
    val haloPad: Dp,
)

/**
 * Pure resolver for [HudPrecisionLoupeOverlay]'s projected crosshair lines.
 *
 * - In Cyberpunk mode (`radialHudChrome.useOctagonGeometry`), the crosshair uses an opaque primary
 *   foreground stroke backed by a WCAG-verified contrast halo (`>= look.chromeFloor`) and honors
 *   the `2.dp` High Contrast hairline floor via [resolveTacticalStrokeTokens].
 * - In wireframe chrome packs ([ResolvedLook.usesWireframeChromePolicy], i.e. Brutalist and
 *   Terminal CRT), the crosshair uses an opaque primary stroke (`alpha = 1f`) sized via
 *   [resolveThemedCanvasStrokeWidth] (`1.dp` standard, `>= 2.dp` High Contrast) with no halo.
 * - Other non-Cyberpunk themes retain the existing unbacked `1.dp` translucent primary crosshair.
 */
fun resolveHudLoupeCrosshairStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors,
): HudLoupeCrosshairStyle {
    if (look.radialHudChrome.useOctagonGeometry) {
        val strokeColor = colorScheme.primary.copy(alpha = 1f)
        val haloColor = ColorContrast.bestOnColor(
            container = strokeColor,
            preferred = extra.reticleHalo,
            alternate = colorScheme.surface,
            minRatio = look.chromeFloor,
        )
        return HudLoupeCrosshairStyle(
            strokeColor = strokeColor,
            haloColor = haloColor,
            strokeWidth = resolveTacticalStrokeTokens(look.highContrast).loupeCrosshair,
            haloPad = HUD_LOUPE_CYBERPUNK_CROSSHAIR_HALO_PAD_DP,
        )
    }
    if (look.usesWireframeChromePolicy) {
        return HudLoupeCrosshairStyle(
            strokeColor = colorScheme.primary.copy(alpha = 1f),
            haloColor = null,
            strokeWidth = resolveThemedCanvasStrokeWidth(look, 1.dp),
            haloPad = 0.dp,
        )
    }
    return HudLoupeCrosshairStyle(
        strokeColor = colorScheme.primary.copy(alpha = 0.78f),
        haloColor = null,
        strokeWidth = 1.dp,
        haloPad = 0.dp,
    )
}

/**
 * Resolved fill, stroke, and stroke-width tokens for the fingertip touch-point ring and inner
 * projected reticle inside [HudPrecisionLoupeOverlay].
 */
@Immutable
data class HudLoupeRingAndReticleStyle(
    val fingerRingFillColor: Color?,
    val fingerRingStrokeColor: Color,
    val fingerRingStrokeWidth: Dp,
    val reticleFillColor: Color?,
    val reticleStrokeColor: Color,
    val reticleStrokeWidth: Dp,
)

/**
 * Pure resolver for [HudPrecisionLoupeOverlay]'s fingertip ring and inner projected reticle.
 *
 * Wireframe chrome packs ([ResolvedLook.usesWireframeChromePolicy], i.e. Brutalist and Terminal
 * CRT) omit translucent `0.16f` / `0.22f` interior washes and draw opaque primary strokes sized
 * via [resolveThemedCanvasStrokeWidth] (`1.dp` standard, `>= 2.dp` High Contrast). Non-wireframe
 * packs keep their existing translucent washes and stroke widths.
 */
fun resolveHudLoupeRingAndReticleStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): HudLoupeRingAndReticleStyle {
    val tacticalStrokes = resolveTacticalStrokeTokens(look.highContrast)
    if (look.usesWireframeChromePolicy) {
        val opaquePrimary = colorScheme.primary.copy(alpha = 1f)
        return HudLoupeRingAndReticleStyle(
            fingerRingFillColor = null,
            fingerRingStrokeColor = opaquePrimary,
            fingerRingStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp),
            reticleFillColor = null,
            reticleStrokeColor = opaquePrimary,
            reticleStrokeWidth = resolveThemedCanvasStrokeWidth(look, tacticalStrokes.loupeInnerReticle),
        )
    }
    val fingerRingFillColor = colorScheme.primary.copy(alpha = 0.16f)
    val fingerRingStrokeColor = colorScheme.primary.copy(alpha = 0.78f)
    val reticleFillColor = colorScheme.primary.copy(alpha = 0.22f)
    return HudLoupeRingAndReticleStyle(
        fingerRingFillColor = fingerRingFillColor,
        fingerRingStrokeColor = fingerRingStrokeColor,
        fingerRingStrokeWidth = 2.dp,
        reticleFillColor = reticleFillColor,
        reticleStrokeColor = colorScheme.primary,
        reticleStrokeWidth = tacticalStrokes.loupeInnerReticle,
    )
}

/**
 * Pure-Kotlin geometry solver for placing the 4x circular HUD loupe above the fingertip while
 * keeping both the loupe and its attached action pill cleanly inside the safe-area viewport and
 * foldable hinge-safe half-pane bounds.
 */
fun computeHudLoupeCenterPx(
    fingerX: Float,
    fingerY: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    loupeRadiusPx: Float,
    offsetAboveFingerPx: Float,
    edgeMarginPx: Float,
    pillClearancePx: Float,
    safeInsetLeftPx: Float = 0f,
    safeInsetTopPx: Float = 0f,
    safeInsetRightPx: Float = 0f,
    safeInsetBottomPx: Float = 0f,
    posture: WindowPostureState = WindowPostureState.FLAT,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    density: Float = 1f,
    containerOriginXPx: Float = 0f,
    containerOriginYPx: Float = 0f,
    horizontalHalfExtentPx: Float = loupeRadiusPx,
    topCenterClearanceWidthPx: Float = 0f,
    topCenterClearanceStartOffsetPx: Float = 0f,
    topCenterClearanceHeightPx: Float = 0f,
): Pair<Float, Float> {
    val safeW = viewportWidthPx.coerceAtLeast(1f)
    val safeH = viewportHeightPx.coerceAtLeast(1f)
    val safePane = resolveRadialMenuSafePane(
        tapXPx = fingerX,
        tapYPx = fingerY,
        viewportWidthPx = safeW,
        viewportHeightPx = safeH,
        posture = posture,
        layoutDirection = layoutDirection,
        density = density,
        containerOriginXPx = containerOriginXPx,
        containerOriginYPx = containerOriginYPx,
    )
    val paneLeft = safePane.leftPx.coerceIn(0f, safeW)
    val paneRight = safePane.rightPx.coerceIn(paneLeft, safeW)
    val paneTop = safePane.topPx.coerceIn(0f, safeH)
    val paneBottom = safePane.bottomPx.coerceIn(paneTop, safeH)

    val boundLeft = maxOf(safeInsetLeftPx.coerceIn(0f, safeW), paneLeft).coerceAtMost(paneRight)
    val boundRight = minOf(safeW - safeInsetRightPx.coerceIn(0f, safeW), paneRight).coerceAtLeast(boundLeft)
    val boundTop = maxOf(safeInsetTopPx.coerceIn(0f, safeH), paneTop).coerceAtMost(paneBottom)
    val boundBottom = minOf(safeH - safeInsetBottomPx.coerceIn(0f, safeH), paneBottom).coerceAtLeast(boundTop)

    val safeCenterX = (boundLeft + boundRight) * 0.5f
    val effectiveHalfWidthPx = maxOf(loupeRadiusPx, horizontalHalfExtentPx).coerceAtLeast(0f)
    val minX = (boundLeft + effectiveHalfWidthPx + edgeMarginPx).coerceAtMost(safeCenterX)
    val maxX = (boundRight - effectiveHalfWidthPx - edgeMarginPx).coerceAtLeast(minX)
    val safeFingerX = fingerX.takeIf { it.isFinite() } ?: safeCenterX
    val centerX = safeFingerX.coerceIn(minX, maxX)

    val effectiveBoundTop = resolveRegionalTopCenterExclusionClampPx(
        baseSafeTopPx = boundTop,
        overlayLeftPx = centerX - effectiveHalfWidthPx,
        overlayRightPx = centerX + effectiveHalfWidthPx,
        containerWidthPx = safeW,
        centerOccupiedWidthPx = topCenterClearanceWidthPx,
        centerClearanceTopPx = topCenterClearanceHeightPx,
        contentStartOffsetPx = topCenterClearanceStartOffsetPx,
        layoutDirection = layoutDirection,
    ).coerceAtMost(paneBottom)
    val safeCenterY = (effectiveBoundTop + boundBottom) * 0.5f
    val minY = (effectiveBoundTop + loupeRadiusPx + edgeMarginPx).coerceAtMost(safeCenterY)
    val maxY = (boundBottom - loupeRadiusPx - pillClearancePx - edgeMarginPx).coerceAtLeast(minY)
    val safeFingerY = fingerY.takeIf { it.isFinite() } ?: safeCenterY
    val desiredY = safeFingerY - offsetAboveFingerPx
    val centerY = if (desiredY >= minY) {
        desiredY.coerceIn(minY, maxY)
    } else {
        (safeFingerY + offsetAboveFingerPx).coerceIn(minY, maxY)
    }
    return centerX to centerY
}

/**
 * Computed bitmap crop, destination bounds, and lens-local crosshair projection for the 4x HUD
 * precision loupe.
 */
data class HudLoupeProjection(
    val srcOffset: IntOffset,
    val srcSize: IntSize,
    val dstOffset: IntOffset,
    val dstSize: IntSize,
    val crosshairOffset: Offset,
)

/**
 * Pure-Kotlin solver that computes an unclamped source window centered on (`reticleX`, `reticleY`),
 * clips it to bitmap bounds (`srcOffset`, `srcSize`), maps the valid in-bounds region to lens
 * destination bounds (`dstOffset`, `dstSize`), and projects the crosshair so the target stays
 * centered inside the circular lens with zero aiming drift even at viewport edges and corners.
 */
fun computeHudLoupeProjection(
    reticleX: Float,
    reticleY: Float,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    bitmapWidthPx: Int,
    bitmapHeightPx: Int,
    lensWidthPx: Float,
    lensHeightPx: Float,
    zoomFactor: Float = HUD_LOUPE_ZOOM_FACTOR,
): HudLoupeProjection {
    val safeViewportW = viewportWidthPx.coerceAtLeast(1f)
    val safeViewportH = viewportHeightPx.coerceAtLeast(1f)
    val safeBmpW = bitmapWidthPx.coerceAtLeast(1)
    val safeBmpH = bitmapHeightPx.coerceAtLeast(1)
    val safeLensW = lensWidthPx.coerceAtLeast(1f)
    val safeLensH = lensHeightPx.coerceAtLeast(1f)
    val safeZoom = zoomFactor.coerceAtLeast(1f)

    val normX = (reticleX / safeViewportW).coerceIn(0f, 1f)
    val normY = (reticleY / safeViewportH).coerceIn(0f, 1f)
    val targetBmpX = normX * safeBmpW
    val targetBmpY = normY * safeBmpH

    val windowW = (safeBmpW / safeZoom * (safeLensW / safeViewportW))
        .coerceIn(1f, safeBmpW.toFloat())
    val windowH = (safeBmpH / safeZoom * (safeLensH / safeViewportH))
        .coerceIn(1f, safeBmpH.toFloat())
    val winLeft = targetBmpX - windowW * 0.5f
    val winTop = targetBmpY - windowH * 0.5f

    val srcLeft = floor(winLeft).toInt().coerceIn(0, safeBmpW - 1)
    val srcRight = ceil(winLeft + windowW).toInt().coerceIn(srcLeft + 1, safeBmpW)
    val srcTop = floor(winTop).toInt().coerceIn(0, safeBmpH - 1)
    val srcBottom = ceil(winTop + windowH).toInt().coerceIn(srcTop + 1, safeBmpH)
    val srcWidth = srcRight - srcLeft
    val srcHeight = srcBottom - srcTop

    val dstLeft = ((srcLeft - winLeft) / windowW * safeLensW).roundToInt()
    val dstRight = ((srcRight - winLeft) / windowW * safeLensW).roundToInt()
    val dstTop = ((srcTop - winTop) / windowH * safeLensH).roundToInt()
    val dstBottom = ((srcBottom - winTop) / windowH * safeLensH).roundToInt()
    val dstWidth = (dstRight - dstLeft).coerceAtLeast(1)
    val dstHeight = (dstBottom - dstTop).coerceAtLeast(1)

    val crosshairX = dstLeft + (targetBmpX - srcLeft) / srcWidth.toFloat() * dstWidth
    val crosshairY = dstTop + (targetBmpY - srcTop) / srcHeight.toFloat() * dstHeight

    return HudLoupeProjection(
        srcOffset = IntOffset(srcLeft, srcTop),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = IntOffset(dstLeft, dstTop),
        dstSize = IntSize(dstWidth, dstHeight),
        crosshairOffset = Offset(crosshairX, crosshairY),
    )
}

/**
 * Floating 4x circular HUD precision magnifier overlay over a frozen `WorldSurfaceView` bitmap.
 *
 * Renders:
 * - A 4x magnified circular viewport lens offset above the fingertip with a `4x` badge and fine
 *   projected crosshair reticle.
 * - A subtle touch-point ring at the active finger coordinate.
 * - A slim translucent pill directly below the loupe showing "Release to Tap" and a "Pin Macro"
 *   toggle button.
 */
@Composable
fun HudPrecisionLoupeOverlay(
    snapshotBitmap: Bitmap?,
    reticleX: Float,
    reticleY: Float,
    pinOnRelease: Boolean,
    onTogglePinOnRelease: () -> Unit,
    modifier: Modifier = Modifier,
    safeAreaInsets: WindowInsets = WindowInsets.safeDrawing,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowPosture = LocalWindowPosture.current
    var containerOriginInWindow by remember { mutableStateOf(IntOffset.Zero) }
    var measuredGroupWidthPx by remember { mutableIntStateOf(0) }
    var measuredActionPillHeightPx by remember { mutableIntStateOf(0) }
    val imageBitmap = remember(snapshotBitmap) {
        snapshotBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val loupeDesc = stringResource(UiComponentsR.string.world_hud_loupe_overlay_cd)
    val badgeLabel = stringResource(ViewerResourceBridge.stringResByName("world_hud_loupe_zoom_badge", "4x"))
    val uncoveredSafeDrawingSides = resolveWorldHudSafeDrawingSides(
        shellOverlayInsets = shellOverlayInsets,
        layoutDirection = layoutDirection,
    )
    val filteredSafeAreaInsets = uncoveredSafeDrawingSides?.let { safeAreaInsets.only(it) }
    val safeInsetLeftPx = (
        (filteredSafeAreaInsets?.getLeft(density, layoutDirection)?.toFloat() ?: 0f) +
            with(density) { shellOverlayInsets.calculateLeftPadding(layoutDirection).toPx() }
        ).coerceAtLeast(0f)
    val topLeadingClearance = LocalShellTopLeadingClearance.current
    val topCenterClearance = LocalShellTopCenterClearance.current
    val topSafeAreaPx = filteredSafeAreaInsets?.getTop(density)?.toFloat() ?: 0f
    val topLeadingClearanceExtraPx = if (topLeadingClearance.isActive) {
        with(density) {
            topLeadingClearance.resolveUnconsumedTopClearanceDp(topSafeAreaPx.toDp()).toPx()
        }
    } else {
        0f
    }
    val topCenterClearanceTopPx = if (topCenterClearance.isActive) {
        topSafeAreaPx + with(density) {
            topCenterClearance.resolveUnconsumedTopClearanceDp(topSafeAreaPx.toDp()).toPx()
        }
    } else {
        0f
    }
    val topCenterClearanceWidthPx = if (topCenterClearance.isActive) {
        with(density) { topCenterClearance.occupiedWidthDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
    val topCenterClearanceStartOffsetPx = if (topCenterClearance.isActive) {
        with(density) { topCenterClearance.contentStartOffsetDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
    val safeInsetTopPx = (
        topSafeAreaPx +
            maxOf(
                with(density) { shellOverlayInsets.calculateTopPadding().toPx() },
                topLeadingClearanceExtraPx,
            )
        ).coerceAtLeast(0f)
    val safeInsetRightPx = (
        (filteredSafeAreaInsets?.getRight(density, layoutDirection)?.toFloat() ?: 0f) +
            with(density) { shellOverlayInsets.calculateRightPadding(layoutDirection).toPx() }
        ).coerceAtLeast(0f)
    val safeInsetBottomPx = (
        (filteredSafeAreaInsets?.getBottom(density)?.toFloat() ?: 0f) +
            with(density) { shellOverlayInsets.calculateBottomPadding().toPx() }
        ).coerceAtLeast(0f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                if (nextOrigin != containerOriginInWindow) {
                    containerOriginInWindow = nextOrigin
                }
            }
            .semantics { contentDescription = loupeDesc }
            .testTag("world_hud_loupe_overlay"),
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val viewportHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val offsetAbovePx = with(density) { HUD_LOUPE_OFFSET_ABOVE_FINGER_DP.toPx() }
        val edgeMarginPx = with(density) { HUD_LOUPE_EDGE_MARGIN_DP.toPx() }
        val defaultPillClearancePx = with(density) { 56.dp.toPx() }
        val pillClearancePx = maxOf(defaultPillClearancePx, measuredActionPillHeightPx.toFloat())
        val pillClearanceDp = with(density) { pillClearancePx.toDp() }
        val availableForLoupeDp = (maxHeight - HUD_LOUPE_EDGE_MARGIN_DP * 2 - pillClearanceDp - 8.dp)
            .coerceAtLeast(72.dp)
        val effectiveLoupeDiameterDp = HUD_LOUPE_DIAMETER_DP.coerceAtMost(availableForLoupeDp)
        val loupeDiameterPx = with(density) { effectiveLoupeDiameterDp.toPx() }
        val loupeRadiusPx = loupeDiameterPx * 0.5f
        val horizontalHalfExtentPx = maxOf(loupeRadiusPx, measuredGroupWidthPx * 0.5f)

        val (centerX, centerY) = computeHudLoupeCenterPx(
            fingerX = reticleX,
            fingerY = reticleY,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            loupeRadiusPx = loupeRadiusPx,
            offsetAboveFingerPx = offsetAbovePx,
            edgeMarginPx = edgeMarginPx,
            pillClearancePx = pillClearancePx,
            safeInsetLeftPx = safeInsetLeftPx,
            safeInsetTopPx = safeInsetTopPx,
            safeInsetRightPx = safeInsetRightPx,
            safeInsetBottomPx = safeInsetBottomPx,
            posture = windowPosture,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = containerOriginInWindow.x.toFloat(),
            containerOriginYPx = containerOriginInWindow.y.toFloat(),
            horizontalHalfExtentPx = horizontalHalfExtentPx,
            topCenterClearanceWidthPx = topCenterClearanceWidthPx,
            topCenterClearanceStartOffsetPx = topCenterClearanceStartOffsetPx,
            topCenterClearanceHeightPx = topCenterClearanceTopPx,
        )

        val lp = LocalLinkpoint.current
        val isCyberpunk = look.radialHudChrome.useOctagonGeometry
        val ringAndReticleStyle = resolveHudLoupeRingAndReticleStyle(
            look = look,
            colorScheme = cs,
        )
        val fingerRingRadiusPx = with(density) { 14.dp.toPx() }
        val fingerRingStrokeWidthPx = with(density) { ringAndReticleStyle.fingerRingStrokeWidth.toPx() }
        val fingerRingHaloPadPx = with(density) { 2.dp.toPx() }
        val fingerRingStroke = remember(fingerRingStrokeWidthPx) { Stroke(width = fingerRingStrokeWidthPx) }
        val fingerRingFillColor = ringAndReticleStyle.fingerRingFillColor
        val fingerRingStrokeColor = ringAndReticleStyle.fingerRingStrokeColor
        val fingerRingHaloColor = ColorContrast.bestOnColor(
            container = cs.primary,
            preferred = lp.reticleHalo,
            alternate = cs.surface,
            minRatio = look.chromeFloor,
        )
        val fingerCenter = Offset(reticleX, reticleY)
        val scratchOctagonPath = remember { Path() }

        // Subtle touch-point ring at the raw full-bleed finger coordinate on the viewport.
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (isCyberpunk) {
                populateCyberpunkOctagonPath(
                    center = fingerCenter,
                    radius = fingerRingRadiusPx,
                    target = scratchOctagonPath,
                )
                if (fingerRingFillColor != null) {
                    drawPath(
                        path = scratchOctagonPath,
                        color = fingerRingFillColor,
                    )
                }
                drawCyberpunkOctagonWireframe(
                    center = fingerCenter,
                    radius = fingerRingRadiusPx,
                    strokeColor = cs.primary,
                    haloColor = fingerRingHaloColor,
                    strokeWidthPx = fingerRingStrokeWidthPx,
                    haloPadPx = fingerRingHaloPadPx,
                    cap = StrokeCap.Square,
                )
            } else {
                if (fingerRingFillColor != null) {
                    drawCircle(
                        color = fingerRingFillColor,
                        radius = fingerRingRadiusPx,
                        center = fingerCenter,
                    )
                }
                drawCircle(
                    color = fingerRingStrokeColor,
                    radius = fingerRingRadiusPx,
                    center = fingerCenter,
                    style = fingerRingStroke,
                )
            }
        }

        val clipPath = remember(loupeDiameterPx, isCyberpunk) {
            val radius = loupeDiameterPx * 0.5f
            Path().apply {
                if (isCyberpunk) {
                    populateCyberpunkOctagonPath(
                        center = Offset(radius, radius),
                        radius = radius,
                        target = this,
                    )
                } else {
                    addOval(Rect(center = Offset(radius, radius), radius = radius))
                }
            }
        }
        val lensCenter = Offset(loupeRadiusPx, loupeRadiusPx)
        val projection = computeHudLoupeProjection(
            reticleX = reticleX,
            reticleY = reticleY,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            bitmapWidthPx = imageBitmap?.width ?: viewportWidthPx.roundToInt(),
            bitmapHeightPx = imageBitmap?.height ?: viewportHeightPx.roundToInt(),
            lensWidthPx = loupeDiameterPx,
            lensHeightPx = loupeDiameterPx,
        )
        val glassEnabled = LocalGlassEffectsEnabled.current
        val lensBgColor = cs.hudOverlaySurface(
            look = look,
            baseColor = cs.surfaceContainerLowest,
            glassEnabled = glassEnabled,
        )
        val crosshairStyle = resolveHudLoupeCrosshairStyle(
            look = look,
            colorScheme = cs,
            extra = lp,
        )
        val crosshairStrokePx = with(density) { crosshairStyle.strokeWidth.toPx() }
        val crosshairHaloPadPx = with(density) { crosshairStyle.haloPad.toPx() }
        val reticleHaloPadPx = with(density) { 1.5.dp.toPx() }
        val reticleFillColor = ringAndReticleStyle.reticleFillColor
        val reticleStrokeColor = ringAndReticleStyle.reticleStrokeColor
        val reticleRadiusPx = with(density) { 6.dp.toPx() }
        val reticleStrokeWidthPx = with(density) { ringAndReticleStyle.reticleStrokeWidth.toPx() }
        val reticleStroke = remember(reticleStrokeWidthPx) { Stroke(width = reticleStrokeWidthPx) }
        val outerRingColor = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.primary,
            surfaceBackground = lensBgColor,
            glassEnabled = glassEnabled,
        )
        val outerRingHaloColor = ColorContrast.bestOnColor(
            container = outerRingColor,
            preferred = lp.reticleHalo,
            alternate = cs.surface,
            minRatio = look.chromeFloor,
        )
        val outerRingRadiusPx = (loupeRadiusPx - with(density) { 1.dp.toPx() }).coerceAtLeast(0f)
        val outerRingStrokeWidthPx = with(density) { 2.dp.toPx() }
        val outerRingStroke = remember(outerRingStrokeWidthPx) { Stroke(width = outerRingStrokeWidthPx) }

        // Circular 4x Loupe + attached translucent pill below it.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset {
                    val left = (centerX - horizontalHalfExtentPx).roundToInt()
                    val maxTop = (viewportHeightPx - loupeDiameterPx - pillClearancePx)
                        .roundToInt()
                        .coerceAtLeast(0)
                    val top = (centerY - loupeRadiusPx).roundToInt().coerceIn(0, maxTop)
                    IntOffset(left, top)
                }
                .onSizeChanged { size ->
                    if (size.width != measuredGroupWidthPx) {
                        measuredGroupWidthPx = size.width
                    }
                }
                .testTag("world_hud_loupe_lens_group"),
        ) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .size(effectiveLoupeDiameterDp)
                    .testTag("world_hud_loupe_circle"),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (isCyberpunk) {
                        drawPath(
                            path = clipPath,
                            color = lensBgColor,
                        )
                    } else {
                        drawCircle(
                            color = lensBgColor,
                            radius = loupeRadiusPx,
                            center = lensCenter,
                        )
                    }
                    clipPath(clipPath) {
                        if (imageBitmap != null) {
                            drawImage(
                                image = imageBitmap,
                                srcOffset = projection.srcOffset,
                                srcSize = projection.srcSize,
                                dstOffset = projection.dstOffset,
                                dstSize = projection.dstSize,
                            )
                        }

                        // Projected crosshair reticle clipped to the lens path.
                        // Draw both halo axes before both foreground axes so the vertical halo
                        // never breaks the horizontal foreground stroke at the center intersection.
                        val crosshair = projection.crosshairOffset
                        val crosshairHaloColor = crosshairStyle.haloColor
                        val crosshairCap = if (isCyberpunk) StrokeCap.Square else StrokeCap.Butt
                        if (crosshairHaloColor != null && crosshairHaloPadPx > 0f) {
                            val crosshairHaloStrokePx = crosshairStrokePx + crosshairHaloPadPx
                            drawLine(
                                color = crosshairHaloColor,
                                start = Offset(0f, crosshair.y),
                                end = Offset(size.width, crosshair.y),
                                strokeWidth = crosshairHaloStrokePx,
                                cap = crosshairCap,
                            )
                            drawLine(
                                color = crosshairHaloColor,
                                start = Offset(crosshair.x, 0f),
                                end = Offset(crosshair.x, size.height),
                                strokeWidth = crosshairHaloStrokePx,
                                cap = crosshairCap,
                            )
                        }
                        drawLine(
                            color = crosshairStyle.strokeColor,
                            start = Offset(0f, crosshair.y),
                            end = Offset(size.width, crosshair.y),
                            strokeWidth = crosshairStrokePx,
                            cap = crosshairCap,
                        )
                        drawLine(
                            color = crosshairStyle.strokeColor,
                            start = Offset(crosshair.x, 0f),
                            end = Offset(crosshair.x, size.height),
                            strokeWidth = crosshairStrokePx,
                            cap = crosshairCap,
                        )
                        if (isCyberpunk) {
                            populateCyberpunkOctagonPath(
                                center = crosshair,
                                radius = reticleRadiusPx,
                                target = scratchOctagonPath,
                            )
                            if (reticleFillColor != null) {
                                drawPath(
                                    path = scratchOctagonPath,
                                    color = reticleFillColor,
                                )
                            }
                            drawCyberpunkOctagonWireframe(
                                center = crosshair,
                                radius = reticleRadiusPx,
                                strokeColor = reticleStrokeColor,
                                haloColor = fingerRingHaloColor,
                                strokeWidthPx = reticleStrokeWidthPx,
                                haloPadPx = reticleHaloPadPx,
                                cap = StrokeCap.Square,
                            )
                        } else {
                            if (reticleFillColor != null) {
                                drawCircle(
                                    color = reticleFillColor,
                                    radius = reticleRadiusPx,
                                    center = crosshair,
                                )
                            }
                            drawCircle(
                                color = reticleStrokeColor,
                                radius = reticleRadiusPx,
                                center = crosshair,
                                style = reticleStroke,
                            )
                        }
                    }

                    // Outer primary ring / octagonal wireframe frame.
                    if (isCyberpunk) {
                        drawCyberpunkOctagonWireframe(
                            center = lensCenter,
                            radius = outerRingRadiusPx,
                            strokeColor = outerRingColor,
                            haloColor = outerRingHaloColor,
                            strokeWidthPx = outerRingStrokeWidthPx,
                            haloPadPx = fingerRingHaloPadPx,
                            cap = StrokeCap.Square,
                        )
                    } else {
                        drawCircle(
                            color = outerRingColor,
                            radius = outerRingRadiusPx,
                            center = lensCenter,
                            style = outerRingStroke,
                        )
                    }
                }

                // 4x magnification badge anchored near top of lens.
                val zoomBadgeColors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = lp,
                    preferredContentColor = cs.primary,
                    glassEnabled = glassEnabled,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = zoomBadgeColors.containerColor,
                    contentColor = zoomBadgeColors.contentColor,
                    shape = look.badgeShape,
                    borderColor = zoomBadgeColors.borderColor,
                    modifier = Modifier
                        .padding(top = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("world_hud_loupe_zoom_badge"),
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                    )
                }
            }

            // Slim translucent pill attached directly below the circular loupe.
            val densityTokens = look.densityTokens
            val actionPillColors = resolveHudOverlayBadgeColors(
                look = look,
                colorScheme = cs,
                extra = lp,
                preferredContentColor = cs.onSurface,
                glassEnabled = glassEnabled,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                containerColor = actionPillColors.containerColor,
                contentColor = actionPillColors.contentColor,
                shape = look.chipShape,
                borderColor = actionPillColors.borderColor,
                modifier = Modifier
                    .onSizeChanged { size ->
                        if (size.height != measuredActionPillHeightPx) {
                            measuredActionPillHeightPx = size.height
                        }
                    }
                    .padding(top = densityTokens.microSpacing)
                    .testTag("world_hud_loupe_action_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.padding(
                        start = densityTokens.screenPadding,
                        end = densityTokens.compactSpacing,
                        top = densityTokens.microSpacing,
                        bottom = densityTokens.microSpacing,
                    ),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.world_hud_loupe_release_to_tap),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ThemedChip(
                        onClick = onTogglePinOnRelease,
                        selected = pinOnRelease,
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Pin,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(UiComponentsR.string.world_hud_loupe_pin_macro),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier.testTag("world_hud_loupe_pin_macro_btn"),
                    )
                }
            }
        }
    }
}

/** Dialog for naming a newly recorded [app.linkpoint.viewer.world.HudTapMacro] or renaming an existing one. */
@Composable
fun HudTapMacroNameDialog(
    title: String,
    initialLabel: String,
    hudLabel: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draftName by remember(initialLabel) { mutableStateOf(initialLabel) }
    val canConfirm = draftName.trim().isNotEmpty()
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = title,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.world_hud_macro_dialog_target_hud, hudLabel),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedTextField(
                    value = draftName,
                    onValueChange = { draftName = it.take(64) },
                    label = { Text(stringResource(UiComponentsR.string.world_hud_macro_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(modifier)
                        .testTag("world_hud_macro_name_input"),
                )
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(draftName.trim()) },
                enabled = canConfirm,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_name_confirm"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_name_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    )
}
