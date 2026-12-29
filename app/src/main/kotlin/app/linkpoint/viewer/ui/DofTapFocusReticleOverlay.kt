package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlayContentColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlin.math.roundToInt

/** Active target slot when Tap Focus mode is intercepting viewport taps. */
enum class DofTapFocusCaptureSlot {
    ACTIVE,
    POINT_A,
    POINT_B,
}

/**
 * Lightweight 2D viewport overlay rendering:
 * - A top frosted instruction pill ("Tap subject to focus" + "Done") while Tap Focus picking is active.
 * - Primary amber focus reticle with corner brackets, circular ring, center dot, distance badge,
 *   and optional live "Tracking" toggle chip for trackable scene entities.
 * - Secondary muted ring marker for Rack Focus Point B when configured.
 */
@Composable
internal fun DofTapFocusReticleOverlay(
    cinematicLook: CinematicLookSettings,
    tapFocusPickMode: Boolean,
    captureSlot: DofTapFocusCaptureSlot,
    liveFocusDistanceMeters: Float,
    onDoneTapFocus: () -> Unit,
    onToggleTrackSubject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tapTarget = cinematicLook.dofTapFocusTarget
    val rack = cinematicLook.dofRackFocus
    val hasPrimaryMarker = tapTarget?.screenNormX != null && tapTarget.screenNormY != null
    val hasPointBMarker = rack.pointBDistanceMeters != null &&
        rack.pointBScreenNormX != null &&
        rack.pointBScreenNormY != null
    if (!tapFocusPickMode && !hasPrimaryMarker && !hasPointBMarker) return

    val density = LocalDensity.current
    val densityTokens = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val reticleAccent = lp.warn
    val reticleGlassSurface = cs.hudOverlaySurface(look)
    val reticlePrimaryInk = cs.onSurface
    val reticleSecondaryInk = cs.hudOverlayContentColor(
        look = look,
        baseColor = cs.onSurfaceVariant,
        surfaceBackground = reticleGlassSurface,
    )
    val reticleAccentContent = cs.hudOverlayContentColor(
        look = look,
        baseColor = reticleAccent,
        surfaceBackground = reticleGlassSurface,
    )
    val reticleAccentBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = reticleAccent,
        surfaceBackground = reticleGlassSurface,
    )
    val reticleNeutralBorder = cs.hudOverlayBorderColor(
        look = look,
        baseColor = cs.outlineVariant,
        surfaceBackground = reticleGlassSurface,
    )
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
            val halfRingPx = with(density) { (ringSizeDp / 2f).toPx() }
            val offsetX = (bx * widthPx - halfRingPx).roundToInt().coerceIn(0, (widthPx - 1f).roundToInt())
            val offsetY = (by * heightPx - halfRingPx).roundToInt().coerceIn(0, (heightPx - 1f).roundToInt())
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .offset { IntOffset(offsetX, offsetY) }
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
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = reticleGlassSurface,
                    borderColor = cs.themedBorderTint(cs.onSurface, alpha = 0.14f, opaqueFallback = cs.outlineVariant),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.padding(top = densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_phototools_dof_rack_point_b_badge, bDist),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = look.monoFontFamily,
                        color = reticleSecondaryInk,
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
            val halfReticlePx = with(density) { (reticleSizeDp / 2f).toPx() }
            val offsetX = (ax * widthPx - halfReticlePx).roundToInt().coerceIn(0, (widthPx - 1f).roundToInt())
            val offsetY = (ay * heightPx - halfReticlePx).roundToInt().coerceIn(0, (heightPx - 1f).roundToInt())
            val isTracking = cinematicLook.dofFocusMode == DofFocusMode.TRACK_SUBJECT && tapTarget.trackSubject
            val isPointALabeled = rack.pointADistanceMeters != null
            val badgeText = if (isPointALabeled) {
                stringResource(R.string.world_phototools_dof_rack_point_a_badge, displayDist)
            } else {
                stringResource(R.string.world_phototools_dof_distance_meters, displayDist)
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .offset { IntOffset(offsetX, offsetY) }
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

                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = reticleGlassSurface,
                    borderColor = reticleAccentBorder,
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
                        color = reticleAccentContent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(
                            horizontal = densityTokens.compactSpacing,
                            vertical = 3.dp,
                        ),
                    )
                }

                if (tapTarget.isTrackableEntity) {
                    ThemedSurface(
                        onClick = onToggleTrackSubject,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.badgeShape,
                        containerColor = reticleGlassSurface,
                        borderColor = if (isTracking) reticleAccentBorder else reticleNeutralBorder,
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
                                imageVector = LinkpointIcons.Action.TargetFocus,
                                contentDescription = null,
                                tint = if (isTracking) reticleAccentContent else reticleSecondaryInk,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(densityTokens.hudChipIconGap))
                            Text(
                                text = stringResource(
                                    if (isTracking) {
                                        R.string.world_phototools_dof_track_subject
                                    } else {
                                        R.string.world_phototools_dof_track_subject_cd
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = if (isTracking) reticleAccentContent else reticleSecondaryInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // Top frosted instruction pill while Tap Focus picking mode is active.
        AnimatedVisibility(
            visible = tapFocusPickMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.badgeShape,
                containerColor = reticleGlassSurface,
                borderColor = cs.themedBorderTint(cs.onSurface, alpha = 0.14f, opaqueFallback = cs.outlineVariant),
                shadowElevation = look.cardElevation,
                modifier = Modifier
                    .safeTopBarPadding()
                    .padding(top = densityTokens.listSpacing, start = densityTokens.screenPadding, end = densityTokens.screenPadding)
                    .testTag("dof_tap_focus_prompt_pill"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.padding(
                        start = densityTokens.screenPadding,
                        end = densityTokens.microSpacing,
                        top = densityTokens.microSpacing,
                        bottom = densityTokens.microSpacing,
                    ),
                ) {
                    val promptRes = when (captureSlot) {
                        DofTapFocusCaptureSlot.ACTIVE -> R.string.world_phototools_dof_tap_focus_prompt
                        DofTapFocusCaptureSlot.POINT_A -> R.string.world_phototools_dof_tap_focus_prompt_a
                        DofTapFocusCaptureSlot.POINT_B -> R.string.world_phototools_dof_tap_focus_prompt_b
                    }
                    Text(
                        text = stringResource(promptRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = reticlePrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ThemedSurface(
                        onClick = onDoneTapFocus,
                        role = ThemedSurfaceRole.BADGE,
                        shape = look.buttonShape,
                        containerColor = cs.themedSurfaceTint(cs.onSurface, alpha = 0.14f),
                        borderColor = cs.themedBorderTint(cs.onSurface, alpha = 0.14f, opaqueFallback = cs.outlineVariant),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .defaultMinSize(minHeight = densityTokens.minTouchTarget)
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
                                text = stringResource(R.string.world_phototools_dof_done),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = reticlePrimaryInk,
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
