package app.linkpoint.viewer.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadialHudStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.macAquaGelColorStops
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberModalTransitionAudioController
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Active presentation mode for a picked in-world object or avatar in [WorldScreen]. */
internal enum class WorldPickPresentation {
    RADIAL_PIE,
    ACTION_SHEET,
}

internal fun resolveWorldPickPresentation(radialPieMenuEnabled: Boolean): WorldPickPresentation = if (radialPieMenuEnabled) WorldPickPresentation.RADIAL_PIE else WorldPickPresentation.ACTION_SHEET

/** Canonical 8-slice clockwise radial pie menu actions, starting at top (-90 deg). */
enum class RadialPieAction {
    TOUCH,
    PAY,
    PROFILE,
    MUTE,
    INSPECT,
    TRACK,
    TAKE,
    SIT,
}

/** Minimum safe margin from all viewport edges when anchoring [WorldRadialPieMenu]. */
internal const val RADIAL_PIE_VIEWPORT_MARGIN_DP = 115f

internal const val RADIAL_PIE_SLICE_COUNT = 8
internal const val RADIAL_PIE_SLICE_SWEEP_DEG = 45f
internal const val RADIAL_PIE_START_OFFSET_DEG = -112.5f

private val RADIAL_PIE_OUTER_RADIUS_DP = 108.dp
private val RADIAL_PIE_INNER_RADIUS_DP = 46.dp
private val RADIAL_PIE_RING_DIAMETER_DP = 216.dp
private val RADIAL_PIE_HUB_DIAMETER_DP = 90.dp
private val RADIAL_PIE_SLICE_TARGET_DP = 52.dp
private val RADIAL_PIE_MORE_PILL_GAP_DP = 14.dp
private val RADIAL_PIE_MORE_PILL_HEIGHT_DP = 48.dp
private val RADIAL_PIE_EDGE_PAD_DP = 8.dp
private const val RADIAL_PIE_MIN_RING_DIAMETER_DP = 160f

/**
 * Resolved responsive geometry for [WorldRadialPieMenu], scaled proportionally with
 * [currentEffectiveFontScale] and clamped to safe viewport bounds.
 */
internal data class RadialPieGeometry(
    val scaleFactor: Float,
    val outerRadiusDp: Dp,
    val innerRadiusDp: Dp,
    val ringDiameterDp: Dp,
    val hubDiameterDp: Dp,
    val sliceTargetDp: Dp,
    val viewportMarginDp: Float,
)

/**
 * Computes responsive radial pie menu dimensions for [viewportWidthDp] x [viewportHeightDp]
 * at the given [fontScale]. Scales radii, hub diameter, and slice targets proportionally with
 * font scale while clamping the outer ring inside safe viewport bounds with room for the
 * "More Actions" pill.
 */
internal fun computeRadialPieGeometry(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): RadialPieGeometry {
    val baseDiameter = RADIAL_PIE_RING_DIAMETER_DP.value
    val requestedScale = effectiveFontScale(fontScale, largeTypeEnabled).coerceIn(1.0f, 2.0f)
    val maxDiameterByWidth = (viewportWidthDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP)
    val verticalPillAllowance = RADIAL_PIE_MORE_PILL_GAP_DP.value +
        RADIAL_PIE_MORE_PILL_HEIGHT_DP.value * requestedScale
    val maxDiameterByHeight = (viewportHeightDp - RADIAL_PIE_EDGE_PAD_DP.value * 2f - verticalPillAllowance)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP)
    val maxRingDiameter = minOf(maxDiameterByWidth, maxDiameterByHeight)
    val effectiveScale = ((baseDiameter * requestedScale).coerceAtMost(maxRingDiameter) / baseDiameter)
        .coerceAtLeast(RADIAL_PIE_MIN_RING_DIAMETER_DP / baseDiameter)
    val outerRadius = RADIAL_PIE_OUTER_RADIUS_DP.value * effectiveScale
    val innerRadius = RADIAL_PIE_INNER_RADIUS_DP.value * effectiveScale
    val ringDiameter = outerRadius * 2f
    val hubDiameter = (RADIAL_PIE_HUB_DIAMETER_DP.value * effectiveScale).coerceAtLeast(48f)
    val sliceTarget = (RADIAL_PIE_SLICE_TARGET_DP.value * effectiveScale).coerceAtLeast(48f)
    val marginDp = outerRadius + (RADIAL_PIE_VIEWPORT_MARGIN_DP - RADIAL_PIE_OUTER_RADIUS_DP.value)
    return RadialPieGeometry(
        scaleFactor = effectiveScale,
        outerRadiusDp = outerRadius.dp,
        innerRadiusDp = innerRadius.dp,
        ringDiameterDp = ringDiameter.dp,
        hubDiameterDp = hubDiameter.dp,
        sliceTargetDp = sliceTarget.dp,
        viewportMarginDp = marginDp,
    )
}

/**
 * Centers a pill of width [pillWidthPx] around [centerXPx] while clamping it inside
 * `[edgePadPx, viewportWidthPx - pillWidthPx - edgePadPx]`.
 */
internal fun computeClampedPillLeftPx(
    centerXPx: Float,
    pillWidthPx: Float,
    viewportWidthPx: Float,
    edgePadPx: Float,
    safeLeftPx: Float = 0f,
    safeRightPx: Float = 0f,
): Float {
    val safePillWidth = pillWidthPx.coerceAtLeast(0f)
    val minLeft = safeLeftPx.coerceAtLeast(0f) + edgePadPx
    val maxLeft = (viewportWidthPx - safeRightPx.coerceAtLeast(0f) - safePillWidth - edgePadPx).coerceAtLeast(minLeft)
    return (centerXPx - safePillWidth * 0.5f).coerceIn(minLeft, maxLeft)
}

/** Result of hit-testing a point relative to the center of the radial pie ring. */
internal sealed interface RadialPieHitResult {
    data class Slice(val index: Int, val action: RadialPieAction) : RadialPieHitResult

    data object CenterCancel : RadialPieHitResult

    data object Outside : RadialPieHitResult
}

/** Resolved display and gating state for a single radial pie menu wedge. */
internal data class RadialPieSliceState(
    val action: RadialPieAction,
    val label: String,
    val enabled: Boolean,
    val stateDescription: String? = null,
)

/**
 * Resolves the hinge-safe half-pane for [WorldRadialPieMenuContent] in container-local pixels.
 *
 * - In [DevicePostureKind.BOOK] posture, picks the nearest half-pane to finite [tapXPx], or the
 *   trailing half-pane (physical right in [LayoutDirection.Ltr], physical left in
 *   [LayoutDirection.Rtl]) when [tapXPx] is null/non-finite (e.g. Mouselook reticle pick) or lies
 *   directly on the hinge midpoint.
 * - In [DevicePostureKind.TABLETOP] posture, picks the nearest half-pane to finite [tapYPx], or
 *   the lower half-pane when [tapYPx] is null/non-finite or lies directly on the hinge midpoint.
 * - In [DevicePostureKind.FLAT] posture or whenever [computeHingeSplitGeometry] returns `null`,
 *   returns the full unconstrained viewport.
 */
internal fun resolveRadialMenuSafePane(
    tapXPx: Float?,
    tapYPx: Float?,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    posture: WindowPostureState = WindowPostureState.FLAT,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    density: Float = 1f,
    containerOriginXPx: Float = 0f,
    containerOriginYPx: Float = 0f,
): ModalSafePanePx {
    val safeW = viewportWidthPx.coerceAtLeast(0f)
    val safeH = viewportHeightPx.coerceAtLeast(0f)
    val unconstrained = ModalSafePanePx(
        leftPx = 0f,
        topPx = 0f,
        widthPx = safeW,
        heightPx = safeH,
        isConstrained = false,
        postureKind = DevicePostureKind.FLAT,
    )
    if (safeW <= 0f || safeH <= 0f) return unconstrained
    val bounds = posture.hingeBoundsPx ?: return unconstrained
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val minHingeGapPx = resolveMinHingeGapDp(posture) * safeDensity

    return when {
        posture.isBook -> {
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginXPx,
                containerSizePx = safeW,
                hingeStartPx = bounds.left.toFloat(),
                hingeEndPx = bounds.right.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = 0f,
            ) ?: return unconstrained
            if (geometry.leadingSizePx <= 0f || geometry.trailingSizePx <= 0f) return unconstrained
            val hingeMidX = geometry.leadingSizePx + geometry.hingeGapPx * 0.5f
            val finiteTapX = tapXPx?.takeIf { it.isFinite() }
            val usePhysicalLeftPane = when {
                finiteTapX == null -> layoutDirection == LayoutDirection.Rtl
                finiteTapX < hingeMidX -> true
                finiteTapX > hingeMidX -> false
                else -> layoutDirection == LayoutDirection.Rtl
            }
            if (usePhysicalLeftPane) {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = geometry.leadingSizePx,
                    heightPx = safeH,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            } else {
                ModalSafePanePx(
                    leftPx = geometry.leadingSizePx + geometry.hingeGapPx,
                    topPx = 0f,
                    widthPx = geometry.trailingSizePx,
                    heightPx = safeH,
                    isConstrained = true,
                    postureKind = DevicePostureKind.BOOK,
                )
            }
        }

        posture.isTabletop -> {
            val geometry = computeHingeSplitGeometry(
                containerOriginPx = containerOriginYPx,
                containerSizePx = safeH,
                hingeStartPx = bounds.top.toFloat(),
                hingeEndPx = bounds.bottom.toFloat(),
                minHingeGapPx = minHingeGapPx,
                minPaneSizePx = 0f,
            ) ?: return unconstrained
            if (geometry.leadingSizePx <= 0f || geometry.trailingSizePx <= 0f) return unconstrained
            val hingeMidY = geometry.leadingSizePx + geometry.hingeGapPx * 0.5f
            val finiteTapY = tapYPx?.takeIf { it.isFinite() }
            val useUpperPane = finiteTapY != null && finiteTapY < hingeMidY
            if (useUpperPane) {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = safeW,
                    heightPx = geometry.leadingSizePx,
                    isConstrained = true,
                    postureKind = DevicePostureKind.TABLETOP,
                )
            } else {
                ModalSafePanePx(
                    leftPx = 0f,
                    topPx = geometry.leadingSizePx + geometry.hingeGapPx,
                    widthPx = safeW,
                    heightPx = geometry.trailingSizePx,
                    isConstrained = true,
                    postureKind = DevicePostureKind.TABLETOP,
                )
            }
        }

        else -> unconstrained
    }
}

