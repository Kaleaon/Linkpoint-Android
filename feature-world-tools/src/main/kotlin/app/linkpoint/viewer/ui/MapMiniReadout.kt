package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.bodyYawRadiansToCompassDegrees
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Formats an avatar's Second Life body yaw (radians; `0` = East, `PI/2` = North) as a north-up
 * compass heading string (`0°` = North, `90°` = East, `180°` = South, `270°` = West).
 */
fun formatHeadingReadout(
    bodyYawRadians: Float,
    compassLabel: String?,
): String = formatHeadingDegreesReadout(
    headingDegrees = bodyYawRadiansToCompassDegrees(bodyYawRadians),
    compassLabel = compassLabel,
)

/**
 * Formats a north-up integer compass heading (`0..359`) with an optional localized cardinal label,
 * returning `"—"` when unavailable.
 */
fun formatHeadingDegreesReadout(
    headingDegrees: Int?,
    compassLabel: String?,
): String {
    if (headingDegrees == null) return "—"
    val normalized = ((headingDegrees % 360) + 360) % 360
    return if (compassLabel.isNullOrBlank()) {
        "$normalized°"
    } else {
        "$normalized° $compassLabel"
    }
}

private fun compassBearingResForHeadingDegrees(headingDegrees: Int?): Int? {
    if (headingDegrees == null) return null
    val yawRadians = Math.toRadians(90.0 - headingDegrees.toDouble())
    return RadarAccessibility.compassBearing(
        dx = cos(yawRadians),
        dy = sin(yawRadians),
    )
}

/**
 * Shared 4-field Map MINI telemetry readout displaying `REGION`, `POSITION`, `HEADING`, `DRAW`,
 * and a north-up draw-distance footer caption for both [PersistentRadarMapPane] and [MiniMapView].
 */
@Composable
fun MapMiniReadout(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val region by host.session.region.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    MapMiniReadout(
        regionName = region?.name,
        agentPositionFlow = host.session.agentPosition,
        headingDegreesFlow = host.session.headingDegrees,
        drawDistanceMetersFlow = host.drawDistanceMeters,
        hideLocation = hideLocation,
        modifier = modifier,
    )
}

/**
 * Flow-driven 4-field Map MINI telemetry readout displaying `REGION`, `POSITION`, `HEADING`,
 * `DRAW`, and an optional north-up draw-distance footer caption. When [hideLocation] is `true`
 * (RLVa), `REGION` and `POSITION` are redacted to `"—"` while `HEADING` and `DRAW` remain visible.
 */
@Composable
fun MapMiniReadout(
    regionName: String?,
    agentPositionFlow: StateFlow<Vec3?>,
    headingDegreesFlow: StateFlow<Int?>,
    drawDistanceMetersFlow: StateFlow<Float>,
    hideLocation: Boolean,
    modifier: Modifier = Modifier,
    showFooter: Boolean = true,
    containerColor: Color = LocalLinkpointLook.current.tileSurface,
) {
    val look = LocalLinkpointLook.current
    val agentPos by agentPositionFlow.collectAsStateWithLifecycle()
    val headingDegrees by headingDegreesFlow.collectAsStateWithLifecycle()
    val drawDistanceMeters by drawDistanceMetersFlow.collectAsStateWithLifecycle()

    val regionText = if (hideLocation) {
        "—"
    } else {
        regionName?.ifBlank { null } ?: "—"
    }
    val positionText = if (hideLocation) {
        "—"
    } else {
        agentPos?.let { "${it.x.roundToInt()}, ${it.y.roundToInt()}, ${it.z.roundToInt()}" } ?: "—"
    }
    val compassRes = remember(headingDegrees) {
        compassBearingResForHeadingDegrees(headingDegrees)
    }
    val compassLabel = compassRes?.let { stringResource(it) }
    val headingText = formatHeadingDegreesReadout(
        headingDegrees = headingDegrees,
        compassLabel = compassLabel,
    )
    val drawMeters = if (drawDistanceMeters.isFinite()) drawDistanceMeters.roundToInt() else 0
    val drawText = "$drawMeters m"
    val footerText = stringResource(FeatureWorldToolsR.string.persistent_map_mini_footer, drawMeters)
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier.testTag("map_mini_readout"),
        shape = look.cardShape,
        containerColor = containerColor,
        border = look.cardBorder,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = look.densityTokens.listSpacing, vertical = look.densityTokens.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                MapMiniMetricCell(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_region", "Region")).uppercase(locale),
                    value = regionText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("map_mini_region"),
                )
                MapMiniMetricCell(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_position", "Position")).uppercase(locale),
                    value = positionText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("map_mini_position"),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                MapMiniMetricCell(
                    label = stringResource(FeatureWorldToolsR.string.split_detail_label_heading).uppercase(locale),
                    value = headingText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("map_mini_heading"),
                )
                MapMiniMetricCell(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_inline_gfx_draw_label", "DRAW")).uppercase(locale),
                    value = drawText,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("map_mini_draw"),
                )
            }
            if (showFooter) {
                ThemedHorizontalDivider()
                Text(
                    text = footerText,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("map_mini_footer"),
                )
            }
        }
    }
}

@Composable
private fun MapMiniMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(1.dp), // guardrail-allow-literal-spacing: tight micro-gap between metric label and value
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
