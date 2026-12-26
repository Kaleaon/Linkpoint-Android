package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import kotlin.math.abs

internal const val SOUND_RADAR_PILL_EDGE_MARGIN_DP: Float = 6f
internal const val SOUND_RADAR_PILL_MAX_WIDTH_DP: Float = 228f
internal const val SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP: Float = 112f
internal const val SOUND_RADAR_PILL_RING_CLEARANCE_DP: Float = 8f
internal const val SOUND_RADAR_PILL_OBSTACLE_CLEARANCE_DP: Float = 6f
internal const val SOUND_RADAR_PILL_VERTICAL_GAP_DP: Float = 8f

/**
 * Pure-layout calculation of the peripheral radar ring diameter inside the HUD-cleared safe box.
 * Ensures the ring never collides with top/bottom HUD chrome, safe insets, or side drawers.
 */
internal fun computeSoundRadarDiameterDp(
    availableWidth: Dp,
    availableHeight: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val limiting = minOf(availableWidth, availableHeight)
    val maxAllowed = (limiting - 16.dp).coerceAtLeast(0.dp)
    if (maxAllowed <= 0.dp) return 0.dp
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val target = limiting * 0.68f * clampedScale
    return target.coerceIn(112.dp * clampedScale, 288.dp * clampedScale).coerceAtMost(maxAllowed)
}

/**
 * Converts listener-relative [azimuthRad] (`0` = front, `+PI/2` = right, `-PI/2` = left, `±PI` = back)
 * into Compose `Canvas.drawArc` degrees (`-90°` = 12 o'clock / top, `0°` = 3 o'clock / right).
 */
internal fun soundRadarAzimuthToCanvasDeg(azimuthRad: Float): Float = Math.toDegrees(azimuthRad.toDouble()).toFloat() - 90f

internal enum class SoundRadarPillEdge {
    LEFT,
    RIGHT,
}

/** Inclusive vertical interval `[topDp, bottomDp]` in dp coordinates local to the radar overlay canvas. */
internal data class SoundRadarVerticalInterval(
    val topDp: Float,
    val bottomDp: Float,
) {
    val heightDp: Float get() = (bottomDp - topDp).coerceAtLeast(0f)
}

/**
 * Resolved obstacle-aware layout geometry for [SoundRadarOverlay] in local overlay dp coordinates
 * (`[0, overlayWidthDp] x [0, overlayHeightDp]`).
 */
internal data class SoundRadarObstacleAwareLayout(
    val ringTopInsetDp: Float,
    val ringBottomInsetDp: Float,
    val ringStartInsetDp: Float,
    val ringEndInsetDp: Float,
    val ringDiameterDp: Float,
    val ringBoundsLocal: HudRect?,
    val leftEdgeMaxPillWidthDp: Float,
    val rightEdgeMaxPillWidthDp: Float,
    val leftEdgeSafeIntervals: List<SoundRadarVerticalInterval>,
    val rightEdgeSafeIntervals: List<SoundRadarVerticalInterval>,
)

/** Input pill measurement in dp for pure-Kotlin vertical lane placement. */
internal data class SoundRadarPillLayoutRequest(
    val index: Int,
    val widthDp: Float,
    val heightDp: Float,
    val desiredCenterYDp: Float,
)

/** Resolved placement of a pill in local overlay dp coordinates. */
internal data class SoundRadarPlacedPill(
    val index: Int,
    val boundsLocal: HudRect,
)

/**
 * Computes safe vertical edge intervals, per-edge unobstructed pill width caps, and center radar
 * ring insets from active HUD [obstacleRects] (in viewport dp coordinates).
 *
 * When [obstacleRects] is empty, all center ring insets are `0f`, preserving the exact default
 * radar ring geometry.
 */
