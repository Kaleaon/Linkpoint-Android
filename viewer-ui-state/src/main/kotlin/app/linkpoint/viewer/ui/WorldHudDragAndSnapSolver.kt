package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver

/**
 * Computes the exact live default-mode viewport bounds for an uncustomized 2D HUD cluster,
 * matching the Compose alignments and clearance padding applied in `WorldHudTopOverlay` and
 * `WorldOverlaySheetHost`.
 */
internal fun computeHud2dDefaultClusterBounds(
    clusterId: Hud2dClusterId,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    topStartEndPaddingDp: Float = 0f,
    perfLagTopOffsetDp: Float = 8f,
    perfLagEndPaddingDp: Float = topStartEndPaddingDp,
    minimapTopClearanceDp: Float = HUD_MIN_TOP_BAR_HEIGHT.value,
    hudBottomClearanceDp: Float = HUD_MIN_BOTTOM_BAR_HEIGHT.value,
    extraHudPadHDp: Float = 0f,
    extraHudPadTopDp: Float = 0f,
    extraHudPadBottomDp: Float = 0f,
    trailingDrawerClearanceDp: Float = 0f,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    hudTopClearanceDp: Float = minimapTopClearanceDp,
    activeTopBanner: Boolean = false,
    measuredBannerHeightDp: Float = 0f,
    topBannerLayout: TopBannerSlotLayout? = null,
    voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout? = null,
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
    isRtl: Boolean = false,
    vehicleCockpitActive: Boolean = false,
): HudRect {
    val safeW = viewportWidthDp.coerceAtLeast(1f)
    val safeH = viewportHeightDp.coerceAtLeast(1f)
    val padH = extraHudPadHDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val padTop = extraHudPadTopDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val densityTokens = LookResolver.densityTokensFor(densityProfile)
    val topEssentialsInsets = resolveTopEssentialsContainerInsets(
        densityTokens = densityTokens,
        extraHudPadH = padH.dp,
        extraHudPadTop = padTop.dp,
    )
    val bottomClusterHorizontalPad = densityTokens.screenPadding.value + padH
    val bottomClusterTopPad = densityTokens.cardPadding.value
    val padBottom = extraHudPadBottomDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val trailingClearance = trailingDrawerClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safeStartRail = sideToolbarStartClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safeEndRail = sideToolbarEndClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safeTopStartEndPad = topStartEndPaddingDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safePerfLagTop = perfLagTopOffsetDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safePerfLagEnd = perfLagEndPaddingDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safeMinimapTop = minimapTopClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val safeBottomClearance = hudBottomClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val slots = WorldHudSlotLayout.resolve(thumbstickPlacement)

    fun alignedRect(
        startPad: Float,
        topPad: Float,
        endPad: Float,
        bottomPad: Float,
        horizontalMode: Int, // 0 = Start, 1 = Center, 2 = End
        alignBottom: Boolean,
    ): HudRect {
        val leftPad = if (isRtl) endPad else startPad
        val rightPad = if (isRtl) startPad else endPad
        val physicalMode = if (isRtl) {
            when (horizontalMode) {
                0 -> 2
                2 -> 0
                else -> 1
            }
        } else {
            horizontalMode
        }
        val availW = (safeW - leftPad - rightPad).coerceAtLeast(0f)
        val availH = (safeH - topPad - bottomPad).coerceAtLeast(0f)
        val effectiveW = clusterWidthDp.takeIf { it.isFinite() }?.coerceIn(0f, availW) ?: 0f
        val effectiveH = clusterHeightDp.takeIf { it.isFinite() }?.coerceIn(0f, availH) ?: 0f
        val left = when (physicalMode) {
            2 -> ((safeW - rightPad).coerceAtLeast(leftPad) - effectiveW).coerceAtLeast(leftPad)
            1 -> leftPad + ((availW - effectiveW) * 0.5f)
            else -> leftPad.coerceAtMost(safeW)
        }
        val top = if (alignBottom) {
            ((safeH - bottomPad).coerceAtLeast(topPad) - effectiveH).coerceAtLeast(topPad)
        } else {
            topPad.coerceAtMost(safeH)
        }
        return HudRect(
            left = left,
            top = top,
            right = (left + effectiveW).coerceAtMost(safeW),
            bottom = (top + effectiveH).coerceAtMost(safeH),
        )
    }

    return when (clusterId) {
        Hud2dClusterId.TOP_ESSENTIALS -> alignedRect(
            startPad = topEssentialsInsets.startPadding.value,
            topPad = topEssentialsInsets.topPadding.value,
            endPad = safeTopStartEndPad,
            bottomPad = 0f,
            horizontalMode = 0,
            alignBottom = false,
        )

        Hud2dClusterId.PERF_LAG -> alignedRect(
            startPad = maxOf(8f + padH, safeStartRail),
            topPad = safePerfLagTop,
            endPad = maxOf(safePerfLagEnd, safeEndRail),
            bottomPad = 0f,
            horizontalMode = 0,
            alignBottom = false,
        )

        Hud2dClusterId.MINIMAP -> alignedRect(
            startPad = safeStartRail,
            topPad = safeMinimapTop,
            endPad = maxOf(10f + padH, safeEndRail),
            bottomPad = 0f,
            horizontalMode = 2,
            alignBottom = false,
        )

        Hud2dClusterId.MOVEMENT_PAD -> {
            val isEnd = slots.movementPadHorizontalAlignment == Alignment.End
            val topPad = if (vehicleCockpitActive) {
                val safeHudTop = hudTopClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: safeMinimapTop
                val safeBannerHeight = if (activeTopBanner) {
                    measuredBannerHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
                        ?: HUD_MIN_TOP_BANNER_HEIGHT.value
                } else {
                    0f
                }
                maxOf(bottomClusterTopPad, safeHudTop + safeBannerHeight + HUD_SLOT_VERTICAL_GUTTER.value)
            } else {
                bottomClusterTopPad
            }
            alignedRect(
                startPad = maxOf(bottomClusterHorizontalPad, safeStartRail),
                topPad = topPad,
                endPad = if (isEnd) {
                    maxOf(bottomClusterHorizontalPad, trailingClearance, safeEndRail)
                } else {
                    maxOf(bottomClusterHorizontalPad, safeEndRail)
                },
                bottomPad = safeBottomClearance,
                horizontalMode = if (isEnd) 2 else 0,
                alignBottom = true,
            )
        }

        Hud2dClusterId.ACTION_CLUSTER -> {
            val isEnd = slots.camFlyHorizontalAlignment == Alignment.End
            alignedRect(
                startPad = maxOf(bottomClusterHorizontalPad, safeStartRail),
                topPad = bottomClusterTopPad,
                endPad = if (isEnd) {
                    maxOf(bottomClusterHorizontalPad, trailingClearance, safeEndRail)
                } else {
                    maxOf(bottomClusterHorizontalPad, safeEndRail)
                },
                bottomPad = safeBottomClearance,
                horizontalMode = if (isEnd) 2 else 0,
                alignBottom = true,
            )
        }

        Hud2dClusterId.CHAT_BAR -> alignedRect(
            startPad = maxOf(8f + padH, safeStartRail),
            topPad = 6f,
            endPad = maxOf(8f + padH, safeEndRail),
            bottomPad = 6f + padBottom,
            horizontalMode = 1,
            alignBottom = true,
        )

        Hud2dClusterId.DESKTOP_CAMERA_HUD -> alignedRect(
            startPad = maxOf(12f + padH, safeStartRail),
            topPad = safeMinimapTop,
            endPad = maxOf(12f + padH, trailingClearance, safeEndRail),
            bottomPad = safeBottomClearance + HUD_SLOT_VERTICAL_GUTTER.value,
            horizontalMode = 2,
            alignBottom = true,
        )

        Hud2dClusterId.MACRO_STRIP -> alignedRect(
            startPad = 12f + padH,
            topPad = safeMinimapTop,
            endPad = maxOf(12f + padH, trailingClearance),
            bottomPad = safeBottomClearance + HUD_SLOT_VERTICAL_GUTTER.value,
            horizontalMode = 1,
            alignBottom = true,
        )

        Hud2dClusterId.VOICE_CAPTIONS -> computeDefaultVoiceCaptionsClusterBounds(
            safeW,
            safeH,
            safeMinimapTop,
            padH,
            padBottom,
            clusterWidthDp,
            clusterHeightDp,
            voiceCaptionsBottomLayout,
            isRtl = isRtl,
        )

        Hud2dClusterId.HOP_ITINERARY -> {
            val safeHudTop = hudTopClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: safeMinimapTop
            val safeBannerHeight = measuredBannerHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
            val hopTopPad = computeHopItineraryTopClearance(
                hudTopClearance = safeHudTop.dp,
                bannerActive = activeTopBanner,
                measuredBannerHeight = safeBannerHeight.dp,
            ).value
            val baseStartPad = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + padH
            val bannerStartPad = topBannerLayout?.startPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
            val startPad = maxOf(baseStartPad, bannerStartPad)
            val bannerEndPad = topBannerLayout?.endPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
            val endPad = maxOf(baseStartPad, bannerEndPad, trailingClearance)
            val leftPad = if (isRtl) endPad else startPad
            val availW = (safeW - startPad - endPad).coerceAtLeast(0f)
            val availH = (safeH - hopTopPad - safeBottomClearance).coerceAtLeast(0f)
            val maxBannerW = topBannerLayout?.maxWidthDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: availW
            val effectiveW = clusterWidthDp.takeIf { it.isFinite() }?.coerceIn(0f, minOf(availW, maxBannerW)) ?: 0f
            val effectiveH = clusterHeightDp.takeIf { it.isFinite() }?.coerceIn(0f, availH) ?: 0f
            val left = leftPad + ((availW - effectiveW) * 0.5f)
            val top = hopTopPad.coerceAtMost(safeH)
            HudRect(
                left = left,
                top = top,
                right = (left + effectiveW).coerceAtMost(safeW),
                bottom = (top + effectiveH).coerceAtMost(safeH),
            )
        }
    }
}

