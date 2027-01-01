package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.resolveHudOverlayBadgeColors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Active target slot when Tap Focus mode is intercepting viewport taps. */
enum class DofTapFocusCaptureSlot {
    ACTIVE,
    POINT_A,
    POINT_B,
}

/**
 * Computes the clamped top-left pixel offset for a horizontally centered DoF focus marker column
 * so the reticle canvas stays centered on `(normX, normY)` while the full column (reticle,
 * distance badge, and optional tracking chip) remains inside the resolved safe drawing bounds.
 */
fun computeDofMarkerOffsetPx(
    normX: Float,
    normY: Float,
    widthPx: Float,
    heightPx: Float,
    reticleSizePx: Float,
    measuredWidthPx: Int,
    measuredHeightPx: Int,
    safeInsetLeftPx: Float = 0f,
    safeInsetTopPx: Float = 0f,
    safeInsetRightPx: Float = 0f,
    safeInsetBottomPx: Float = 0f,
    topLeadingClearanceWidthPx: Float = 0f,
    topLeadingClearanceHeightPx: Float = 0f,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): IntOffset {
    val safeReticleSizePx = reticleSizePx.coerceAtLeast(0f)
    val effectiveWidthPx = maxOf(safeReticleSizePx, measuredWidthPx.coerceAtLeast(0).toFloat())
    val effectiveHeightPx = maxOf(safeReticleSizePx, measuredHeightPx.coerceAtLeast(0).toFloat())
    val minX = ceil(safeInsetLeftPx.coerceAtLeast(0f)).toInt()
    val maxX = floor(widthPx - safeInsetRightPx.coerceAtLeast(0f) - effectiveWidthPx)
        .toInt()
        .coerceAtLeast(minX)
    val rawX = normX * widthPx - effectiveWidthPx * 0.5f
    val clampedX = rawX.roundToInt().coerceIn(minX, maxX)
    val effectiveSafeTopPx = resolveRegionalTopLeadingExclusionClampPx(
        baseSafeTopPx = safeInsetTopPx,
        overlayLeftPx = clampedX.toFloat(),
        overlayRightPx = clampedX.toFloat() + effectiveWidthPx,
        containerWidthPx = widthPx,
        leadingOccupiedWidthPx = topLeadingClearanceWidthPx,
        leadingClearanceTopPx = topLeadingClearanceHeightPx,
        layoutDirection = layoutDirection,
    )
    val minY = ceil(effectiveSafeTopPx.coerceAtLeast(0f)).toInt()
    val maxY = floor(heightPx - safeInsetBottomPx.coerceAtLeast(0f) - effectiveHeightPx)
        .toInt()
        .coerceAtLeast(minY)
    val rawY = normY * heightPx - safeReticleSizePx * 0.5f
    return IntOffset(
        x = clampedX,
        y = rawY.roundToInt().coerceIn(minY, maxY),
    )
}

/**
 * Lightweight 2D viewport overlay rendering:
 * - A top frosted instruction pill ("Tap subject to focus" + "Done") while Tap Focus picking is active.
 * - Primary amber focus reticle with corner brackets, circular ring, center dot, distance badge,
 *   and optional live "Tracking" toggle chip for trackable scene entities.
 * - Secondary muted ring marker for Rack Focus Point B when configured.
 */
