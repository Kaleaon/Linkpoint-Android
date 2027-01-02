package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimStatsFreshness
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

private const val PRIM_METER_SEGMENTS = 20
private const val PHYSICS_FPS_WARN_THRESHOLD = 35f
private const val PHYSICS_FPS_CRITICAL_THRESHOLD = 20f

/**
 * Responsive two-column breakdown container placed directly below [LiveSimulatorTelemetryPanel].
 * Stacks into a single column on narrow viewports and sits side by side on wide viewports.
 */
@Composable
fun DiagnosticsTelemetryBreakdownSection(
    simTelemetry: SimTelemetry,
    networkTelemetry: NetworkTelemetry?,
    region: RegionInfo?,
    circuitRemote: String?,
    nowMs: Long,
    modifier: Modifier = Modifier,
    assetTelemetry: AssetPipelineTelemetry? = null,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val isLive = simTelemetry.freshness(nowMs) == SimStatsFreshness.LIVE

    val layoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    val inSplitCockpitPane = LocalInSplitCockpitPane.current

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val useTwoColumn = layoutClass.canUseInternalTwoPaneSplit(
            containerWidthDp = maxWidth,
            splitSelection = splitSelection,
            inSplitCockpitPane = inSplitCockpitPane,
        )
        MovableTwoPaneContainer(
            useTwoPane = useTwoColumn,
            layoutKey = useTwoColumn,
            twoPaneModifier = Modifier
                .fillMaxWidth()
                .testTag("diagnostics_breakdown_two_column"),
            stackedModifier = Modifier
                .fillMaxWidth()
                .testTag("diagnostics_breakdown_single_column"),
            primaryTwoPaneModifier = { Modifier.weight(1f) },
            secondaryTwoPaneModifier = { Modifier.weight(1f) },
            primaryStackedModifier = { Modifier.fillMaxWidth() },
            secondaryStackedModifier = { Modifier.fillMaxWidth() },
            horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            verticalAlignment = Alignment.Top,
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            primaryContent = { paneModifier ->
                SimulatorPhysicsBreakdownCard(
                    simTelemetry = simTelemetry,
                    region = region,
                    isLive = isLive,
                    modifier = paneModifier,
                )
            },
            secondaryContent = { paneModifier ->
                NetworkProtocolBreakdownCard(
                    networkTelemetry = networkTelemetry,
                    region = region,
                    circuitRemote = circuitRemote,
                    isLive = isLive,
                    simTelemetry = simTelemetry,
                    assetTelemetry = assetTelemetry,
                    modifier = paneModifier,
                )
            },
        )
    }
}

/**
 * Simulator & Physics Engine breakdown card wired to [SimTelemetry] fields and
 * [RegionInfo.hardMaxObjects]. Enforces C.17 freshness neutral styling when [isLive] is false
 * and shows an em-dash fallback where live prim counts are unavailable.
 */
@Composable
fun SimulatorPhysicsBreakdownCard(
    simTelemetry: SimTelemetry,
    region: RegionInfo?,
    isLive: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val mutedColor = cs.onSurfaceVariant

    val physicsFps = simTelemetry.physicsFps
    val physicsFpsText = physicsFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    val physicsFpsColor = when {
        !isLive || physicsFps == null -> mutedColor
        physicsFps < PHYSICS_FPS_CRITICAL_THRESHOLD -> cs.error
        physicsFps < PHYSICS_FPS_WARN_THRESHOLD -> extra.warn
        else -> extra.ok
    }

    val activeScriptsText = simTelemetry.activeScripts?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    val scriptsTimeText = simTelemetry.scriptsTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    val frameTimeText = simTelemetry.frameTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    val activeAgentsText = simTelemetry.activeAgents?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    val spareSleepText = if (simTelemetry.spareTimeMs != null || simTelemetry.sleepTimeMs != null) {
        val spare = simTelemetry.spareTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
        val sleep = simTelemetry.sleepTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
        "$spare / $sleep"
    } else {
        "—"
    }
    val activeObjsIpsText = if (simTelemetry.activeObjects != null || simTelemetry.scriptIps != null) {
        val activeObjs = simTelemetry.activeObjects?.let { LocaleFormatters.formatInteger(it) } ?: "—"
        val scriptIps = simTelemetry.scriptIps?.let { LocaleFormatters.formatInteger(it.roundToInt()) } ?: "—"
        "$activeObjs · $scriptIps IPS"
    } else {
        "—"
    }

    val hardMaxObjects = region?.hardMaxObjects?.takeIf { it > 0 }
    val liveObjects = simTelemetry.simObjects?.takeIf { it >= 0 }
    val primCapacityIsLive = isLive && liveObjects != null
    val primCapacityText = when {
        primCapacityIsLive && hardMaxObjects != null ->
            "${LocaleFormatters.formatInteger(liveObjects)} / ${LocaleFormatters.formatInteger(hardMaxObjects)}"

        primCapacityIsLive -> LocaleFormatters.formatInteger(liveObjects)

        hardMaxObjects != null -> "— / ${LocaleFormatters.formatInteger(hardMaxObjects)}"

        else -> "—"
    }
    val primMeterMax = (hardMaxObjects ?: 15_000).toFloat()
    val valueNeutralColor = if (isLive) cs.onSurface else mutedColor

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.diagnostics_physics_panel_title),
        subtitle = stringResource(FeatureSettingsR.string.diagnostics_physics_panel_subtitle),
        accentColor = if (isLive) cs.primary else mutedColor,
        widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
        modifier = modifier.testTag("diagnostics_physics_panel"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_physics_fps_label),
                value = physicsFpsText,
                valueColor = physicsFpsColor,
                modifier = Modifier.testTag("diagnostics_physics_fps_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_active_scripts_label),
                value = activeScriptsText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_active_scripts_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_script_frame_time_label),
                value = scriptsTimeText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_script_frame_time_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_frame_time_label),
                value = frameTimeText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_frame_time_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_spare_time_label),
                value = spareSleepText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_spare_sleep_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_active_agents_label),
                value = activeAgentsText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_active_agents_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_active_objects_label),
                value = activeObjsIpsText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_active_objects_row"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("diagnostics_prim_capacity_row"),
                verticalArrangement = Arrangement.spacedBy(look.spacingUnit),
            ) {
                BreakdownMetricRow(
                    label = stringResource(FeatureSettingsR.string.diagnostics_region_prims_label),
                    value = primCapacityText,
                    valueColor = if (primCapacityIsLive) valueNeutralColor else mutedColor,
                )
                SegmentedMeter(
                    value = if (primCapacityIsLive) liveObjects.toFloat() else null,
                    min = 0f,
                    max = primMeterMax,
                    segments = PRIM_METER_SEGMENTS,
                    isLive = primCapacityIsLive,
                    higherIsBetter = false,
                    warnThreshold = primMeterMax * 0.8f,
                    criticalThreshold = primMeterMax * 0.95f,
                    contentDescription = stringResource(FeatureSettingsR.string.diagnostics_prim_meter_cd, primCapacityText),
                    modifier = Modifier.testTag("diagnostics_prim_capacity_meter"),
                )
            }
        }
    }
}