private inline fun findNearestOpenGridRect(
    targetLeft: Float,
    targetTop: Float,
    effectiveW: Float,
    effectiveH: Float,
    safeArea: HudRect,
    maxLeft: Float,
    maxTop: Float,
    protectedTopEndBounds: HudRect?,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    isBlocked: (HudRect) -> Boolean,
): HudRect? {
    val cols = gridColumns.coerceAtLeast(1)
    val rows = gridRows.coerceAtLeast(1)
    val travelX = (maxLeft - safeArea.left).coerceAtLeast(0f)
    val travelY = (maxTop - safeArea.top).coerceAtLeast(0f)
    var bestFallback: HudRect? = null
    var bestDistanceSq = Float.POSITIVE_INFINITY
    for (row in 0..rows) {
        val candidateTop = (safeArea.top + (row.toFloat() / rows.toFloat()) * travelY)
            .coerceIn(safeArea.top, maxTop)
        for (col in 0..cols) {
            val candidateLeft = (safeArea.left + (col.toFloat() / cols.toFloat()) * travelX)
                .coerceIn(safeArea.left, maxLeft)
            val candidate = HudRect(
                left = candidateLeft,
                top = candidateTop,
                right = candidateLeft + effectiveW,
                bottom = candidateTop + effectiveH,
            )
            if (
                (protectedTopEndBounds == null || !candidate.overlaps(protectedTopEndBounds)) &&
                !isBlocked(candidate)
            ) {
                val dx = candidateLeft - targetLeft
                val dy = candidateTop - targetTop
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistanceSq) {
                    bestDistanceSq = distSq
                    bestFallback = candidate
                }
            }
        }
    }
    return bestFallback
}