@Composable
fun DofTapFocusReticleOverlay(
    cinematicLook: CinematicLookSettings,
    tapFocusPickMode: Boolean,
    captureSlot: DofTapFocusCaptureSlot,
    liveFocusDistanceMeters: Float,
    onDoneTapFocus: () -> Unit,
    onToggleTrackSubject: () -> Unit,
    modifier: Modifier = Modifier,
    safeAreaInsets: WindowInsets = WindowInsets.safeDrawing,
    shellOverlayInsets: PaddingValues = LocalShellOverlayInsets.current,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
) {
    val tapTarget = cinematicLook.dofTapFocusTarget
    val rack = cinematicLook.dofRackFocus
    val hasPrimaryMarker = tapTarget?.screenNormX != null && tapTarget.screenNormY != null
    val hasPointBMarker = rack.pointBDistanceMeters != null &&
        rack.pointBScreenNormX != null &&
        rack.pointBScreenNormY != null
    if (!tapFocusPickMode && !hasPrimaryMarker && !hasPointBMarker) return

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val densityTokens = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val reticleAccent = lp.warn
    val pointBRingColors = cs.viewportDualToneStrokeColors(
        strokeColor = cs.onSurfaceVariant,
        look = look,
        extra = lp,
        preferredStrokeAlpha = 0.75f,
    )
    val primaryReticleColors = cs.viewportDualToneStrokeColors(
        strokeColor = reticleAccent,
        look = look,
        extra = lp,
    )
    val primaryReticleRingColors = cs.viewportDualToneStrokeColors(
        strokeColor = reticleAccent,
        look = look,
        extra = lp,
        preferredStrokeAlpha = 0.55f,
    )
    val reticleRingFill = cs.scrim.copy(alpha = 0.25f)
    val uncoveredSafeDrawingSides = resolveWorldHudSafeDrawingSides(
        shellOverlayInsets = shellOverlayInsets,
        layoutDirection = layoutDirection,
    )
    val filteredSafeAreaInsets = uncoveredSafeDrawingSides?.let { safeAreaInsets.only(it) }
    val safeInsetLeftPx = (
        (filteredSafeAreaInsets?.getLeft(density, layoutDirection)?.toFloat() ?: 0f) +
            with(density) { shellOverlayInsets.calculateLeftPadding(layoutDirection).toPx() }
        ).coerceAtLeast(0f)
    val safeInsetTopPx = (
        (filteredSafeAreaInsets?.getTop(density)?.toFloat() ?: 0f) +
            with(density) { shellOverlayInsets.calculateTopPadding().toPx() }
        ).coerceAtLeast(0f)
    val topLeadingClearance = LocalShellTopLeadingClearance.current
    val topCenterClearance = LocalShellTopCenterClearance.current
    val topSafeAreaPx = (filteredSafeAreaInsets?.getTop(density)?.toFloat() ?: 0f).coerceAtLeast(0f)
    val topLeadingClearanceTopPx = if (topLeadingClearance.isActive) {
        topSafeAreaPx + with(density) {
            topLeadingClearance.resolveUnconsumedTopClearanceDp(topSafeAreaPx.toDp()).toPx()
        }
    } else {
        0f
    }
    val topLeadingClearanceWidthPx = if (topLeadingClearance.isActive) {
        with(density) { topLeadingClearance.occupiedWidthDp.toPx() }.coerceAtLeast(0f)
    } else {
        0f
    }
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
            .testTag("dof_tap_focus_overlay"),
    ) {
        val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val heightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        // Secondary muted ring marker for Rack Focus Point B.
        if (hasPointBMarker) {
            val bx = rack.pointBScreenNormX!!
            val by = rack.pointBScreenNormY!!
            val bDist = rack.pointBDistanceMeters!!
            val ringSizeDp = 36.dp
            val ringSizePx = with(density) { ringSizeDp.toPx() }
            var pointBMeasuredWidthPx by remember { mutableIntStateOf(0) }
            var pointBMeasuredHeightPx by remember { mutableIntStateOf(0) }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset {
                        computeDofMarkerOffsetPx(
                            normX = bx,
                            normY = by,
                            widthPx = widthPx,
                            heightPx = heightPx,
                            reticleSizePx = ringSizePx,
                            measuredWidthPx = pointBMeasuredWidthPx,
                            measuredHeightPx = pointBMeasuredHeightPx,
                            safeInsetLeftPx = safeInsetLeftPx,
                            safeInsetTopPx = safeInsetTopPx,
                            safeInsetRightPx = safeInsetRightPx,
                            safeInsetBottomPx = safeInsetBottomPx,
                            topLeadingClearanceWidthPx = topLeadingClearanceWidthPx,
                            topLeadingClearanceHeightPx = topLeadingClearanceTopPx,
                            layoutDirection = layoutDirection,
                        )
                    }
                    .onSizeChanged { size ->
                        if (size.width != pointBMeasuredWidthPx) {
                            pointBMeasuredWidthPx = size.width
                        }
                        if (size.height != pointBMeasuredHeightPx) {
                            pointBMeasuredHeightPx = size.height
                        }
                    }
                    .testTag("dof_rack_marker_b"),
            ) {
                Canvas(modifier = Modifier.size(ringSizeDp)) {
                    val radius = size.minDimension * 0.44f
                    val ringStrokePx = 1.dp.toPx()
                    val haloPadPx = 2.dp.toPx()
                    val dotRadiusPx = 2.dp.toPx()
                    drawCircle(
                        color = reticleRingFill,
                        radius = radius,
                        center = center,
                    )
                    drawCircle(
                        color = pointBRingColors.halo,
                        radius = radius,
                        center = center,
                        style = Stroke(width = ringStrokePx + haloPadPx),
                    )
                    drawCircle(
                        color = pointBRingColors.stroke,
                        radius = radius,
                        center = center,
                        style = Stroke(width = ringStrokePx),
                    )
                    drawCircle(
                        color = pointBRingColors.halo,
                        radius = dotRadiusPx + haloPadPx * 0.5f,
                        center = center,
                    )
                    drawCircle(
                        color = pointBRingColors.stroke,
                        radius = dotRadiusPx,
                        center = center,
                    )
                }
                val pointBBadgeColors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = lp,
                    preferredContentColor = cs.onSurfaceVariant,
                    preferredBorderColor = cs.outlineVariant,
                    glassEnabled = glassEnabled,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = pointBBadgeColors.containerColor,
                    contentColor = pointBBadgeColors.contentColor,
                    borderColor = pointBBadgeColors.borderColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.padding(top = densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_point_b_badge, bDist),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = look.monoFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densityTokens.hudChipHorizontalPadding,
                            vertical = 2.dp,
                        ),
                    )
                }
            }
        }

        // Primary amber focus reticle at tapped coordinates.
        val ax = tapTarget?.screenNormX
        val ay = tapTarget?.screenNormY
        if (tapTarget != null && ax != null && ay != null) {
            val displayDist = if (cinematicLook.dofFocusMode == DofFocusMode.TRACK_SUBJECT) {
                liveFocusDistanceMeters
            } else {
                tapTarget.distanceMeters
            }
            val reticleSizeDp = 80.dp
            val reticleSizePx = with(density) { reticleSizeDp.toPx() }
            var primaryMeasuredWidthPx by remember { mutableIntStateOf(0) }
            var primaryMeasuredHeightPx by remember { mutableIntStateOf(0) }
            val isTracking = cinematicLook.dofFocusMode == DofFocusMode.TRACK_SUBJECT && tapTarget.trackSubject
            val isPointALabeled = rack.pointADistanceMeters != null
            val badgeText = if (isPointALabeled) {
                stringResource(FeatureWorldToolsR.string.world_phototools_dof_rack_point_a_badge, displayDist)
            } else {
                stringResource(ViewerResourceBridge.stringResByName("world_phototools_dof_distance_meters"), displayDist)
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset {
                        computeDofMarkerOffsetPx(
                            normX = ax,
                            normY = ay,
                            widthPx = widthPx,
                            heightPx = heightPx,
                            reticleSizePx = reticleSizePx,
                            measuredWidthPx = primaryMeasuredWidthPx,
                            measuredHeightPx = primaryMeasuredHeightPx,
                            safeInsetLeftPx = safeInsetLeftPx,
                            safeInsetTopPx = safeInsetTopPx,
                            safeInsetRightPx = safeInsetRightPx,
                            safeInsetBottomPx = safeInsetBottomPx,
                            topLeadingClearanceWidthPx = topLeadingClearanceWidthPx,
                            topLeadingClearanceHeightPx = topLeadingClearanceTopPx,
                            layoutDirection = layoutDirection,
                        )
                    }
                    .onSizeChanged { size ->
                        if (size.width != primaryMeasuredWidthPx) {
                            primaryMeasuredWidthPx = size.width
                        }
                        if (size.height != primaryMeasuredHeightPx) {
                            primaryMeasuredHeightPx = size.height
                        }
                    }
                    .testTag("dof_focus_reticle"),
            ) {
                Canvas(modifier = Modifier.size(reticleSizeDp)) {
                    val strokePx = 2.dp.toPx()
                    val haloPadPx = 2.dp.toPx()
                    val haloStrokePx = strokePx + haloPadPx
                    val bracketLen = 13.dp.toPx()
                    val inset = haloStrokePx * 0.5f
                    val w = size.width
                    val h = size.height

                    fun drawDualBracketLine(start: Offset, end: Offset) {
                        drawLine(primaryReticleColors.halo, start, end, haloStrokePx, StrokeCap.Round)
                        drawLine(primaryReticleColors.stroke, start, end, strokePx, StrokeCap.Round)
                    }

                    // Corner brackets (4 corners) with luminance-opposing halo.
                    drawDualBracketLine(Offset(inset, inset + bracketLen), Offset(inset, inset))
                    drawDualBracketLine(Offset(inset, inset), Offset(inset + bracketLen, inset))

                    drawDualBracketLine(Offset(w - inset - bracketLen, inset), Offset(w - inset, inset))
                    drawDualBracketLine(Offset(w - inset, inset), Offset(w - inset, inset + bracketLen))

                    drawDualBracketLine(Offset(inset, h - inset - bracketLen), Offset(inset, h - inset))
                    drawDualBracketLine(Offset(inset, h - inset), Offset(inset + bracketLen, h - inset))

                    drawDualBracketLine(Offset(w - inset - bracketLen, h - inset), Offset(w - inset, h - inset))
                    drawDualBracketLine(Offset(w - inset, h - inset), Offset(w - inset, h - inset - bracketLen))

                    // Center ring + amber center dot with contrasting halo.
                    val centerRingRadius = size.minDimension * 0.30f
                    val centerRingStrokePx = 1.dp.toPx()
                    drawCircle(
                        color = primaryReticleRingColors.halo,
                        radius = centerRingRadius,
                        center = center,
                        style = Stroke(width = centerRingStrokePx + haloPadPx),
                    )
                    drawCircle(
                        color = primaryReticleRingColors.stroke,
                        radius = centerRingRadius,
                        center = center,
                        style = Stroke(width = centerRingStrokePx),
                    )
                    val dotRadiusPx = 2.5.dp.toPx()
                    drawCircle(
                        color = primaryReticleColors.halo,
                        radius = dotRadiusPx + haloPadPx * 0.5f,
                        center = center,
                    )
                    drawCircle(
                        color = primaryReticleColors.stroke,
                        radius = dotRadiusPx,
                        center = center,
                    )
                }

                val distanceBadgeColors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = lp,
                    preferredContentColor = reticleAccent,
                    preferredBorderColor = reticleAccent,
                    glassEnabled = glassEnabled,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = distanceBadgeColors.containerColor,
                    contentColor = distanceBadgeColors.contentColor,
                    borderColor = distanceBadgeColors.borderColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .padding(top = densityTokens.microSpacing)
                        .testTag("dof_focus_reticle_badge"),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = look.monoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densityTokens.compactSpacing,
                            vertical = 3.dp,
                        ),
                    )
                }

                if (tapTarget.isTrackableEntity) {
                    val trackChipColors = if (isTracking) {
                        resolveHudOverlayBadgeColors(
                            look = look,
                            colorScheme = cs,
                            extra = lp,
                            preferredContentColor = reticleAccent,
                            preferredBorderColor = reticleAccent,
                            containerTint = reticleAccent,
                            containerTintAlpha = 0.22f,
                            glassEnabled = glassEnabled,
                        )
                    } else {
                        resolveHudOverlayBadgeColors(
                            look = look,
                            colorScheme = cs,
                            extra = lp,
                            preferredContentColor = cs.onSurfaceVariant,
                            preferredBorderColor = cs.outlineVariant,
                            glassEnabled = glassEnabled,
                        )
                    }
                    ThemedSurface(
                        onClick = onToggleTrackSubject,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = trackChipColors.containerColor,
                        contentColor = trackChipColors.contentColor,
                        borderColor = trackChipColors.borderColor,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .padding(top = densityTokens.microSpacing)
                            .defaultMinSize(minHeight = densityTokens.minTouchTarget)
                            .semantics { selected = isTracking }
                            .testTag("dof_focus_reticle_track_chip"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = densityTokens.compactSpacing,
                                vertical = densityTokens.microSpacing,
                            ),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.World.FocusCamera,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(densityTokens.hudChipIconGap))
                            Text(
                                text = stringResource(
                                    if (isTracking) {
                                        ViewerResourceBridge.stringResByName("world_phototools_dof_track_subject")
                                    } else {
                                        ViewerResourceBridge.stringResByName("world_phototools_dof_track_subject_cd")
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Top frosted instruction pill while Tap Focus picking mode is active.
        val motion = rememberEffectiveLinkpointMotion()
        HingeSafeOverlayFrame(
            verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
            horizontalAnchor = horizontalAnchor,
            paneContentAlignment = Alignment.TopCenter,
            paneTestTag = "dof_tap_focus_prompt_hinge_pane",
            modifier = Modifier.fillMaxSize(),
        ) { overlayMetrics ->
            val constrainedWidthModifier = if (overlayMetrics.isConstrained) {
                Modifier.widthIn(
                    max = (overlayMetrics.paneWidthDp - densityTokens.screenPadding * 2).coerceAtLeast(0.dp),
                )
            } else {
                Modifier
            }
            var promptPillWidthPx by remember { mutableIntStateOf(0) }
            val promptTopSafeAreaDp = with(density) { safeAreaInsets.getTop(this).toDp() }
            val promptSafeStartDp = with(density) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        safeAreaInsets.getRight(this, layoutDirection)
                    } else {
                        safeAreaInsets.getLeft(this, layoutDirection)
                    }
                    ).toDp()
            }
            val promptSafeEndDp = with(density) {
                (
                    if (layoutDirection == LayoutDirection.Rtl) {
                        safeAreaInsets.getLeft(this, layoutDirection)
                    } else {
                        safeAreaInsets.getRight(this, layoutDirection)
                    }
                    ).toDp()
            }
            val effectivePromptWidthDp = if (promptPillWidthPx > 0) {
                with(density) { promptPillWidthPx.toDp() }
            } else {
                320.dp
            }
            val promptTopPadding = maxOf(
                topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                    baseTopClearanceDp = densityTokens.listSpacing,
                    topSafeAreaInsetDp = promptTopSafeAreaDp,
                    containerWidthDp = overlayMetrics.paneWidthDp,
                    centeredWidthDp = effectivePromptWidthDp,
                    startPaddingDp = promptSafeStartDp + densityTokens.screenPadding,
                    endPaddingDp = promptSafeEndDp + densityTokens.screenPadding,
                    clearanceGapDp = densityTokens.listSpacing,
                ),
                topCenterClearance.resolveCenteredOverlayTopClearanceDp(
                    baseTopClearanceDp = densityTokens.listSpacing,
                    topSafeAreaInsetDp = promptTopSafeAreaDp,
                    containerWidthDp = overlayMetrics.paneWidthDp,
                    centeredWidthDp = effectivePromptWidthDp,
                    startPaddingDp = promptSafeStartDp + densityTokens.screenPadding,
                    endPaddingDp = promptSafeEndDp + densityTokens.screenPadding,
                    clearanceGapDp = densityTokens.listSpacing,
                ),
            )
            AnimatedVisibility(
                visible = tapFocusPickMode,
                enter = motion.bannerEnterTransition(),
                exit = motion.bannerExitTransition(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                val promptPillColors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = lp,
                    preferredContentColor = cs.onSurface,
                    preferredBorderColor = cs.outlineVariant,
                    glassEnabled = glassEnabled,
                )
                val doneButtonColors = resolveHudOverlayBadgeColors(
                    look = look,
                    colorScheme = cs,
                    extra = lp,
                    preferredContentColor = cs.onSurface,
                    preferredBorderColor = cs.outlineVariant,
                    containerTint = cs.onSurface,
                    containerTintAlpha = 0.14f,
                    parentContainerColor = promptPillColors.containerColor,
                    glassEnabled = glassEnabled,
                )
                val promptPillShape = if (currentEffectiveFontScale() >= 1.5f) {
                    look.cardShape
                } else {
                    look.badgeShape
                }
                val promptPillShadowElevation = resolveShellChromeElevation(
                    shadowPolicy = look.overlayShadowPolicy,
                    cardElevation = look.overlayShadowElevation,
                    surfaceTreatment = look.surfaceTreatment,
                    glassEnabled = glassEnabled,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = promptPillShape,
                    containerColor = promptPillColors.containerColor,
                    contentColor = promptPillColors.contentColor,
                    borderColor = promptPillColors.borderColor,
                    shadowElevation = promptPillShadowElevation,
                    modifier = Modifier
                        .safeTopBarPadding()
                        .padding(top = promptTopPadding, start = densityTokens.screenPadding, end = densityTokens.screenPadding)
                        .then(constrainedWidthModifier)
                        .onSizeChanged { size ->
                            if (size.width != promptPillWidthPx) {
                                promptPillWidthPx = size.width
                            }
                        }
                        .testTag("dof_tap_focus_prompt_pill"),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            start = densityTokens.screenPadding,
                            end = densityTokens.microSpacing,
                            top = densityTokens.microSpacing,
                            bottom = densityTokens.microSpacing,
                        ),
                    ) {
                        val promptRes = when (captureSlot) {
                            DofTapFocusCaptureSlot.ACTIVE -> FeatureWorldToolsR.string.world_phototools_dof_tap_focus_prompt
                            DofTapFocusCaptureSlot.POINT_A -> FeatureWorldToolsR.string.world_phototools_dof_tap_focus_prompt_a
                            DofTapFocusCaptureSlot.POINT_B -> FeatureWorldToolsR.string.world_phototools_dof_tap_focus_prompt_b
                        }
                        Text(
                            text = stringResource(promptRes),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ThemedSurface(
                            onClick = onDoneTapFocus,
                            role = ThemedSurfaceRole.BADGE,
                            shape = look.buttonShape,
                            containerColor = doneButtonColors.containerColor,
                            contentColor = doneButtonColors.contentColor,
                            borderColor = doneButtonColors.borderColor,
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .defaultMinSize(
                                    minWidth = densityTokens.minTouchTarget,
                                    minHeight = densityTokens.minTouchTarget,
                                )
                                .testTag("dof_tap_focus_done_button"),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(
                                    horizontal = densityTokens.controlHorizontalPadding,
                                    vertical = densityTokens.microSpacing,
                                ),
                            ) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_phototools_dof_done),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