/**
 * Network & Protocol Stack breakdown card wired to [NetworkTelemetry] sampled on the existing
 * 1-second `telemetryNowMs` ticker, plus simulator host, simulator packet rates, and [RegionInfo.productName].
 * Enforces C.17 freshness neutral styling when [isLive] is false.
 */
@Composable
fun NetworkProtocolBreakdownCard(
    networkTelemetry: NetworkTelemetry?,
    region: RegionInfo?,
    circuitRemote: String?,
    isLive: Boolean,
    modifier: Modifier = Modifier,
    simTelemetry: SimTelemetry? = null,
    assetTelemetry: AssetPipelineTelemetry? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val mutedColor = cs.onSurfaceVariant

    val hasUdp = networkTelemetry != null && networkTelemetry.hasUdpActivity
    val udpInText = if (hasUdp) {
        LocaleFormatters.formatDecimal(networkTelemetry.udpInKbps, decimals = 1, template = "%s kbps")
    } else {
        "—"
    }
    val udpOutText = if (hasUdp) {
        LocaleFormatters.formatDecimal(networkTelemetry.udpOutKbps, decimals = 1, template = "%s kbps")
    } else {
        "—"
    }
    val hasHttpAssets = assetTelemetry != null && assetTelemetry.hasHttpBandwidthActivity
    val httpInText = if (hasHttpAssets) {
        LocaleFormatters.formatDecimal(assetTelemetry.totalHttpInKbps, decimals = 1, template = "%s kbps")
    } else {
        "—"
    }
    val hasSimPps = simTelemetry != null && (simTelemetry.inPps != null || simTelemetry.outPps != null)
    val simPpsText = if (hasSimPps) {
        val inPpsText = simTelemetry.inPps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
        val outPpsText = simTelemetry.outPps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
        "↓$inPpsText / ↑$outPpsText pps"
    } else {
        "—"
    }
    val hostText = circuitRemote?.takeIf { it.isNotBlank() } ?: "—"
    val productText = region?.productName?.takeIf { it.isNotBlank() } ?: "—"

    val liveUdpColor = if (isLive && hasUdp) cs.primary else mutedColor
    val liveHttpColor = if (isLive && hasHttpAssets) cs.primary else mutedColor
    val valueNeutralColor = if (isLive) cs.onSurface else mutedColor

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.diagnostics_network_panel_title),
        subtitle = stringResource(FeatureSettingsR.string.diagnostics_network_panel_subtitle),
        accentColor = if (isLive) cs.primary else mutedColor,
        widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
        modifier = modifier.testTag("diagnostics_network_panel"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_sim_host_label),
                value = hostText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_sim_host_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_udp_inbound_label),
                value = udpInText,
                valueColor = liveUdpColor,
                modifier = Modifier.testTag("diagnostics_udp_inbound_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_udp_outbound_label),
                value = udpOutText,
                valueColor = liveUdpColor,
                modifier = Modifier.testTag("diagnostics_udp_outbound_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_sim_pps_label),
                value = simPpsText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_sim_pps_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_http_asset_inbound_label),
                value = httpInText,
                valueColor = liveHttpColor,
                modifier = Modifier.testTag("diagnostics_http_asset_inbound_row"),
            )
            BreakdownMetricRow(
                label = stringResource(FeatureSettingsR.string.diagnostics_region_product_label),
                value = productText,
                valueColor = valueNeutralColor,
                modifier = Modifier.testTag("diagnostics_region_product_row"),
            )
        }
    }
}

@Composable
private fun BreakdownMetricRow(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = look.monoFontFamily,
                fontWeight = FontWeight.SemiBold,
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