private inline fun trySingleAxisShift(
    rect: HudRect,
    existing: HudRect,
    effectiveW: Float,
    effectiveH: Float,
    safeArea: HudRect,
    maxLeft: Float,
    maxTop: Float,
    protectedTopEndBounds: HudRect?,
    gutterDp: Float,
    isBlocked: (HudRect) -> Boolean,
): HudRect? {
    for (index in 0..3) {
        val candidate = when (index) {
            0 -> HudRect(rect.left, existing.bottom + gutterDp, rect.left + effectiveW, existing.bottom + gutterDp + effectiveH)
            1 -> HudRect(rect.left, existing.top - gutterDp - effectiveH, rect.left + effectiveW, existing.top - gutterDp)
            2 -> HudRect(existing.right + gutterDp, rect.top, existing.right + gutterDp + effectiveW, rect.top + effectiveH)
            else -> HudRect(existing.left - gutterDp - effectiveW, rect.top, existing.left - gutterDp, rect.top + effectiveH)
        }
        if (
            candidate.left >= safeArea.left - 0.5f &&
            candidate.right <= safeArea.right + 0.5f &&
            candidate.top >= safeArea.top - 0.5f &&
            candidate.bottom <= safeArea.bottom + 0.5f &&
            (protectedTopEndBounds == null || !candidate.overlaps(protectedTopEndBounds)) &&
            !isBlocked(candidate)
        ) {
            val clampedLeft = candidate.left.coerceIn(safeArea.left, maxLeft)
            val clampedTop = candidate.top.coerceIn(safeArea.top, maxTop)
            return HudRect(clampedLeft, clampedTop, clampedLeft + effectiveW, clampedTop + effectiveH)
        }
    }
    return null
}