internal fun computeSoundRadarObstacleAwareLayout(
    overlayWidthDp: Float,
    overlayHeightDp: Float,
    overlayOriginXdp: Float,
    overlayOriginYdp: Float,
    showRadarRing: Boolean,
    obstacleRects: List<HudRect>,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    edgeMarginDp: Float = SOUND_RADAR_PILL_EDGE_MARGIN_DP,
    maxPillWidthDp: Float = SOUND_RADAR_PILL_MAX_WIDTH_DP,
    minReadablePillWidthDp: Float = SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP,
    ringClearanceDp: Float = SOUND_RADAR_PILL_RING_CLEARANCE_DP,
    obstacleClearanceDp: Float = SOUND_RADAR_PILL_OBSTACLE_CLEARANCE_DP,
): SoundRadarObstacleAwareLayout {
    if (
        !overlayWidthDp.isFinite() ||
        !overlayHeightDp.isFinite() ||
        overlayWidthDp <= 0f ||
        overlayHeightDp <= 0f
    ) {
        return SoundRadarObstacleAwareLayout(
            ringTopInsetDp = 0f,
            ringBottomInsetDp = 0f,
            ringStartInsetDp = 0f,
            ringEndInsetDp = 0f,
            ringDiameterDp = 0f,
            ringBoundsLocal = null,
            leftEdgeMaxPillWidthDp = 0f,
            rightEdgeMaxPillWidthDp = 0f,
            leftEdgeSafeIntervals = emptyList(),
            rightEdgeSafeIntervals = emptyList(),
        )
    }

    val localObstacles = ArrayList<HudRect>(obstacleRects.size)
    for (rect in obstacleRects) {
        if (
            !rect.left.isFinite() ||
            !rect.top.isFinite() ||
            !rect.right.isFinite() ||
            !rect.bottom.isFinite()
        ) {
            continue
        }
        val left = (rect.left - overlayOriginXdp).coerceIn(0f, overlayWidthDp)
        val top = (rect.top - overlayOriginYdp).coerceIn(0f, overlayHeightDp)
        val right = (rect.right - overlayOriginXdp).coerceIn(0f, overlayWidthDp)
        val bottom = (rect.bottom - overlayOriginYdp).coerceIn(0f, overlayHeightDp)
        if (right > left && bottom > top) {
            val _ = localObstacles.add(HudRect(left = left, top = top, right = right, bottom = bottom))
        }
    }

    var ringTopInset = 0f
    var ringBottomInset = 0f
    val centerBandLeft = overlayWidthDp * 0.35f
    val centerBandRight = overlayWidthDp * 0.65f
    for (obs in localObstacles) {
        if (obs.left < centerBandRight && obs.right > centerBandLeft) {
            if (obs.top <= 8f && obs.bottom < overlayHeightDp * 0.55f) {
                ringTopInset = maxOf(ringTopInset, (obs.bottom + 4f).coerceAtMost(overlayHeightDp))
            } else if (obs.bottom >= overlayHeightDp - 8f && obs.top > overlayHeightDp * 0.45f) {
                ringBottomInset = maxOf(ringBottomInset, (overlayHeightDp - obs.top + 4f).coerceAtMost(overlayHeightDp))
            }
        }
    }
    if (ringTopInset + ringBottomInset > overlayHeightDp) {
        val scale = overlayHeightDp / (ringTopInset + ringBottomInset)
        ringTopInset *= scale
        ringBottomInset *= scale
    }

    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val ringAvailW = overlayWidthDp
    val ringAvailH = (overlayHeightDp - ringTopInset - ringBottomInset).coerceAtLeast(0f)
    val ringDiameter = if (showRadarRing) {
        computeSoundRadarDiameterDp(
            availableWidth = ringAvailW.dp,
            availableHeight = ringAvailH.dp,
            scale = clampedScale,
        ).value
    } else {
        0f
    }
    val ringBoundsLocal = if (showRadarRing && ringDiameter > 0f) {
        val ringCenterX = ringAvailW * 0.5f
        val ringCenterY = ringTopInset + ringAvailH * 0.5f
        val radius = ringDiameter * 0.5f
        HudRect(
            left = (ringCenterX - radius).coerceIn(0f, overlayWidthDp),
            top = (ringCenterY - radius).coerceIn(0f, overlayHeightDp),
            right = (ringCenterX + radius).coerceIn(0f, overlayWidthDp),
            bottom = (ringCenterY + radius).coerceIn(0f, overlayHeightDp),
        )
    } else {
        null
    }

    val baseMaxWidth = minOf(maxPillWidthDp * clampedScale, overlayWidthDp * 0.44f)

    fun solveEdge(isLeft: Boolean): Pair<Float, List<SoundRadarVerticalInterval>> {
        val minTop = edgeMarginDp.coerceIn(0f, overlayHeightDp)
        val maxBottom = (overlayHeightDp - edgeMarginDp).coerceIn(minTop, overlayHeightDp)
        if (maxBottom <= minTop || baseMaxWidth < minReadablePillWidthDp) {
            return 0f to emptyList()
        }

        val spaceToRing = if (ringBoundsLocal != null) {
            if (isLeft) {
                ringBoundsLocal.left - edgeMarginDp - ringClearanceDp
            } else {
                (overlayWidthDp - edgeMarginDp) - (ringBoundsLocal.right + ringClearanceDp)
            }
        } else {
            Float.POSITIVE_INFINITY
        }

        val excludeRingVertically: Boolean
        val effectiveMaxWidth: Float
        if (ringBoundsLocal != null && spaceToRing < minReadablePillWidthDp) {
            excludeRingVertically = true
            effectiveMaxWidth = baseMaxWidth
        } else {
            excludeRingVertically = false
            effectiveMaxWidth = minOf(baseMaxWidth, spaceToRing)
        }

        if (effectiveMaxWidth < minReadablePillWidthDp) {
            return 0f to emptyList()
        }

        val laneLeft = if (isLeft) {
            edgeMarginDp
        } else {
            (overlayWidthDp - edgeMarginDp - effectiveMaxWidth).coerceAtLeast(edgeMarginDp)
        }
        val laneRight = if (isLeft) {
            (edgeMarginDp + effectiveMaxWidth).coerceAtMost(overlayWidthDp - edgeMarginDp)
        } else {
            (overlayWidthDp - edgeMarginDp).coerceAtLeast(laneLeft)
        }

        val blocked = ArrayList<SoundRadarVerticalInterval>(localObstacles.size + 1)
        for (obs in localObstacles) {
            val overlapsHorizontally = obs.left < (laneRight + obstacleClearanceDp) &&
                obs.right > (laneLeft - obstacleClearanceDp)
            if (!overlapsHorizontally) continue
            val blockTop = (obs.top - obstacleClearanceDp).coerceIn(minTop, maxBottom)
            val blockBottom = (obs.bottom + obstacleClearanceDp).coerceIn(minTop, maxBottom)
            if (blockBottom > blockTop) {
                val _ = blocked.add(SoundRadarVerticalInterval(topDp = blockTop, bottomDp = blockBottom))
            }
        }
        if (excludeRingVertically && ringBoundsLocal != null) {
            val blockTop = (ringBoundsLocal.top - ringClearanceDp).coerceIn(minTop, maxBottom)
            val blockBottom = (ringBoundsLocal.bottom + ringClearanceDp).coerceIn(minTop, maxBottom)
            if (blockBottom > blockTop) {
                val _ = blocked.add(SoundRadarVerticalInterval(topDp = blockTop, bottomDp = blockBottom))
            }
        }

        if (blocked.isEmpty()) {
            return effectiveMaxWidth to listOf(SoundRadarVerticalInterval(topDp = minTop, bottomDp = maxBottom))
        }

        blocked.sortBy { it.topDp }
        val merged = ArrayList<SoundRadarVerticalInterval>(blocked.size)
        var curTop = blocked[0].topDp
        var curBottom = blocked[0].bottomDp
        for (i in 1 until blocked.size) {
            val next = blocked[i]
            if (next.topDp <= curBottom) {
                curBottom = maxOf(curBottom, next.bottomDp)
            } else {
                val _ = merged.add(SoundRadarVerticalInterval(topDp = curTop, bottomDp = curBottom))
                curTop = next.topDp
                curBottom = next.bottomDp
            }
        }
        val _ = merged.add(SoundRadarVerticalInterval(topDp = curTop, bottomDp = curBottom))

        val safe = ArrayList<SoundRadarVerticalInterval>(merged.size + 1)
        var cursor = minTop
        for (block in merged) {
            if (block.topDp > cursor) {
                val _ = safe.add(SoundRadarVerticalInterval(topDp = cursor, bottomDp = block.topDp))
            }
            cursor = maxOf(cursor, block.bottomDp)
        }
        if (cursor < maxBottom) {
            val _ = safe.add(SoundRadarVerticalInterval(topDp = cursor, bottomDp = maxBottom))
        }
        return effectiveMaxWidth to safe
    }

    val (leftMaxW, leftSafe) = solveEdge(isLeft = true)
    val (rightMaxW, rightSafe) = solveEdge(isLeft = false)
    return SoundRadarObstacleAwareLayout(
        ringTopInsetDp = ringTopInset,
        ringBottomInsetDp = ringBottomInset,
        ringStartInsetDp = 0f,
        ringEndInsetDp = 0f,
        ringDiameterDp = ringDiameter,
        ringBoundsLocal = ringBoundsLocal,
        leftEdgeMaxPillWidthDp = leftMaxW,
        rightEdgeMaxPillWidthDp = rightMaxW,
        leftEdgeSafeIntervals = leftSafe,
        rightEdgeSafeIntervals = rightSafe,
    )
}