/**
 * Clamp the radial menu anchor to keep the entire ring within safe viewport and foldable
 * hinge-safe half-pane bounds using [marginPx] on all edges. When [tapXPx] or [tapYPx] is
 * null/non-finite (e.g. Mouselook reticle pick), defaults to the viewport center in `FLAT`, the
 * trailing pane center in `BOOK` (physical right in LTR, physical left in RTL), or the lower pane
 * center in `TABLETOP`.
 */
internal fun computeRadialMenuAnchor(
    tapXPx: Float?,
    tapYPx: Float?,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    marginPx: Float,
    safeLeftPx: Float = 0f,
    safeTopPx: Float = 0f,
    safeRightPx: Float = 0f,
    safeBottomPx: Float = 0f,
    posture: WindowPostureState = WindowPostureState.FLAT,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    density: Float = 1f,
    containerOriginXPx: Float = 0f,
    containerOriginYPx: Float = 0f,
): Pair<Float, Float> {
    val safeW = viewportWidthPx.coerceAtLeast(0f)
    val safeH = viewportHeightPx.coerceAtLeast(0f)
    val safeMargin = marginPx.coerceAtLeast(0f)
    val safePane = resolveRadialMenuSafePane(
        tapXPx = tapXPx,
        tapYPx = tapYPx,
        viewportWidthPx = safeW,
        viewportHeightPx = safeH,
        posture = posture,
        layoutDirection = layoutDirection,
        density = density,
        containerOriginXPx = containerOriginXPx,
        containerOriginYPx = containerOriginYPx,
    )
    val leftInset = maxOf(safeLeftPx.coerceAtLeast(0f), safePane.leftPx)
    val topInset = maxOf(safeTopPx.coerceAtLeast(0f), safePane.topPx)
    val rightInset = maxOf(safeRightPx.coerceAtLeast(0f), (safeW - safePane.rightPx).coerceAtLeast(0f))
    val bottomInset = maxOf(safeBottomPx.coerceAtLeast(0f), (safeH - safePane.bottomPx).coerceAtLeast(0f))
    val minX = leftInset + safeMargin
    val maxX = safeW - rightInset - safeMargin
    val minY = topInset + safeMargin
    val maxY = safeH - bottomInset - safeMargin
    val safeCenterX = leftInset + (safeW - leftInset - rightInset).coerceAtLeast(0f) * 0.5f
    val safeCenterY = topInset + (safeH - topInset - bottomInset).coerceAtLeast(0f) * 0.5f
    val rawX = tapXPx?.takeIf { it.isFinite() } ?: safeCenterX
    val rawY = tapYPx?.takeIf { it.isFinite() } ?: safeCenterY
    val clampedX = if (maxX <= minX) {
        safeCenterX
    } else {
        rawX.coerceIn(minX, maxX)
    }
    val clampedY = if (maxY <= minY) {
        safeCenterY
    } else {
        rawY.coerceIn(minY, maxY)
    }
    return clampedX to clampedY
}

/**
 * Hit-test a point `([dx], [dy])` relative to the radial pie center against the annular ring
 * defined by `[innerRadiusPx, outerRadiusPx]`.
 *
 * Wedge 0 ([RadialPieAction.TOUCH]) spans `-112.5°` to `-67.5°` (centered at top `-90°`),
 * proceeding clockwise in 45° increments.
 */
internal fun hitTestRadialPie(
    dx: Float,
    dy: Float,
    innerRadiusPx: Float,
    outerRadiusPx: Float,
): RadialPieHitResult {
    if (!dx.isFinite() || !dy.isFinite()) return RadialPieHitResult.Outside
    val dist = hypot(dx, dy)
    if (dist <= innerRadiusPx) return RadialPieHitResult.CenterCancel
    if (dist > outerRadiusPx) return RadialPieHitResult.Outside
    val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
    val shifted = ((angleDeg - RADIAL_PIE_START_OFFSET_DEG) % 360f + 360f) % 360f
    val index = (shifted / RADIAL_PIE_SLICE_SWEEP_DEG).toInt().coerceIn(0, RADIAL_PIE_SLICE_COUNT - 1)
    return RadialPieHitResult.Slice(index = index, action = RadialPieAction.entries[index])
}

/**
 * Resolve the 8 canonical radial pie slices in fixed clockwise angular order, disabling
 * inapplicable or RLVa-blocked slices without removing wedges so muscle memory is preserved.
 */
internal fun resolveRadialPieSlices(
    isAvatar: Boolean,
    hasTargetId: Boolean,
    isSelfAvatar: Boolean,
    hasOwnerProfileId: Boolean,
    canPerformWorldInventoryActions: Boolean,
    isMuted: Boolean,
    touchBlockedByRlva: Boolean,
    sitBlockedByRlva: Boolean,
    isAttachment: Boolean = false,
    touchLabel: String = "TOUCH",
    payLabel: String = "PAY",
    profileLabel: String = "PROFILE",
    muteLabel: String = if (isMuted) "UNMUTE" else "MUTE",
    inspectLabel: String = "INSPECT",
    trackLabel: String = "TRACK",
    takeLabel: String = "TAKE",
    sitLabel: String = "SIT",
    unavailableState: String = "Unavailable",
    rlvaBlockedState: String = "Blocked by RLVa",
    touchRlvaBlockedState: String = rlvaBlockedState,
    sitRlvaBlockedState: String = rlvaBlockedState,
): List<RadialPieSliceState> {
    val touchEnabled = !isAvatar && !touchBlockedByRlva
    val touchState = when {
        isAvatar -> unavailableState
        touchBlockedByRlva -> touchRlvaBlockedState
        else -> null
    }
    val payEnabled = hasTargetId && (!isAvatar || !isSelfAvatar)
    val payState = if (payEnabled) null else unavailableState
    val profileEnabled = if (isAvatar) hasTargetId else hasOwnerProfileId
    val profileState = if (profileEnabled) null else unavailableState
    val muteEnabled = hasTargetId && (!isAvatar || !isSelfAvatar)
    val muteState = if (muteEnabled) null else unavailableState
    val takeEnabled = !isAvatar && canPerformWorldInventoryActions
    val takeState = if (takeEnabled) null else unavailableState
    val sitEnabled = !isAvatar && !isAttachment && hasTargetId && !sitBlockedByRlva
    val sitState = when {
        isAvatar || isAttachment || !hasTargetId -> unavailableState
        sitBlockedByRlva -> sitRlvaBlockedState
        else -> null
    }

    return listOf(
        RadialPieSliceState(RadialPieAction.TOUCH, touchLabel, touchEnabled, touchState),
        RadialPieSliceState(RadialPieAction.PAY, payLabel, payEnabled, payState),
        RadialPieSliceState(RadialPieAction.PROFILE, profileLabel, profileEnabled, profileState),
        RadialPieSliceState(RadialPieAction.MUTE, muteLabel, muteEnabled, muteState),
        RadialPieSliceState(RadialPieAction.INSPECT, inspectLabel, enabled = true),
        RadialPieSliceState(RadialPieAction.TRACK, trackLabel, enabled = true),
        RadialPieSliceState(RadialPieAction.TAKE, takeLabel, takeEnabled, takeState),
        RadialPieSliceState(RadialPieAction.SIT, sitLabel, sitEnabled, sitState),
    )
}

/**
 * Step keyboard selection clockwise ([delta] > 0) or counter-clockwise ([delta] < 0),
 * preferring the next enabled slice while wrapping cleanly around the 8-slice ring.
 */
internal fun nextRadialSliceIndex(
    currentIndex: Int,
    delta: Int,
    slices: List<RadialPieSliceState>,
): Int {
    if (slices.isEmpty()) return 0
    val count = slices.size
    val step = if (delta >= 0) 1 else -1
    var candidate = ((currentIndex % count) + count) % count
    for (i in 0 until count) {
        candidate = (candidate + step + count) % count
        if (slices[candidate].enabled) return candidate
    }
    return ((currentIndex + step) % count + count) % count
}

/**
 * Anchored 8-slice radial pie menu overlay shown on in-world object/avatar picks when
 * `Prefs.radialPieMenuEnabled` is true. Dispatches the 8 canonical actions through existing
 * [ViewerHost] and session handlers with RLVa guards intact, and escalates to [WorldActionSheet]
 * via `More Actions` or `INSPECT`.
 */
