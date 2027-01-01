package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.viewer.data.radialPieMenuEnabled
import kotlin.math.atan2
import kotlin.math.hypot

/** Active presentation mode for a picked in-world object or avatar in [WorldScreen]. */
enum class WorldPickPresentation {
    RADIAL_PIE,
    ACTION_SHEET,
}

fun resolveWorldPickPresentation(radialPieMenuEnabled: Boolean): WorldPickPresentation = if (radialPieMenuEnabled) WorldPickPresentation.RADIAL_PIE else WorldPickPresentation.ACTION_SHEET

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

const val RADIAL_PIE_SLICE_COUNT = 8
const val RADIAL_PIE_SLICE_SWEEP_DEG = 45f
const val RADIAL_PIE_START_OFFSET_DEG = -112.5f

/** Result of hit-testing a point relative to the center of the radial pie ring. */
sealed interface RadialPieHitResult {
    data class Slice(val index: Int, val action: RadialPieAction) : RadialPieHitResult

    data object CenterCancel : RadialPieHitResult

    data object Outside : RadialPieHitResult
}

/** Resolved display and gating state for a single radial pie menu wedge. */
data class RadialPieSliceState(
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
fun resolveRadialMenuSafePane(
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
fun computeRadialMenuAnchor(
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
    topLeadingClearanceWidthPx: Float = 0f,
    topLeadingClearanceHeightPx: Float = 0f,
    topCenterClearanceWidthPx: Float = 0f,
    topCenterClearanceStartOffsetPx: Float = 0f,
    topCenterClearanceHeightPx: Float = 0f,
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
    val safeCenterX = leftInset + (safeW - leftInset - rightInset).coerceAtLeast(0f) * 0.5f
    val rawX = tapXPx?.takeIf { it.isFinite() } ?: safeCenterX
    val clampedX = if (maxX <= minX) {
        safeCenterX
    } else {
        rawX.coerceIn(minX, maxX)
    }
    val leadingTopInset = resolveRegionalTopLeadingExclusionClampPx(
        baseSafeTopPx = topInset,
        overlayLeftPx = clampedX - safeMargin,
        overlayRightPx = clampedX + safeMargin,
        containerWidthPx = safeW,
        leadingOccupiedWidthPx = topLeadingClearanceWidthPx,
        leadingClearanceTopPx = topLeadingClearanceHeightPx,
        layoutDirection = layoutDirection,
    )
    val effectiveTopInset = resolveRegionalTopCenterExclusionClampPx(
        baseSafeTopPx = leadingTopInset,
        overlayLeftPx = clampedX - safeMargin,
        overlayRightPx = clampedX + safeMargin,
        containerWidthPx = safeW,
        centerOccupiedWidthPx = topCenterClearanceWidthPx,
        centerClearanceTopPx = topCenterClearanceHeightPx,
        contentStartOffsetPx = topCenterClearanceStartOffsetPx,
        layoutDirection = layoutDirection,
    )
    val minY = effectiveTopInset + safeMargin
    val maxY = safeH - bottomInset - safeMargin
    val safeCenterY = effectiveTopInset + (safeH - effectiveTopInset - bottomInset).coerceAtLeast(0f) * 0.5f
    val rawY = tapYPx?.takeIf { it.isFinite() } ?: safeCenterY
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
fun hitTestRadialPie(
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
fun resolveRadialPieSlices(
    isAvatar: Boolean,
    hasTargetId: Boolean,
    isSelfAvatar: Boolean,
    hasOwnerProfileId: Boolean,
    canPerformWorldInventoryActions: Boolean,
    isMuted: Boolean,
    touchBlockedByRlva: Boolean,
    sitBlockedByRlva: Boolean,
    takeBlockedByRlva: Boolean = false,
    payBlockedByRlva: Boolean = false,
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
    takeRlvaBlockedState: String = rlvaBlockedState,
    payRlvaBlockedState: String = rlvaBlockedState,
): List<RadialPieSliceState> {
    val touchEnabled = !isAvatar && !touchBlockedByRlva
    val touchState = when {
        isAvatar -> unavailableState
        touchBlockedByRlva -> touchRlvaBlockedState
        else -> null
    }
    val payEnabled = hasTargetId && (!isAvatar || !isSelfAvatar) && !payBlockedByRlva
    val payState = when {
        !hasTargetId || (isAvatar && isSelfAvatar) -> unavailableState
        payBlockedByRlva -> payRlvaBlockedState
        else -> null
    }
    val profileEnabled = if (isAvatar) hasTargetId else hasOwnerProfileId
    val profileState = if (profileEnabled) null else unavailableState
    val muteEnabled = hasTargetId && (!isAvatar || !isSelfAvatar)
    val muteState = if (muteEnabled) null else unavailableState
    val takeEnabled = !isAvatar && canPerformWorldInventoryActions && !takeBlockedByRlva
    val takeState = when {
        isAvatar || !canPerformWorldInventoryActions -> unavailableState
        takeBlockedByRlva -> takeRlvaBlockedState
        else -> null
    }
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
fun nextRadialSliceIndex(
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