/**
 * Places edge caption pills in priority order inside [safeIntervals] without overlapping any
 * obstacle or sibling pill. Lowest-priority overflow pills that cannot fit into any remaining
 * collision-free vertical interval are dropped gracefully.
 */
internal fun placeSoundRadarEdgePills(
    requests: List<SoundRadarPillLayoutRequest>,
    safeIntervals: List<SoundRadarVerticalInterval>,
    isLeft: Boolean,
    overlayWidthDp: Float,
    edgeMarginDp: Float = SOUND_RADAR_PILL_EDGE_MARGIN_DP,
    pillGapDp: Float = SOUND_RADAR_PILL_VERTICAL_GAP_DP,
): List<SoundRadarPlacedPill> {
    if (requests.isEmpty() || safeIntervals.isEmpty() || overlayWidthDp <= 0f) return emptyList()
    val available = ArrayList<SoundRadarVerticalInterval>(safeIntervals.size + requests.size)
    for (iv in safeIntervals) {
        if (iv.heightDp > 0f) {
            val _ = available.add(iv)
        }
    }
    if (available.isEmpty()) return emptyList()

    val placed = ArrayList<SoundRadarPlacedPill>(requests.size)
    for (req in requests) {
        if (req.widthDp <= 0f || req.heightDp <= 0f) continue
        var bestIntervalIdx = -1
        var bestTop = 0f
        var bestDistance = Float.POSITIVE_INFINITY
        for (i in available.indices) {
            val iv = available[i]
            if (iv.heightDp < req.heightDp) continue
            val maxLegalTop = (iv.bottomDp - req.heightDp).coerceAtLeast(iv.topDp)
            val candidateTop = (req.desiredCenterYDp - req.heightDp * 0.5f).coerceIn(iv.topDp, maxLegalTop)
            val dist = abs((candidateTop + req.heightDp * 0.5f) - req.desiredCenterYDp)
            if (dist < bestDistance) {
                bestDistance = dist
                bestIntervalIdx = i
                bestTop = candidateTop
            }
        }
        if (bestIntervalIdx < 0) {
            continue
        }

        val chosen = available.removeAt(bestIntervalIdx)
        val placedBottom = bestTop + req.heightDp
        val topRemainingEnd = bestTop - pillGapDp
        if (topRemainingEnd > chosen.topDp) {
            val _ = available.add(SoundRadarVerticalInterval(topDp = chosen.topDp, bottomDp = topRemainingEnd))
        }
        val bottomRemainingStart = placedBottom + pillGapDp
        if (bottomRemainingStart < chosen.bottomDp) {
            val _ = available.add(SoundRadarVerticalInterval(topDp = bottomRemainingStart, bottomDp = chosen.bottomDp))
        }

        val left = if (isLeft) {
            edgeMarginDp
        } else {
            (overlayWidthDp - edgeMarginDp - req.widthDp).coerceAtLeast(edgeMarginDp)
        }
        val _ = placed.add(
            SoundRadarPlacedPill(
                index = req.index,
                boundsLocal = HudRect(
                    left = left,
                    top = bestTop,
                    right = left + req.widthDp,
                    bottom = placedBottom,
                ),
            ),
        )
    }
    return placed
}