/**
 * Pure JVM geometry solver for all 2D HUD clusters with custom or default normalized grid
 * coordinates. Guarantees zero off-screen clipping across portrait phone, landscape phone,
 * and tablet viewports, protects Top-End controls, and resolves pairwise overlaps cleanly.
 */
internal fun solveHud2dClusterLayout(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    clusters: List<WorldHudSlotLayout.Hud2dClusterLayoutSpec>,
    layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    protectedTopEndBounds: HudRect? = null,
    gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
    trailingDrawerClearanceDp: Float = 0f,
    imeBottomInsetDp: Float = 0f,
    fixedObstacles: List<HudRect> = emptyList(),
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
    isRtl: Boolean = false,
): Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> {
    val safeArea = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        layoutSettings = layoutSettings,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
    )
    val resolved = LinkedHashMap<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement>(clusters.size)
    val placedRects = ArrayList<HudRect>(clusters.size + fixedObstacles.size)
    placedRects.addAll(fixedObstacles)

    for (spec in clusters) {
        val isCustom = spec.customPosition != null
        val pos = (spec.customPosition ?: WorldHudSlotLayout.defaultClusterPosition(spec.clusterId, thumbstickPlacement)).clamped()
        var rect = WorldHudSlotLayout.resolveClusterBounds(
            position = pos,
            clusterWidthDp = spec.widthDp,
            clusterHeightDp = spec.heightDp,
            safeArea = safeArea,
            protectedTopEndBounds = protectedTopEndBounds,
            gutterDp = gutterDp,
        )

        // Deterministically resolve overlaps against fixed obstacles and already-placed clusters while staying inside safeArea.
        val effectiveW = rect.width
        val effectiveH = rect.height
        val maxLeft = (safeArea.right - effectiveW).coerceAtLeast(safeArea.left)
        val maxTop = (safeArea.bottom - effectiveH).coerceAtLeast(safeArea.top)
        for (existing in placedRects) {
            if (!rect.overlaps(existing)) continue
            val shifted = trySingleAxisShift(
                rect = rect,
                existing = existing,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = protectedTopEndBounds,
                gutterDp = gutterDp,
                isBlocked = { candidate -> placedRects.any { it.overlaps(candidate) } },
            )
            if (shifted != null) {
                rect = shifted
            }
        }

        // If all single-axis shifts around blocking rects were obstructed (e.g. shorter landscape viewports),
        // deterministically select the nearest open safe-area grid slot clearing protectedTopEndBounds and placedRects.
        val gridColumns = layoutSettings.gridColumns
        val gridRows = layoutSettings.gridRows
        val snapToGrid = layoutSettings.snapToGrid
        if ((protectedTopEndBounds != null && rect.overlaps(protectedTopEndBounds)) || placedRects.any { rect.overlaps(it) }) {
            val bestFallback = findNearestOpenGridRect(
                targetLeft = rect.left,
                targetTop = rect.top,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = protectedTopEndBounds,
                gridColumns = gridColumns,
                gridRows = gridRows,
                isBlocked = { candidate -> placedRects.any { it.overlaps(candidate) } },
            )
            if (bestFallback != null) {
                rect = bestFallback
            }
        }

        placedRects.add(rect)
        val resolvedSnappedPosition = WorldHudSlotLayout.normalizedPositionFromOffset(
            topLeftXDp = rect.left,
            topLeftYDp = rect.top,
            clusterWidthDp = effectiveW,
            clusterHeightDp = effectiveH,
            safeArea = safeArea,
            snapToGrid = snapToGrid,
            gridColumns = gridColumns,
            gridRows = gridRows,
        )
        resolved[spec.clusterId] = WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
            clusterId = spec.clusterId,
            bounds = rect,
            snappedPosition = resolvedSnappedPosition,
            isCustom = isCustom,
        )
    }
    return resolved
}

