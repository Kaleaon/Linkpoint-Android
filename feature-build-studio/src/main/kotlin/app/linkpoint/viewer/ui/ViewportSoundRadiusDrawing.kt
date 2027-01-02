package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ProjectedSoundRadiusBounds

internal data class SoundRadiusBadgeModel(
    val localId: Long,
    val radiusMeters: Float,
)

internal fun DrawScope.drawAllProjectedSoundRadiusBounds(
    boundsList: List<ProjectedSoundRadiusBounds>,
    outerColor: Color,
    innerFadeColor: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    dashLenPx: Float,
    dashGapPx: Float,
) {
    if (boundsList.isEmpty()) return
    val fadeDashEffect = PathEffect.dashPathEffect(floatArrayOf(dashLenPx, dashGapPx), 0f)
    for (bounds in boundsList) {
        drawProjectedSoundRadiusBounds(
            bounds = bounds,
            outerColor = outerColor,
            innerFadeColor = innerFadeColor,
            haloColor = haloColor,
            strokePx = strokePx,
            haloPadPx = haloPadPx,
            fadeDashEffect = fadeDashEffect,
        )
    }
}

internal fun DrawScope.drawProjectedSoundRadiusBounds(
    bounds: ProjectedSoundRadiusBounds,
    outerColor: Color,
    innerFadeColor: Color,
    haloColor: Color,
    strokePx: Float,
    haloPadPx: Float,
    fadeDashEffect: PathEffect,
) {
    // Inner 90% fade-start cube (dashed, marking the 10% outer fade zone from SpatialAudio)
    val innerStrokePx = (strokePx * 0.78f).coerceAtLeast(1f)
    for (edge in bounds.innerFadeCubeEdges) {
        val start = Offset(edge.startX, edge.startY)
        val end = Offset(edge.endX, edge.endY)
        drawLine(
            color = haloColor.copy(alpha = haloColor.alpha * 0.7f),
            start = start,
            end = end,
            strokeWidth = innerStrokePx + haloPadPx * 0.6f,
            cap = StrokeCap.Round,
            pathEffect = fadeDashEffect,
        )
        drawLine(
            color = innerFadeColor,
            start = start,
            end = end,
            strokeWidth = innerStrokePx,
            cap = StrokeCap.Round,
            pathEffect = fadeDashEffect,
        )
    }

    // Outer llSetSoundRadius cutoff cube (solid with halo)
    for (edge in bounds.outerCubeEdges) {
        val start = Offset(edge.startX, edge.startY)
        val end = Offset(edge.endX, edge.endY)
        drawLine(
            color = haloColor,
            start = start,
            end = end,
            strokeWidth = strokePx + haloPadPx,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = outerColor,
            start = start,
            end = end,
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun SoundRadiusOverlayBadges(
    badges: List<SoundRadiusBadgeModel>,
    stateHolder: State<ProjectedGizmoState>,
    badgeColor: Color,
    compactSpacing: Dp,
    safeLeftPx: Float,
    safeTopPx: Float,
    safeRightPx: Float,
    safeBottomPx: Float,
    marginPx: Float,
) {
    for (badge in badges) {
        key("sound_${badge.localId}") {
            val radiusLabel = "${LocaleFormatters.formatDecimal(badge.radiusMeters, decimals = 1)} m"
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val bounds = stateHolder.value.soundRadiusBounds.firstOrNull {
                                it.localId == badge.localId
                            }
                            val labelX = bounds?.labelScreenX
                            val labelY = bounds?.labelScreenY
                            if (labelX != null && labelY != null) Offset(labelX, labelY) else null
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .testTag("viewport_gizmo_sound_radius_badge_${badge.localId}"),
            ) {
                Text(
                    text = radiusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = compactSpacing,
                        vertical = compactSpacing / 2,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun LightRadiusOverlayBadges(
    badges: List<LightRadiusBadgeModel>,
    stateHolder: State<ProjectedGizmoState>,
    highlightColor: Color,
    compactSpacing: Dp,
    safeLeftPx: Float,
    safeTopPx: Float,
    safeRightPx: Float,
    safeBottomPx: Float,
    marginPx: Float,
) {
    for (badge in badges) {
        key(badge.localId) {
            val radiusLabel = "${LocaleFormatters.formatDecimal(badge.radiusMeters, decimals = 1)} m"
            val badgeTint = resolveLightSphereTintColor(
                colorR = badge.colorR,
                colorG = badge.colorG,
                colorB = badge.colorB,
                fallbackColor = highlightColor,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                modifier = Modifier
                    .clampedFloatingBadgeLayout(
                        targetPosition = {
                            val sphere = stateHolder.value.lightRadiusSpheres.firstOrNull {
                                it.localId == badge.localId
                            }
                            val labelX = sphere?.labelScreenX
                            val labelY = sphere?.labelScreenY
                            if (labelX != null && labelY != null) Offset(labelX, labelY) else null
                        },
                        safeLeftPx = safeLeftPx,
                        safeTopPx = safeTopPx,
                        safeRightPx = safeRightPx,
                        safeBottomPx = safeBottomPx,
                        marginPx = marginPx,
                    )
                    .testTag("viewport_gizmo_light_radius_badge_${badge.localId}"),
            ) {
                Text(
                    text = radiusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = compactSpacing,
                        vertical = compactSpacing / 2,
                    ),
                )
            }
        }
    }
}