@Composable
fun WorldRadialPieMenu(
    host: ViewerHost,
    hit: PickHit,
    onOpenMoreActions: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onInspectAttachments: ((UUID, Long, String) -> Unit)? = null,
    onSelectPick: ((PickHit) -> Unit)? = null,
    onInspectPickedAttachment: ((PickHit) -> Unit)? = null,
) {
    val session = host.session
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val mutedIds by session.mutedIds.collectAsStateWithLifecycle()
    val muteList by session.muteList.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val quantizedAgentPos by rememberRlvaReachAgentPosition(session.agentPosition)
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()

    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canShowNames()
    }
    val touchReach = remember(rlvaEnabled, rlvaRestrictions, quantizedAgentPos, obj.localId, hit.worldPoint) {
        session.queryRlvaTouchReach(
            localId = obj.localId,
            position = hit.worldPoint,
            rlvaEnabled = rlvaEnabled,
        )
    }
    val touchBlockedByRlva = touchReach.blockedByRlva
    val sitReach = remember(rlvaEnabled, rlvaRestrictions, isSeated, quantizedAgentPos, targetId) {
        session.queryRlvaSitReach(
            targetId = targetId,
            rlvaEnabled = rlvaEnabled,
        )
    }
    val sitBlockedByRlva = sitReach.blockedByRlva

    val props = if (!hit.isAvatar) {
        (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    } else {
        null
    }
    val rawOwnerId = props?.ownerId ?: obj.ownerId
    val resolvedOwnerId = rawOwnerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
    val attachRoot = if (!hit.isAvatar) session.scene.attachmentRoot(obj) else null
    val liveObj = if (!hit.isAvatar && targetId != null) {
        session.scene.findByFullId(targetId) ?: obj
    } else {
        obj
    }
    val particleOwnerId = if (!hit.isAvatar) {
        resolveParticleOwnerId(
            obj = obj,
            liveObj = liveObj,
            attachRoot = attachRoot,
            props = props,
            scene = session.scene,
            selfId = session.selfId,
        )
    } else {
        null
    }
    val isAttachment = !hit.isAvatar && (session.scene.isAttached(obj) || session.scene.isAttached(liveObj))
    val worldActionRoot = if (!hit.isAvatar && attachRoot == null) {
        session.scene.root(obj)?.takeUnless { it.isAvatar } ?: obj
    } else {
        obj
    }
    val canPerformWorldInventoryActions = canPerformWorldObjectInventoryActions(obj, attachRoot)

    LaunchedEffect(obj.localId, targetId, hit.isAvatar, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (!hit.isAvatar) {
            val _ = runConnectedSessionAction(session) {
                session.requestObjectProperties(obj.localId, targetId)
            }
        } else if (targetId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(targetId)
            }
        }
    }
    LaunchedEffect(resolvedOwnerId, particleOwnerId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (resolvedOwnerId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(resolvedOwnerId)
            }
        }
        if (particleOwnerId != null && particleOwnerId != resolvedOwnerId) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(particleOwnerId)
            }
        }
    }

    val displayName = if (hit.isAvatar) {
        if (hideNames) {
            stringResource(R.string.world_minimap_resident_fallback)
        } else {
            targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.world_radial_resident_fallback_id, obj.localId)
        }
    } else {
        resolveObjectDisplayName(obj, props, knownNames)
    }
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)
    val particleOwnerName = particleOwnerId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: ownerName.takeUnless { it == "—" }.orEmpty()
    val isParticleOwnerBlocked = particleOwnerId != null && isParticleOwnerMuted(muteList, particleOwnerId)
    val isMuted = targetId != null && targetId in mutedIds
    val isSelfAvatar = hit.isAvatar && targetId != null && targetId == session.selfId

    val slices = resolveRadialPieSlices(
        isAvatar = hit.isAvatar,
        hasTargetId = targetId != null,
        isSelfAvatar = isSelfAvatar,
        hasOwnerProfileId = resolvedOwnerId != null,
        canPerformWorldInventoryActions = canPerformWorldInventoryActions,
        isMuted = isMuted,
        touchBlockedByRlva = touchBlockedByRlva,
        sitBlockedByRlva = sitBlockedByRlva,
        isAttachment = isAttachment,
        touchLabel = stringResource(R.string.world_radial_pie_slice_touch),
        payLabel = stringResource(R.string.world_radial_pie_slice_pay),
        profileLabel = stringResource(R.string.world_radial_pie_slice_profile),
        muteLabel = stringResource(
            if (isMuted) R.string.world_radial_pie_slice_unmute else R.string.world_radial_pie_slice_mute,
        ),
        inspectLabel = stringResource(R.string.world_radial_pie_slice_inspect),
        trackLabel = stringResource(R.string.world_radial_pie_slice_track),
        takeLabel = stringResource(R.string.world_radial_pie_slice_take),
        sitLabel = stringResource(R.string.world_radial_pie_slice_sit),
        unavailableState = stringResource(R.string.world_radial_pie_state_unavailable),
        rlvaBlockedState = stringResource(R.string.world_radial_pie_state_rlva_blocked),
        touchRlvaBlockedState = rlvaTouchBlockedNotice(touchReach.maxDistanceMeters).let { notice ->
            notice.maxDistanceMeters?.let { limit ->
                stringResource(notice.resId, LocaleFormatters.formatMeters(limit))
            } ?: stringResource(notice.resId)
        },
        sitRlvaBlockedState = when {
            sitReach.blockedByDistance -> rlvaSitBlockedNotice(sitReach.maxDistanceMeters).let { notice ->
                notice.maxDistanceMeters?.let { limit ->
                    stringResource(notice.resId, LocaleFormatters.formatMeters(limit))
                } ?: stringResource(notice.resId)
            }

            sitReach.blockedByUnsitRestriction -> stringResource(R.string.world_action_stand_blocked_rlva)

            else -> stringResource(R.string.world_action_sit_blocked_rlva)
        },
    )

    val pickedAttachmentHit = if (hit.isAvatar) hit.sourceAttachmentHit else null
    val wearingAvatarHit = if (!hit.isAvatar) AttachmentPickResolver.toWearingAvatarHit(hit) else null
    val inspectPickedAttachmentHandler = onInspectPickedAttachment ?: onSelectPick
    val secondaryPillLabel = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null ->
            stringResource(R.string.world_radial_pie_inspect_attachment)

        wearingAvatarHit != null && onSelectPick != null ->
            stringResource(R.string.world_radial_pie_resident)

        else -> null
    }
    val secondaryPillTestTag = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null ->
            "world_radial_inspect_picked_attachment"

        wearingAvatarHit != null && onSelectPick != null ->
            "world_radial_resident_actions"

        else -> null
    }
    val onSecondaryPillClick: (() -> Unit)? = when {
        pickedAttachmentHit != null && inspectPickedAttachmentHandler != null -> {
            {
                performHaptic(HapticEffect.VIEWPORT_PICK)
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                inspectPickedAttachmentHandler(pickedAttachmentHit)
            }
        }

        wearingAvatarHit != null && onSelectPick != null -> {
            {
                performHaptic(HapticEffect.VIEWPORT_PICK)
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                onSelectPick(wearingAvatarHit)
            }
        }

        else -> null
    }
    val particleOwnerPillLabel = if (particleOwnerId != null) {
        stringResource(
            if (isParticleOwnerBlocked) {
                R.string.world_action_unblock_particle_owner
            } else {
                R.string.world_action_block_particle_owner
            },
        )
    } else {
        null
    }
    val onParticleOwnerPillClick: (() -> Unit)? = if (particleOwnerId != null) {
        {
            performHaptic(HapticEffect.VIEWPORT_PICK)
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            val _ = runConnectedSessionAction(session) {
                val _ = toggleParticleOwnerMute(
                    session = session,
                    ownerId = particleOwnerId,
                    ownerName = particleOwnerName,
                    muteList = muteList,
                )
            }
            onDismiss()
        }
    } else {
        null
    }

    WorldRadialPieMenuContent(
        targetName = displayName,
        anchorXPx = hit.screenX,
        anchorYPx = hit.screenY,
        slices = slices,
        onSelectAction = { action ->
            performHaptic(HapticEffect.VIEWPORT_PICK)
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            when (action) {
                RadialPieAction.TOUCH -> {
                    if (!hit.isAvatar && !touchBlockedByRlva) {
                        val _ = runConnectedSessionAction(session) {
                            session.touchObject(
                                obj.localId,
                                hit.faceIndex,
                                hit.worldPoint,
                                hit.uv,
                                hit.st,
                                hit.normal,
                                hit.binormal,
                            )
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.PAY -> {
                    if (targetId != null) {
                        if (hit.isAvatar) {
                            if (!isSelfAvatar) {
                                host.openPaymentModal(PaymentTarget.Resident(targetId, displayName))
                            }
                        } else {
                            host.openPaymentModal(
                                PaymentTarget.InWorldObject(
                                    id = targetId,
                                    name = displayName,
                                    localId = obj.localId,
                                    ownerId = resolvedOwnerId ?: obj.ownerId,
                                ),
                            )
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.PROFILE -> {
                    if (hit.isAvatar && targetId != null) {
                        onOpenProfile(targetId, displayName)
                    } else if (!hit.isAvatar && resolvedOwnerId != null) {
                        val profileName = ownerName.takeIf { it != "—" } ?: displayName
                        onOpenProfile(resolvedOwnerId, profileName)
                    }
                    onDismiss()
                }

                RadialPieAction.MUTE -> {
                    if (targetId != null && (!hit.isAvatar || !isSelfAvatar)) {
                        val _ = runConnectedSessionAction(session) {
                            if (isMuted) {
                                session.unmuteEntity(targetId, displayName)
                            } else {
                                session.muteEntity(targetId, displayName, isObject = !hit.isAvatar)
                            }
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.INSPECT -> {
                    if (hit.isAvatar && targetId != null && !isSelfAvatar && onInspectAttachments != null) {
                        onInspectAttachments(targetId, obj.localId, displayName)
                    } else {
                        onOpenMoreActions()
                    }
                }

                RadialPieAction.TRACK -> {
                    host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                    onDismiss()
                }

                RadialPieAction.TAKE -> {
                    if (!hit.isAvatar && canPerformWorldInventoryActions) {
                        val _ = runConnectedSessionAction(session) {
                            session.takeObject(worldActionRoot.localId)
                        }
                    }
                    onDismiss()
                }

                RadialPieAction.SIT -> {
                    if (!hit.isAvatar && !isAttachment && targetId != null && !sitBlockedByRlva) {
                        val _ = runConnectedSessionAction(session) {
                            val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                            val _ = session.sitOn(targetId, sitOffset)
                        }
                    }
                    onDismiss()
                }
            }
        },
        onMoreActions = {
            performHaptic(HapticEffect.VIEWPORT_PICK)
            onOpenMoreActions()
        },
        onDismiss = onDismiss,
        modifier = modifier,
        secondaryPillLabel = secondaryPillLabel,
        secondaryPillTestTag = secondaryPillTestTag,
        onSecondaryPillClick = onSecondaryPillClick,
        particleOwnerPillLabel = particleOwnerPillLabel,
        particleOwnerPillBlocked = isParticleOwnerBlocked,
        onParticleOwnerPillClick = onParticleOwnerPillClick,
    )
}

/**
 * Stateless, theme-aware Compose presentation for the anchored 8-slice radial pie menu.
 * Supports pointer tap hit-testing, hardware keyboard navigation, TalkBack focusable semantics,
 * safe 115.dp viewport clamping, and reduced motion.
 */
@Composable
internal fun WorldRadialPieMenuContent(
    targetName: String,
    anchorXPx: Float?,
    anchorYPx: Float?,
    slices: List<RadialPieSliceState>,
    onSelectAction: (RadialPieAction) -> Unit,
    onMoreActions: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
    secondaryPillLabel: String? = null,
    secondaryPillTestTag: String? = null,
    onSecondaryPillClick: (() -> Unit)? = null,
    particleOwnerPillLabel: String? = null,
    particleOwnerPillBlocked: Boolean = false,
    onParticleOwnerPillClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowPosture = LocalWindowPosture.current
    var containerOriginInWindow by remember { mutableStateOf(IntOffset.Zero) }
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val reducedMotion = rememberReducedMotionEnabled()
    val containerFocusRequester = remember { FocusRequester() }
    val moreActionsFocusRequester = remember { FocusRequester() }
    var moreActionsFocused by remember { mutableStateOf(false) }
    val currentOnMoreActions by rememberUpdatedState(onMoreActions)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val transitionAudio = rememberModalTransitionAudioController()
    val handleDismiss: () -> Unit = {
        transitionAudio.emitCloseOnce()
        currentOnDismiss()
    }
    val optionsSoftKeyLabel = stringResource(R.string.shell_soft_key_options)
    val selectSoftKeyLabel = stringResource(R.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(R.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = SoftKeyAction(
            label = optionsSoftKeyLabel,
            onInvoke = { currentOnMoreActions() },
        ),
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = closeSoftKeyLabel,
            sound = null,
            onInvoke = handleDismiss,
        ),
    )

    val initialFocused = remember(slices) {
        slices.indexOfFirst { it.enabled }.coerceAtLeast(0)
    }
    var focusedIndex by remember(slices) { mutableIntStateOf(initialFocused) }
    var appeared by remember { mutableStateOf(reducedMotion) }

    LaunchedEffect(Unit) {
        appeared = true
        val _ = runCatching { containerFocusRequester.requestFocus() }
    }

    val scaleAnim by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.88f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "radial_pie_scale",
    )
    val alphaAnim by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "radial_pie_alpha",
    )
    val effectiveScale = if (reducedMotion) 1f else scaleAnim
    val effectiveAlpha = if (reducedMotion) 1f else alphaAnim

    val dismissScrimCd = stringResource(R.string.world_radial_pie_dismiss_scrim_cd)
    val menuCd = stringResource(R.string.world_radial_pie_menu_cd, targetName)
    val cancelLabel = stringResource(R.string.world_radial_pie_cancel)
    val cancelCd = stringResource(R.string.world_radial_pie_cancel_cd, targetName)
    val moreActionsLabel = stringResource(R.string.world_radial_pie_more_actions)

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
            .accessibleOverlayPane(menuCd)
            .focusRequester(containerFocusRequester)
            .linkpointFocusable()
            // ui-audio-quiet: radial pie keyboard navigation delegates action/dismiss audio to callbacks
            .onKeyEvent { event ->
                if (shouldDismissOverlayOnKeyEvent(event.key, event.type, canDismiss = true)) {
                    handleDismiss()
                    return@onKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val unmodified = !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed
                if (unmodified && (event.key == Key.Menu || event.key == Key.SoftLeft || event.key == Key.SoftRight)) {
                    currentOnMoreActions()
                    return@onKeyEvent true
                }
                if (moreActionsFocused) {
                    return@onKeyEvent when (event.key) {
                        Key.DirectionUp -> {
                            val _ = runCatching { containerFocusRequester.requestFocus() }
                            true
                        }

                        else -> false
                    }
                }
                when (event.key) {
                    Key.DirectionRight -> {
                        focusedIndex = nextRadialSliceIndex(focusedIndex, +1, slices)
                        true
                    }

                    Key.DirectionDown -> {
                        val _ = runCatching { moreActionsFocusRequester.requestFocus() }
                        true
                    }

                    Key.DirectionLeft, Key.DirectionUp -> {
                        focusedIndex = nextRadialSliceIndex(focusedIndex, -1, slices)
                        true
                    }

                    Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter -> {
                        val activeSlice = slices.getOrNull(focusedIndex)
                        if (activeSlice != null && activeSlice.enabled) {
                            onSelectAction(activeSlice.action)
                        }
                        true
                    }

                    else -> false
                }
            }
            .testTag("world_radial_pie_menu"),
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val containerOriginXPx = containerOriginInWindow.x.toFloat()
        val containerOriginYPx = containerOriginInWindow.y.toFloat()
        val radialSafePane = resolveRadialMenuSafePane(
            tapXPx = anchorXPx,
            tapYPx = anchorYPx,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            posture = windowPosture,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = containerOriginXPx,
            containerOriginYPx = containerOriginYPx,
        )
        val geometryWidthDp = if (radialSafePane.isConstrained) {
            with(density) { radialSafePane.widthPx.toDp().value }
        } else {
            maxWidth.value
        }
        val geometryHeightDp = if (radialSafePane.isConstrained) {
            with(density) { radialSafePane.heightPx.toDp().value }
        } else {
            maxHeight.value
        }
        val geometry = computeRadialPieGeometry(
            viewportWidthDp = geometryWidthDp,
            viewportHeightDp = geometryHeightDp,
            fontScale = currentEffectiveFontScale(),
        )
        val marginPx = with(density) { geometry.viewportMarginDp.dp.toPx() }
        val (centerXPx, centerYPx) = computeRadialMenuAnchor(
            tapXPx = anchorXPx,
            tapYPx = anchorYPx,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            marginPx = marginPx,
            safeLeftPx = safeLeftPx,
            safeTopPx = safeTopPx,
            safeRightPx = safeRightPx,
            safeBottomPx = safeBottomPx,
            posture = windowPosture,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = containerOriginXPx,
            containerOriginYPx = containerOriginYPx,
        )

        val ringDiameterPx = with(density) { geometry.ringDiameterDp.toPx() }
        val outerRadiusPx = with(density) { geometry.outerRadiusDp.toPx() }
        val innerRadiusPx = with(density) { geometry.innerRadiusDp.toPx() }
        val midRadiusPx = (outerRadiusPx + innerRadiusPx) * 0.5f
        val sliceTargetPx = with(density) { geometry.sliceTargetDp.toPx() }
        val moreGapPx = with(density) { RADIAL_PIE_MORE_PILL_GAP_DP.toPx() }
        val edgePadPx = with(density) { RADIAL_PIE_EDGE_PAD_DP.toPx() }

        // Full-bleed dark neutral dimming scrim keeping the 3D scene crisp in both light and dark themes
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(lp.overlayScrim.copy(alpha = 0.45f * effectiveAlpha))
                .semantics {
                    contentDescription = dismissScrimCd
                    role = Role.Button
                }
                .audioClickable(
                    role = Role.Button,
                    sound = null,
                    onClick = handleDismiss,
                )
                .testTag("world_radial_scrim"),
        )

        // Anchored 8-slice radial ring + center target hub
        val ringLeftPx = (centerXPx - ringDiameterPx * 0.5f).roundToInt()
        val ringTopPx = (centerYPx - ringDiameterPx * 0.5f).roundToInt()

        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val highContrast = LocalHighContrastEnabled.current
        val isPipBoy = isPipBoyRadialPieLook(look)
        val isCyberpunk = look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON
        val isFrostedSurface = look.surfaceTreatment == SurfaceTreatment.FROSTED
        val useFrostedGlass = isFrostedSurface && glassEnabled
        val isGlossSurface = look.surfaceTreatment == SurfaceTreatment.GLOSS
        val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
        val aeroGlossColors = remember(cs, lp) { resolveFrutigerAeroGlossColors(cs, lp) }
        val cyberpunkColors = remember(isCyberpunk, cs, lp, look, highContrast) {
            if (isCyberpunk) {
                resolveCyberpunkRadialColors(
                    colorScheme = cs,
                    extra = lp,
                    look = look,
                    highContrast = highContrast,
                )
            } else {
                null
            }
        }
        val aquaPorcelainHighlight = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
        val pipBoyTokens = remember(isPipBoy, cs, lp) {
            if (isPipBoy) {
                resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackFill,
                )
            } else {
                null
            }
        }
        val stateTokens = rememberThemedControlStateTokens()
        val sliceColors = remember(cs, lp, look, glassEnabled, highContrast, stateTokens) {
            resolveRadialPieSliceColors(
                colorScheme = cs,
                extra = lp,
                look = look,
                glassEnabled = glassEnabled,
                stateTokens = stateTokens,
                highContrast = highContrast,
            )
        }
        val activeSliceColor = sliceColors.activeFill
        val activeSliceStroke = sliceColors.activeStroke
        val activeSliceText = sliceColors.activeText
        val inactiveSliceColor = sliceColors.inactiveFill
        val inactiveSliceStroke = sliceColors.inactiveStroke
        val inactiveSliceText = sliceColors.inactiveText
        val disabledSliceColor = sliceColors.disabledFill
        val disabledSliceStroke = sliceColors.disabledStroke
        val disabledSliceText = sliceColors.disabledText
        val aquaActivePalette = remember(isAquaPorcelain, activeSliceColor, sliceColors.activeHighlight, glassEnabled) {
            if (isAquaPorcelain) {
                macAquaGelColorStops(
                    base = activeSliceColor,
                    highlight = sliceColors.activeHighlight,
                    glassEnabled = glassEnabled,
                )
            } else {
                null
            }
        }
        val sliceStrokeWidthPx = with(density) { 1.dp.toPx() }
        val sliceStroke = remember(sliceStrokeWidthPx) { Stroke(width = sliceStrokeWidthPx) }
        val pipBoyReticleHaloStroke = remember(sliceStrokeWidthPx) {
            Stroke(width = sliceStrokeWidthPx * 3.0f)
        }
        val pipBoyReticleRimStroke = remember(sliceStrokeWidthPx) {
            Stroke(width = sliceStrokeWidthPx * 1.25f)
        }
        val sliceFocusRingShape = resolveRadialPieSliceFocusRingShape(look)
        val wedgePath = remember { Path() }

        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset { IntOffset(ringLeftPx, ringTopPx) }
                .size(geometry.ringDiameterDp)
                .scale(effectiveScale)
                .alpha(effectiveAlpha)
                .semantics { contentDescription = menuCd }
                .testTag("world_radial_ring"),
        ) {
            if (useFrostedGlass) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(geometry.outerRadiusDp * 2f)
                        .clip(CircleShape)
                        .themedLiquidGlass(
                            cornerRadius = geometry.outerRadiusDp,
                            alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
                            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
                        )
                        .testTag("world_radial_ring_frosted_backdrop"),
                )
            }
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(slices, innerRadiusPx, outerRadiusPx) {
                        // ui-audio-quiet: radial pie canvas tap delegates action/dismiss audio to callbacks
                        detectTapGestures(
                            onPress = { offset ->
                                val dx = offset.x - size.width * 0.5f
                                val dy = offset.y - size.height * 0.5f
                                val hitResult = hitTestRadialPie(dx, dy, innerRadiusPx, outerRadiusPx)
                                if (hitResult is RadialPieHitResult.Slice) {
                                    val slice = slices.getOrNull(hitResult.index)
                                    if (slice != null && slice.enabled) {
                                        focusedIndex = hitResult.index
                                    }
                                }
                            },
                            onTap = { offset ->
                                val dx = offset.x - size.width * 0.5f
                                val dy = offset.y - size.height * 0.5f
                                when (val hitResult = hitTestRadialPie(dx, dy, innerRadiusPx, outerRadiusPx)) {
                                    is RadialPieHitResult.Slice -> {
                                        val slice = slices.getOrNull(hitResult.index)
                                        if (slice != null && slice.enabled) {
                                            focusedIndex = hitResult.index
                                            onSelectAction(slice.action)
                                        }
                                    }

                                    RadialPieHitResult.CenterCancel, RadialPieHitResult.Outside -> handleDismiss()
                                }
                            },
                        )
                    },
            ) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.5f
                val ringCenter = Offset(cx, cy)
                val outerRect = Rect(cx - outerRadiusPx, cy - outerRadiusPx, cx + outerRadiusPx, cy + outerRadiusPx)
                val innerRect = Rect(cx - innerRadiusPx, cy - innerRadiusPx, cx + innerRadiusPx, cy + innerRadiusPx)

                if (isGlossSurface) {
                    drawFrutigerAeroOrbGloss(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        innerRadius = innerRadiusPx,
                        base = inactiveSliceColor,
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        glassEnabled = glassEnabled,
                        borderColor = inactiveSliceStroke,
                        borderWidthPx = sliceStrokeWidthPx,
                        drawBase = true,
                        drawRim = false,
                        drawOuterRim = false,
                    )
                }

                for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                    val slice = slices.getOrNull(i) ?: continue
                    val startAngle = RADIAL_PIE_START_OFFSET_DEG + i * RADIAL_PIE_SLICE_SWEEP_DEG
                    val isActive = !moreActionsFocused && slice.enabled && i == focusedIndex
                    val fillColor: Color
                    val borderColor: Color
                    when {
                        !slice.enabled -> {
                            fillColor = disabledSliceColor
                            borderColor = disabledSliceStroke
                        }

                        isActive -> {
                            fillColor = activeSliceColor
                            borderColor = activeSliceStroke
                        }

                        else -> {
                            fillColor = if (useFrostedGlass) {
                                inactiveSliceColor.copy(alpha = 0.58f)
                            } else {
                                inactiveSliceColor
                            }
                            borderColor = inactiveSliceStroke
                        }
                    }

                    if (isCyberpunk) {
                        drawCyberpunkFacetedRadialSegment(
                            center = ringCenter,
                            innerRadius = innerRadiusPx,
                            outerRadius = outerRadiusPx,
                            startAngleDeg = startAngle.toDouble(),
                            sweepAngleDeg = RADIAL_PIE_SLICE_SWEEP_DEG.toDouble(),
                            fillColor = fillColor,
                            borderColor = borderColor,
                            strokeWidthPx = if (isActive) sliceStrokeWidthPx * 1.5f else sliceStrokeWidthPx,
                            wedgePath = wedgePath,
                        )
                    } else {
                        wedgePath.reset()
                        wedgePath.arcTo(
                            rect = outerRect,
                            startAngleDegrees = startAngle,
                            sweepAngleDegrees = RADIAL_PIE_SLICE_SWEEP_DEG,
                            forceMoveTo = true,
                        )
                        wedgePath.arcTo(
                            rect = innerRect,
                            startAngleDegrees = startAngle + RADIAL_PIE_SLICE_SWEEP_DEG,
                            sweepAngleDegrees = -RADIAL_PIE_SLICE_SWEEP_DEG,
                            forceMoveTo = false,
                        )
                        wedgePath.close()
                        if (isAquaPorcelain && glassEnabled && isActive && aquaActivePalette != null && aquaActivePalette.flatFillColor == null) {
                            val wedgeBounds = wedgePath.getBounds()
                            drawPath(
                                path = wedgePath,
                                brush = Brush.verticalGradient(
                                    colorStops = aquaActivePalette.bodyStops.toTypedArray(),
                                    startY = wedgeBounds.top,
                                    endY = wedgeBounds.bottom,
                                ),
                            )
                            clipPath(wedgePath) {
                                val capH = (wedgeBounds.height * 0.44f).coerceAtLeast(4f)
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = aquaActivePalette.specularStops,
                                        startY = wedgeBounds.top,
                                        endY = wedgeBounds.top + capH,
                                    ),
                                    topLeft = Offset(wedgeBounds.left, wedgeBounds.top),
                                    size = Size(wedgeBounds.width, capH),
                                )
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = aquaActivePalette.bottomBounceStops,
                                        startY = wedgeBounds.top + wedgeBounds.height * 0.6f,
                                        endY = wedgeBounds.bottom,
                                    ),
                                    topLeft = Offset(wedgeBounds.left, wedgeBounds.top),
                                    size = Size(wedgeBounds.width, wedgeBounds.height),
                                )
                            }
                        } else if (isAquaPorcelain && glassEnabled && !isActive && slice.enabled) {
                            drawPath(path = wedgePath, color = fillColor)
                            drawPath(
                                path = wedgePath,
                                brush = Brush.verticalGradient(
                                    colorStops = arrayOf(
                                        0.0f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.16f else 0.08f),
                                        0.24f to aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.04f else 0.02f),
                                        0.55f to Color.Transparent,
                                        1.0f to cs.scrim.copy(alpha = if (lp.isLight) 0.04f else 0.08f),
                                    ),
                                    startY = cy - outerRadiusPx,
                                    endY = cy + outerRadiusPx,
                                ),
                            )
                        } else {
                            drawPath(path = wedgePath, color = fillColor)
                        }
                        if (useFrostedGlass) {
                            val startRad = startAngle * PI / 180.0
                            val startCos = cos(startRad).toFloat()
                            val startSin = sin(startRad).toFloat()
                            drawLine(
                                color = borderColor,
                                start = Offset(cx + innerRadiusPx * startCos, cy + innerRadiusPx * startSin),
                                end = Offset(cx + outerRadiusPx * startCos, cy + outerRadiusPx * startSin),
                                strokeWidth = sliceStrokeWidthPx,
                            )
                            drawArc(
                                color = borderColor,
                                startAngle = startAngle,
                                sweepAngle = RADIAL_PIE_SLICE_SWEEP_DEG,
                                useCenter = false,
                                topLeft = innerRect.topLeft,
                                size = innerRect.size,
                                style = sliceStroke,
                            )
                        } else {
                            drawPath(path = wedgePath, color = borderColor, style = sliceStroke)
                        }
                    }
                }

                if (isCyberpunk && cyberpunkColors != null) {
                    drawCyberpunkOctagonWireframe(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        strokeColor = cyberpunkColors.perimeterStroke,
                        haloColor = cyberpunkColors.haloColor,
                        strokeWidthPx = sliceStrokeWidthPx * 1.6f,
                        haloPadPx = sliceStrokeWidthPx * 2.0f,
                        cap = StrokeCap.Square,
                    )
                    drawCyberpunkOctagonWireframe(
                        center = ringCenter,
                        radius = innerRadiusPx,
                        strokeColor = cyberpunkColors.inactiveStroke,
                        haloColor = cyberpunkColors.haloColor,
                        strokeWidthPx = sliceStrokeWidthPx * 1.2f,
                        haloPadPx = sliceStrokeWidthPx * 1.4f,
                        cap = StrokeCap.Square,
                    )
                }

                if (isPipBoy && pipBoyTokens != null) {
                    drawCircle(
                        color = pipBoyTokens.scopeHalo,
                        radius = outerRadiusPx,
                        center = ringCenter,
                        style = pipBoyReticleHaloStroke,
                    )
                    drawCircle(
                        color = inactiveSliceStroke,
                        radius = outerRadiusPx,
                        center = ringCenter,
                        style = pipBoyReticleRimStroke,
                    )
                    drawPipBoyPeripheralCompassReticle(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        primaryTickColor = pipBoyTokens.scopeCardinalTick,
                        secondaryTickColor = pipBoyTokens.scopeMinorTick,
                        haloColor = pipBoyTokens.scopeHalo,
                    )
                }

                if (isAquaPorcelain && glassEnabled && outerRadiusPx > sliceStrokeWidthPx * 2f) {
                    drawCircle(
                        color = aquaPorcelainHighlight.copy(alpha = if (lp.isLight) 0.55f else 0.22f),
                        radius = outerRadiusPx - sliceStrokeWidthPx,
                        center = ringCenter,
                        style = sliceStroke,
                    )
                }

                if (isGlossSurface) {
                    val activePeak = ColorContrast.aeroGlossUpperPeak(
                        ColorContrast.relativeLuminance(activeSliceColor),
                    )
                    val inactivePeak = ColorContrast.aeroGlossUpperPeak(
                        ColorContrast.relativeLuminance(inactiveSliceColor),
                    )
                    val sheenBase = if (activePeak < inactivePeak) activeSliceColor else inactiveSliceColor
                    drawFrutigerAeroOrbGloss(
                        center = ringCenter,
                        radius = outerRadiusPx,
                        innerRadius = innerRadiusPx,
                        base = sheenBase,
                        accent = aeroGlossColors.accent,
                        highlight = aeroGlossColors.highlight,
                        glassEnabled = glassEnabled,
                        borderColor = inactiveSliceStroke,
                        borderWidthPx = sliceStrokeWidthPx,
                        drawBase = false,
                        drawRim = true,
                        drawOuterRim = true,
                    )
                }
            }

            // Focusable accessible hit target + crisp label for each of the 8 slices
            for (i in 0 until RADIAL_PIE_SLICE_COUNT) {
                val slice = slices.getOrNull(i) ?: continue
                val midAngleRad = ((RADIAL_PIE_START_OFFSET_DEG + (i + 0.5f) * RADIAL_PIE_SLICE_SWEEP_DEG) * PI / 180.0)
                val labelCenterX = ringDiameterPx * 0.5f + (midRadiusPx * cos(midAngleRad)).toFloat()
                val labelCenterY = ringDiameterPx * 0.5f + (midRadiusPx * sin(midAngleRad)).toFloat()
                val isActive = slice.enabled && i == focusedIndex
                val labelColor = when {
                    !slice.enabled -> disabledSliceText
                    isActive -> activeSliceText
                    else -> inactiveSliceText
                }
                val sliceCd = if (slice.stateDescription != null) {
                    "${slice.label}, ${slice.stateDescription}"
                } else {
                    slice.label
                }

                CompositionLocalProvider(LocalFocusRingShape provides sliceFocusRingShape) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(AbsoluteAlignment.TopLeft)
                            .absoluteOffset {
                                IntOffset(
                                    x = (labelCenterX - sliceTargetPx * 0.5f).roundToInt(),
                                    y = (labelCenterY - sliceTargetPx * 0.5f).roundToInt(),
                                )
                            }
                            .size(geometry.sliceTargetDp)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused && slice.enabled) {
                                    focusedIndex = i
                                }
                            }
                            .semantics(mergeDescendants = true) {
                                contentDescription = sliceCd
                                role = Role.Button
                                if (!slice.enabled) {
                                    disabled()
                                }
                                slice.stateDescription?.let { stateDescription = it }
                            }
                            .audioClickable(
                                enabled = slice.enabled,
                                onClickLabel = slice.label,
                                role = Role.Button,
                                sound = null,
                                onClick = {
                                    focusedIndex = i
                                    onSelectAction(slice.action)
                                },
                            )
                            .testTag("world_radial_slice_${slice.action.name.lowercase()}"),
                    ) {
                        Text(
                            text = slice.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                            ),
                            color = labelColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // Center hub showing target icon, resolved target name, and CANCEL
            ThemedClickableSurface(
                onClick = handleDismiss,
                playInteractionSound = false,
                applySurfaceTreatment = !useFrostedGlass,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = cs.hudOverlaySurface(look),
                contentColor = cs.onSurface,
                border = resolveRadialPieButtonBorder(
                    look = look,
                    fallbackColor = cs.hudOverlayBorderColor(look),
                ),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(geometry.hubDiameterDp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = cancelCd
                        role = Role.Button
                    }
                    .testTag("world_radial_cancel_hub"),
            ) {
                val hubColors = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.TargetCrosshair,
                        contentDescription = null,
                        tint = hubColors.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = targetName,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = hubColors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Text(
                        text = cancelLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                        ),
                        color = hubColors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        // Compact "More Actions" escalation pill directly below the radial ring (flips above if near bottom safe edge)
        val effectiveSafeLeftPx = maxOf(safeLeftPx, radialSafePane.leftPx)
        val effectiveSafeTopPx = maxOf(safeTopPx, radialSafePane.topPx)
        val effectiveSafeRightPx = maxOf(safeRightPx, (viewportWidthPx - radialSafePane.rightPx).coerceAtLeast(0f))
        val effectiveSafeBottomPx = maxOf(safeBottomPx, (viewportHeightPx - radialSafePane.bottomPx).coerceAtLeast(0f))
        val minMoreLeftPx = effectiveSafeLeftPx + edgePadPx
        val minMoreTopPx = effectiveSafeTopPx + edgePadPx
        val maxMoreRightPx = viewportWidthPx - effectiveSafeRightPx - edgePadPx
        val maxMoreBottomPx = viewportHeightPx - effectiveSafeBottomPx - edgePadPx
        val safeAvailableWidthDp = with(density) { (maxMoreRightPx - minMoreLeftPx).coerceAtLeast(0f).toDp() }

        val pillAnchorModifier = Modifier
            .align(AbsoluteAlignment.TopLeft)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val pillW = placeable.width.toFloat()
                val pillH = placeable.height.toFloat()
                val belowPillTopPx = centerYPx + outerRadiusPx + moreGapPx
                val abovePillTopPx = centerYPx - outerRadiusPx - moreGapPx - pillH
                val maxMoreTopPx = (maxMoreBottomPx - pillH).coerceAtLeast(minMoreTopPx)
                val morePillTopPx = if (belowPillTopPx + pillH <= maxMoreBottomPx) {
                    belowPillTopPx.coerceIn(minMoreTopPx, maxMoreTopPx)
                } else {
                    abovePillTopPx.coerceIn(minMoreTopPx, maxMoreTopPx)
                }
                val morePillLeftPx = computeClampedPillLeftPx(
                    centerXPx = centerXPx,
                    pillWidthPx = pillW,
                    viewportWidthPx = viewportWidthPx,
                    edgePadPx = edgePadPx,
                    safeLeftPx = effectiveSafeLeftPx,
                    safeRightPx = effectiveSafeRightPx,
                )
                layout(placeable.width, placeable.height) {
                    placeable.place(morePillLeftPx.roundToInt(), morePillTopPx.roundToInt())
                }
            }
            .scale(effectiveScale)
            .alpha(effectiveAlpha)

        val hasSecondaryPill = secondaryPillLabel != null && onSecondaryPillClick != null
        val hasParticleOwnerPill = particleOwnerPillLabel != null && onParticleOwnerPillClick != null
        if (hasSecondaryPill || hasParticleOwnerPill) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    LocalLinkpointLook.current.densityTokens.compactSpacing,
                    Alignment.CenterHorizontally,
                ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = pillAnchorModifier.widthIn(max = safeAvailableWidthDp),
            ) {
                ThemedClickableSurface(
                    onClick = onMoreActions,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = look.buttonShape,
                    color = cs.hudOverlaySurface(look),
                    contentColor = cs.onSurface,
                    border = resolveRadialPieButtonBorder(
                        look = look,
                        fallbackColor = cs.hudOverlayBorderColor(look),
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                        .focusRequester(moreActionsFocusRequester)
                        .onFocusChanged { moreActionsFocused = it.isFocused }
                        .semantics(mergeDescendants = true) {
                            contentDescription = moreActionsLabel
                            role = Role.Button
                        }
                        .testTag("world_radial_more_actions"),
                ) {
                    val pillColors = MaterialTheme.colorScheme
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                    ) {
                        Text(
                            text = moreActionsLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = pillColors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            tint = pillColors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (hasSecondaryPill) {
                    ThemedClickableSurface(
                        onClick = onSecondaryPillClick,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        shape = look.buttonShape,
                        color = cs.hudOverlaySurface(look),
                        contentColor = cs.onSurface,
                        border = resolveRadialPieButtonBorder(
                            look = look,
                            fallbackColor = cs.hudOverlayBorderColor(look),
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                            .semantics(mergeDescendants = true) {
                                contentDescription = secondaryPillLabel
                                role = Role.Button
                            }
                            .testTag(secondaryPillTestTag ?: "world_radial_secondary_action"),
                    ) {
                        val pillColors = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = secondaryPillLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = pillColors.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (hasParticleOwnerPill) {
                    ThemedClickableSurface(
                        onClick = onParticleOwnerPillClick,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        shape = look.buttonShape,
                        color = cs.hudOverlaySurface(look),
                        contentColor = cs.onSurface,
                        border = resolveRadialPieButtonBorder(
                            look = look,
                            fallbackColor = if (particleOwnerPillBlocked) cs.hudOverlayBorderColor(look) else cs.error,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP)
                            .semantics(mergeDescendants = true) {
                                contentDescription = particleOwnerPillLabel
                                role = Role.Button
                            }
                            .testTag("world_radial_block_particle_owner"),
                    ) {
                        val pillColors = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.BlockBan,
                                contentDescription = null,
                                tint = if (particleOwnerPillBlocked) pillColors.primary else pillColors.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = particleOwnerPillLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = if (particleOwnerPillBlocked) pillColors.primary else pillColors.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            ThemedClickableSurface(
                onClick = onMoreActions,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.buttonShape,
                color = cs.hudOverlaySurface(look),
                contentColor = cs.onSurface,
                border = resolveRadialPieButtonBorder(
                    look = look,
                    fallbackColor = cs.hudOverlayBorderColor(look),
                ),
                modifier = pillAnchorModifier
                    .widthIn(max = safeAvailableWidthDp)
                    .defaultMinSize(
                        minWidth = minOf(160.dp, safeAvailableWidthDp),
                        minHeight = RADIAL_PIE_MORE_PILL_HEIGHT_DP,
                    )
                    .focusRequester(moreActionsFocusRequester)
                    .onFocusChanged { moreActionsFocused = it.isFocused }
                    .semantics(mergeDescendants = true) {
                        contentDescription = moreActionsLabel
                        role = Role.Button
                    }
                    .testTag("world_radial_more_actions"),
            ) {
                val pillColors = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = moreActionsLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = pillColors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = null,
                        tint = pillColors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * Resolves the border stroke for radial pie menu buttons (`ThemedClickableSurface`).
 * Returns `null` under retro bevel packs (`WIN95_CLASSIC`, `WINAMP_CLASSIC`) so
 * `LookResolver` sharp-bevel border suppression and 3D bevel rendering stay active,
 * and under [CardStyle.TONAL] packs so tonal elevation separates surfaces without strokes.
 */
internal fun resolveRadialPieButtonBorder(
    look: ResolvedLook,
    fallbackColor: Color,
): androidx.compose.foundation.BorderStroke? = if (look.usesRetroBevelChrome() || look.look.card == CardStyle.TONAL) {
    null
} else {
    look.borderStroke(color = fallbackColor, width = 1.dp)
}

/**
 * Resolved slice fills, borders, and calibrated text colors for [WorldRadialPieMenuContent].
 */
internal data class RadialPieSliceColors(
    val activeFill: Color,
    val activeStroke: Color,
    val activeText: Color,
    val inactiveFill: Color,
    val inactiveStroke: Color,
    val inactiveText: Color,
    val disabledFill: Color,
    val disabledStroke: Color,
    val disabledText: Color,
    val activeHighlight: Color = Color.Unspecified,
)

internal const val RADIAL_PIE_FROSTED_BACKDROP_ALPHA: Float = 0.74f
internal const val RADIAL_PIE_FROSTED_BACKDROP_REFRACTION: Float = 0.85f

internal fun isPipBoyRadialPieLook(look: ResolvedLook): Boolean = look.navChrome == NavChrome.PIP_BOY || look.look.card == CardStyle.CRT

/**
 * Resolves the focus ring shape for individual radial pie slice targets: uses
 * [ResolvedLook.buttonShape] for Pip-Boy and Cyberpunk (`RadialHudStyle.CYBERPUNK_OCTAGON`),
 * preserving [CircleShape] for Stargate and all other sibling layout packs.
 */
internal fun resolveRadialPieSliceFocusRingShape(look: ResolvedLook): Shape = if (
    isPipBoyRadialPieLook(look) || look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON
) {
    look.buttonShape
} else {
    CircleShape
}

/**
 * Resolves [WorldRadialPieMenuContent] slice fills, borders, and label ink for [look].
 * Under [SurfaceTreatment.GLOSS], enforces opaque fills when [glassEnabled] is `false`, derives
 * WCAG-verified outer rims via [resolveFrutigerAeroOuterRimColor], and calibrates active/inactive
 * slice labels via [ColorContrast.bestOnGlossedColor].
 * Under Pip-Boy CRT chrome ([NavChrome.PIP_BOY] or [CardStyle.CRT]), derives active and inactive
 * slice borders from [resolvePipBoyRuntimeContrastTokens] and clamps both via
 * [ColorContrast.ensureMinContrastAgainstAll] to at least [ColorContrast.WCAG_AA_CHROME] (`3.0:1`)
 * across `hudOverlaySurface`, `primaryContainer`, and composited black/white 3D viewport backdrops.
 * Under [SurfaceTreatment.FROSTED], routes inactive slice dividers and labels through the
 * [ResolvedLook.liquidGlassRimBorder] and [ResolvedLook.liquidGlassForeground] tokens calibrated
 * against the radial backdrop's [ColorContrast.liquidGlassCompositeEnvelope] when [glassEnabled]
 * is `true`, and falls back to opaque fills with standard chrome strokes and `onSurface` ink when
 * [glassEnabled] is `false`.
 */
internal fun resolveRadialPieSliceColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    glassEnabled: Boolean,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        trackFill = extra.trackFill,
        highContrast = highContrast,
    ),
): RadialPieSliceColors {
    val surfaceTreatment = look.surfaceTreatment
    // Callers may pass pre-resolved high-contrast tokens without repeating the
    // flag; the tokens carry it so contrast floors cannot silently drop.
    val effectiveHighContrast = highContrast || stateTokens.highContrast
    val textFloor = if (effectiveHighContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
    val chromeFloor = if (effectiveHighContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
    if (surfaceTreatment == SurfaceTreatment.GLOSS) {
        val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extra)
        val activeFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(colorScheme.primaryContainer, glassEnabled),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        val inactiveFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(colorScheme.hudOverlaySurface(look), glassEnabled),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        val disabledFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(
                stateTokens.hudDisabledContainerColor,
                glassEnabled,
            ),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        return RadialPieSliceColors(
            activeFill = activeFill,
            activeStroke = resolveFrutigerAeroOuterRimColor(activeFill, aeroColors.accent, minRatio = chromeFloor),
            activeText = ColorContrast.bestOnGlossedColor(
                base = activeFill,
                highlight = aeroColors.highlight,
                preferred = colorScheme.onPrimaryContainer,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            ),
            inactiveFill = inactiveFill,
            inactiveStroke = resolveFrutigerAeroOuterRimColor(inactiveFill, aeroColors.accent, minRatio = chromeFloor),
            inactiveText = ColorContrast.bestOnGlossedColor(
                base = inactiveFill,
                highlight = aeroColors.highlight,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onPrimaryContainer,
                minRatio = textFloor,
            ),
            disabledFill = disabledFill,
            disabledStroke = stateTokens.hudDisabledBorderColor,
            disabledText = if (effectiveHighContrast) {
                ColorContrast.bestOnGlossedColor(
                    base = disabledFill,
                    highlight = aeroColors.highlight,
                    preferred = stateTokens.hudDisabledContentColor,
                    alternate = colorScheme.onSurface,
                    minRatio = textFloor,
                )
            } else {
                stateTokens.hudDisabledContentColor
            },
        )
    }
    if (isPipBoyRadialPieLook(look)) {
        val pipBoyTokens = resolvePipBoyRuntimeContrastTokens(
            colorScheme = colorScheme,
            isLight = extra.isLight,
            trackOutline = extra.trackFill,
        )
        val inactiveFill = colorScheme.hudOverlaySurface(look)
        val activeFill = colorScheme.primaryContainer
        val sliceBackdrops = listOf(
            inactiveFill.copy(alpha = 1f),
            ColorContrast.compositeOver(inactiveFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(inactiveFill, ColorContrast.WHITE),
            activeFill.copy(alpha = 1f),
            ColorContrast.compositeOver(activeFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(activeFill, ColorContrast.WHITE),
        )
        val activeStroke = ColorContrast.ensureMinContrastAgainstAll(
            fg = pipBoyTokens.outgoingLiveRowBorder,
            backgrounds = sliceBackdrops,
            minRatio = chromeFloor,
        )
        val inactiveStroke = ColorContrast.ensureMinContrastAgainstAll(
            fg = pipBoyTokens.inactiveBorder,
            backgrounds = sliceBackdrops,
            minRatio = chromeFloor,
        )
        return RadialPieSliceColors(
            activeFill = activeFill,
            activeStroke = activeStroke,
            activeText = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onPrimaryContainer,
                backgrounds = sliceBackdrops.subList(3, 6),
                minRatio = textFloor,
            ),
            inactiveFill = inactiveFill,
            inactiveStroke = inactiveStroke,
            inactiveText = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onSurface,
                backgrounds = sliceBackdrops.subList(0, 3),
                minRatio = textFloor,
            ),
            disabledFill = stateTokens.hudDisabledContainerColor,
            disabledStroke = stateTokens.hudDisabledBorderColor,
            disabledText = stateTokens.hudDisabledContentColor,
        )
    }
    if (look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON) {
        val cyberpunk = resolveCyberpunkRadialColors(
            colorScheme = colorScheme,
            extra = extra,
            look = look,
            highContrast = effectiveHighContrast,
        )
        return RadialPieSliceColors(
            activeFill = cyberpunk.activeFill,
            activeStroke = cyberpunk.activeStroke,
            activeText = cyberpunk.activeText,
            inactiveFill = cyberpunk.inactiveFill,
            inactiveStroke = cyberpunk.inactiveStroke,
            inactiveText = cyberpunk.inactiveText,
            disabledFill = stateTokens.hudDisabledContainerColor,
            disabledStroke = stateTokens.hudDisabledBorderColor,
            disabledText = stateTokens.hudDisabledContentColor,
        )
    }
    if (surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val porcelainHighlight = if (extra.isLight) colorScheme.surfaceContainerLowest else extra.specularHighlight
        val rawActiveBase = highContrastGlossFill(
            colorScheme.primaryContainer.copy(alpha = 1f),
            effectiveHighContrast,
        )
        val activeGel = resolveMacAquaGelStyle(
            containerColor = rawActiveBase,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onPrimaryContainer,
            alternateForeground = colorScheme.onSurface,
            minContrastRatio = textFloor,
        )
        val activeFill = activeGel.base.copy(alpha = 1f)
        val activeEnvelope = if (glassEnabled) {
            listOf(activeFill, activeGel.specularPeakSurface)
        } else {
            listOf(activeFill)
        }

        val rawInactiveBase = highContrastGlossFill(
            colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
            effectiveHighContrast,
        )
        val inactiveGel = resolveMacAquaGelStyle(
            containerColor = rawInactiveBase,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = textFloor,
        )
        val inactiveFill = if (glassEnabled) inactiveGel.base else inactiveGel.base.copy(alpha = 1f)
        val porcelainEnvelope = resolveMacAquaPorcelainEnvelope(
            fill = inactiveFill,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            specularPeak = inactiveGel.specularPeakSurface,
            isLight = extra.isLight,
            glassEnabled = glassEnabled,
        )

        val disabledFill = highContrastGlossFill(
            if (!glassEnabled) {
                colorScheme.surfaceContainerLowest.copy(alpha = 1f)
            } else {
                stateTokens.hudDisabledContainerColor
            },
            effectiveHighContrast,
        )
        val disabledOpaque = disabledFill.copy(alpha = 1f)
        return RadialPieSliceColors(
            activeFill = activeFill,
            activeStroke = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = activeEnvelope,
                minRatio = chromeFloor,
            ),
            activeText = ColorContrast.ensureMinContrastAgainstAll(
                fg = activeGel.contentColor ?: colorScheme.onPrimaryContainer,
                backgrounds = activeEnvelope,
                minRatio = textFloor,
            ),
            inactiveFill = inactiveFill,
            inactiveStroke = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outline,
                backgrounds = porcelainEnvelope,
                minRatio = chromeFloor,
            ),
            inactiveText = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onSurface,
                backgrounds = porcelainEnvelope,
                minRatio = textFloor,
            ),
            disabledFill = disabledFill,
            disabledStroke = if (effectiveHighContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = stateTokens.hudDisabledBorderColor,
                    backgrounds = listOf(disabledOpaque),
                    minRatio = chromeFloor,
                )
            } else {
                stateTokens.hudDisabledBorderColor
            },
            disabledText = if (effectiveHighContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = stateTokens.hudDisabledContentColor,
                    backgrounds = listOf(disabledOpaque),
                    minRatio = textFloor,
                )
            } else {
                stateTokens.hudDisabledContentColor
            },
            activeHighlight = activeGel.highlight,
        )
    }
    val isFrostedSurface = surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedSurface && glassEnabled
    val frostedEnvelope = if (useFrostedGlass) {
        val baseTint = if (look.paletteOverlayEnabled) {
            ColorContrast.applyLiquidGlassOverlayTint(
                tint = colorScheme.surfaceContainerHigh,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
        } else {
            colorScheme.surfaceContainerHigh
        }
        val backdropTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = baseTint,
            alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
            minTextContrast = textFloor,
        )
        ColorContrast.liquidGlassCompositeEnvelope(
            tint = backdropTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
        )
    } else {
        emptyList()
    }
    return RadialPieSliceColors(
        activeFill = colorScheme.primaryContainer,
        activeStroke = colorScheme.onPrimaryContainer.copy(alpha = 0.28f),
        activeText = colorScheme.onPrimaryContainer,
        inactiveFill = if (isFrostedSurface && !glassEnabled) {
            colorScheme.hudOverlaySurface(look).copy(alpha = 1f)
        } else {
            colorScheme.hudOverlaySurface(look)
        },
        inactiveStroke = if (useFrostedGlass) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = look.liquidGlassRimBorder,
                backgrounds = frostedEnvelope,
                minRatio = chromeFloor,
            )
        } else {
            colorScheme.onSurface.copy(alpha = 0.16f)
        },
        inactiveText = if (useFrostedGlass) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = look.liquidGlassForeground,
                backgrounds = frostedEnvelope,
                minRatio = textFloor,
            )
        } else {
            colorScheme.onSurface
        },
        disabledFill = if (isFrostedSurface && !glassEnabled) {
            colorScheme.surfaceContainerLowest.copy(alpha = 1f)
        } else {
            stateTokens.hudDisabledContainerColor
        },
        disabledStroke = stateTokens.hudDisabledBorderColor,
        disabledText = stateTokens.hudDisabledContentColor,
    )
}