/**
 * Evaluates a dragged cluster's [candidatePosition] against active sibling clusters,
 * [WorldHudSlotLayout.Hud2dDragPreviewContext.protectedTopEndBounds], and [WorldHudSlotLayout.Hud2dDragPreviewContext.fixedObstacles]
 * using the same collision rules as [solve2dClusterLayout], ensuring that committing
 * [WorldHudSlotLayout.Hud2dDragPreviewResult.placement]`.snappedPosition` settles at the exact previewed bounds.
 */
internal fun resolveHud2dDragPreview(
    clusterId: Hud2dClusterId,
    candidatePosition: Hud2dClusterPosition,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    context: WorldHudSlotLayout.Hud2dDragPreviewContext,
): WorldHudSlotLayout.Hud2dDragPreviewResult {
    val safeArea = context.safeArea
    val clampedCandidate = candidatePosition.clamped()
    val unprotectedRawBounds = WorldHudSlotLayout.resolveClusterBounds(
        position = clampedCandidate,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        safeArea = safeArea,
        protectedTopEndBounds = null,
        gutterDp = context.gutterDp,
    )
    var rect = WorldHudSlotLayout.resolveClusterBounds(
        position = clampedCandidate,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        safeArea = safeArea,
        protectedTopEndBounds = context.protectedTopEndBounds,
        gutterDp = context.gutterDp,
    )

    fun isBlocked(candidate: HudRect): Boolean = isHud2dRectBlocked(
        clusterId = clusterId,
        candidate = candidate,
        context = context,
    )

    val effectiveW = rect.width
    val effectiveH = rect.height
    val maxLeft = (safeArea.right - effectiveW).coerceAtLeast(safeArea.left)
    val maxTop = (safeArea.bottom - effectiveH).coerceAtLeast(safeArea.top)

    for (i in context.fixedObstacles.indices) {
        val existing = context.fixedObstacles[i]
        if (!rect.overlaps(existing)) continue
        val shifted = trySingleAxisShift(
            rect = rect,
            existing = existing,
            effectiveW = effectiveW,
            effectiveH = effectiveH,
            safeArea = safeArea,
            maxLeft = maxLeft,
            maxTop = maxTop,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gutterDp = context.gutterDp,
            isBlocked = ::isBlocked,
        )
        if (shifted != null) {
            rect = shifted
        }
    }
    for ((siblingId, existing) in context.resolvedSiblingBounds) {
        if (siblingId == clusterId || !rect.overlaps(existing)) continue
        val shifted = trySingleAxisShift(
            rect = rect,
            existing = existing,
            effectiveW = effectiveW,
            effectiveH = effectiveH,
            safeArea = safeArea,
            maxLeft = maxLeft,
            maxTop = maxTop,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gutterDp = context.gutterDp,
            isBlocked = ::isBlocked,
        )
        if (shifted != null) {
            rect = shifted
        }
    }

    val gridColumns = context.layoutSettings.gridColumns
    val gridRows = context.layoutSettings.gridRows
    val snapToGrid = context.layoutSettings.snapToGrid

    if (isBlocked(rect)) {
        val bestFallback = findNearestOpenGridRect(
            targetLeft = rect.left,
            targetTop = rect.top,
            effectiveW = effectiveW,
            effectiveH = effectiveH,
            safeArea = safeArea,
            maxLeft = maxLeft,
            maxTop = maxTop,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gridColumns = gridColumns,
            gridRows = gridRows,
            isBlocked = ::isBlocked,
        )
        if (bestFallback != null) {
            rect = bestFallback
        }
    }

    var resolvedSnappedPosition = WorldHudSlotLayout.normalizedPositionFromOffset(
        topLeftXDp = rect.left,
        topLeftYDp = rect.top,
        clusterWidthDp = effectiveW,
        clusterHeightDp = effectiveH,
        safeArea = safeArea,
        snapToGrid = snapToGrid,
        gridColumns = gridColumns,
        gridRows = gridRows,
    )

    // Ensure commit-to-recomposition parity: committing resolvedSnappedPosition must resolve
    // to the exact previewed bounds without shifting on recomposition.
    val committedRawRect = WorldHudSlotLayout.resolveClusterBounds(
        position = resolvedSnappedPosition,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        safeArea = safeArea,
        protectedTopEndBounds = context.protectedTopEndBounds,
        gutterDp = context.gutterDp,
    )
    if (!isBlocked(committedRawRect)) {
        rect = committedRawRect
    } else {
        val openGridRect = findNearestOpenGridRect(
            targetLeft = rect.left,
            targetTop = rect.top,
            effectiveW = effectiveW,
            effectiveH = effectiveH,
            safeArea = safeArea,
            maxLeft = maxLeft,
            maxTop = maxTop,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gridColumns = gridColumns,
            gridRows = gridRows,
            isBlocked = ::isBlocked,
        )
        if (openGridRect != null) {
            rect = openGridRect
            resolvedSnappedPosition = WorldHudSlotLayout.normalizedPositionFromOffset(
                topLeftXDp = rect.left,
                topLeftYDp = rect.top,
                clusterWidthDp = effectiveW,
                clusterHeightDp = effectiveH,
                safeArea = safeArea,
                snapToGrid = snapToGrid,
                gridColumns = gridColumns,
                gridRows = gridRows,
            )
        } else if (context.clusters.isNotEmpty()) {
            val updatedSpecs = context.clusters.map { spec ->
                if (spec.clusterId == clusterId) {
                    spec.copy(
                        widthDp = clusterWidthDp,
                        heightDp = clusterHeightDp,
                        customPosition = resolvedSnappedPosition,
                    )
                } else {
                    spec
                }
            }
            val solved = solveHud2dClusterLayout(
                viewportWidthDp = context.viewportWidthDp,
                viewportHeightDp = context.viewportHeightDp,
                clusters = updatedSpecs,
                layoutSettings = context.layoutSettings,
                thumbstickPlacement = context.thumbstickPlacement,
                protectedTopEndBounds = context.protectedTopEndBounds,
                gutterDp = context.gutterDp,
                trailingDrawerClearanceDp = context.trailingDrawerClearanceDp,
                imeBottomInsetDp = context.imeBottomInsetDp,
                fixedObstacles = context.fixedObstacles,
                sideToolbarStartClearanceDp = context.sideToolbarStartClearanceDp,
                sideToolbarEndClearanceDp = context.sideToolbarEndClearanceDp,
                isRtl = context.isRtl,
            )
            solved[clusterId]?.let { fallbackPlacement ->
                rect = fallbackPlacement.bounds
                resolvedSnappedPosition = fallbackPlacement.snappedPosition
            }
        }
    }

    val wasDeflected =
        kotlin.math.abs(rect.left - unprotectedRawBounds.left) > 0.5f ||
            kotlin.math.abs(rect.top - unprotectedRawBounds.top) > 0.5f
    return WorldHudSlotLayout.Hud2dDragPreviewResult(
        placement = WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
            clusterId = clusterId,
            bounds = rect,
            snappedPosition = resolvedSnappedPosition,
            isCustom = true,
        ),
        wasDeflected = wasDeflected,
        rawBounds = unprotectedRawBounds,
    )
}

/**
 * Convenience pure-JVM overload that builds a [WorldHudSlotLayout.Hud2dDragPreviewContext] from [clusters] and
 * [fixedObstacles] and resolves the dragged cluster's preview placement.
 */
internal fun resolveHud2dDragPreview(
    clusterId: Hud2dClusterId,
    candidatePosition: Hud2dClusterPosition,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    clusters: List<WorldHudSlotLayout.Hud2dClusterLayoutSpec>,
    layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    protectedTopEndBounds: HudRect? = null,
    gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
    trailingDrawerClearanceDp: Float = 0f,
    imeBottomInsetDp: Float = 0f,
    fixedObstacles: List<HudRect> = emptyList(),
    sideToolbarStartClearanceDp: Float = 0f,
    sideToolbarEndClearanceDp: Float = 0f,
    isRtl: Boolean = false,
): WorldHudSlotLayout.Hud2dDragPreviewResult {
    val safeArea = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        layoutSettings = layoutSettings,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
    )
    val currentPlacements = solveHud2dClusterLayout(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        clusters = clusters,
        layoutSettings = layoutSettings,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        gutterDp = gutterDp,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        fixedObstacles = fixedObstacles,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
    )
    val context = WorldHudSlotLayout.Hud2dDragPreviewContext(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        safeArea = safeArea,
        clusters = clusters,
        resolvedSiblingBounds = currentPlacements.mapValues { (_, value) -> value.bounds },
        layoutSettings = layoutSettings,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        gutterDp = gutterDp,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        fixedObstacles = fixedObstacles,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
    )
    return resolveHud2dDragPreview(
        clusterId = clusterId,
        candidatePosition = candidatePosition,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        context = context,
    )
}