/**
 * In high contrast, a mid-luminance gloss fill cannot reach a 7:1 text ratio
 * with any foreground against both the base fill and its peak specular gloss
 * (black needs fill luminance >= 0.30, white <= 0.10).
 * Shift the fill away from whichever endpoint (black/white) already contrasts
 * better, by the smallest blend that makes 7:1 reachable. No-op otherwise.
 */
private fun highContrastGlossFill(
    fill: Color,
    highContrast: Boolean,
    highlight: Color? = null,
): Color {
    if (!highContrast) return fill
    val opaque = fill.copy(alpha = 1f)
    fun minEndpointRatio(endpoint: Color, candidate: Color): Double {
        val baseRatio = ColorContrast.contrastRatio(endpoint, candidate)
        if (highlight == null) return baseRatio
        val glossed = ColorContrast.aeroGlossCompositedSurface(candidate, highlight)
        return minOf(baseRatio, ColorContrast.contrastRatio(endpoint, glossed))
    }
    val whiteRatio = minEndpointRatio(ColorContrast.WHITE, opaque)
    val blackRatio = minEndpointRatio(ColorContrast.BLACK, opaque)
    if (maxOf(whiteRatio, blackRatio) >= 7.0) return fill
    val endpoint = if (whiteRatio >= blackRatio) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = ColorContrast.blend(opaque, away, mid)
        if (minEndpointRatio(endpoint, candidate) >= 7.0) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi).copy(alpha = fill.alpha)
}
