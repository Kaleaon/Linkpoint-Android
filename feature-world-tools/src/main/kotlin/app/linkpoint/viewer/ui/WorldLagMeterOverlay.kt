package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.diagnostics.LagCause
import app.linkpoint.core.diagnostics.LagMeterAssessment
import app.linkpoint.core.diagnostics.LagMeterEvaluator
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.diagnostics.ServerSubsystem
import app.linkpoint.core.model.SimStatId
import app.linkpoint.core.model.SimStatsFreshness
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PipBoySegmentedPhosphorGauge
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.hudSurfaceColors
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.delay
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Unified in-world Lag Meter pill and expandable Statistics HUD rendered in Slot 1 (Top-Start)
 * of [WorldScreen].
 *
 * - Collapsed state: compact clickable pill (`>= 48.dp`) showing Client, Network, and Server
 *   status lamps alongside live FPS, ping, and simulator FPS.
 * - Expanded state: collapsible Statistics HUD with four sections (Lag Cause, Client, Network,
 *   and Simulator with per-subsystem server time breakdown).
 * - Freshness rule (C.17): stale or missing simulator samples never use `LocalLinkpoint.current.ok`
 *   green styling; instead they render muted neutral indicators and an explicit stale/no-sample label.
 */
@Composable
fun WorldLagMeterOverlay(
    worldStats: WorldStats,
    simTelemetry: SimTelemetry,
    regionName: String?,
    vramBudgetMb: Int,
    onDisableOverlay: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    initialExpanded: Boolean = false,
    nowMsOverride: Long? = null,
    circuitPingRttMs: Long? = null,
    circuitPacketLossRatio: Float? = null,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxHeight: Dp = Dp.Unspecified,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.SIMPLE,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
    val isStargate = layout.navChrome == NavChrome.STARGATE_COMMAND
    val isCyberpunk = layout.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = layout.navChrome == NavChrome.LEFT_RAIL
    var internalExpanded by rememberSaveable { mutableStateOf(initialExpanded) }
    val isExpanded = expanded ?: internalExpanded
    val setExpanded: (Boolean) -> Unit = { next ->
        if (onExpandedChange != null) {
            onExpandedChange(next)
        } else {
            internalExpanded = next
        }
    }
    var clientExpanded by rememberSaveable { mutableStateOf(false) }
    var networkExpanded by rememberSaveable { mutableStateOf(true) }
    var simulatorExpanded by rememberSaveable { mutableStateOf(true) }

    var liveNowMs by remember { mutableLongStateOf(nowMsOverride ?: System.currentTimeMillis()) }
    if (nowMsOverride == null) {
        LaunchedEffect(Unit) {
            while (true) {
                liveNowMs = System.currentTimeMillis()
                delay(SimStatId.MIN_TELEMETRY_INTERVAL_MS)
            }
        }
    }
    val effectiveNowMs = nowMsOverride ?: liveNowMs

    val trackedGpuMb = if (worldStats.trackedGpuMemoryMb > 0) worldStats.trackedGpuMemoryMb else worldStats.vramUsedMb
    val assessment = remember(
        worldStats.fps,
        worldStats.texturesPending,
        worldStats.meshesPending,
        trackedGpuMb,
        vramBudgetMb,
        simTelemetry,
        effectiveNowMs,
        regionName,
        circuitPingRttMs,
        circuitPacketLossRatio,
    ) {
        LagMeterEvaluator.evaluate(
            clientFps = worldStats.fps,
            simTelemetry = simTelemetry,
            nowMs = effectiveNowMs,
            circuitPingRttMs = circuitPingRttMs,
            circuitPacketLossRatio = circuitPacketLossRatio,
            texturesPending = worldStats.texturesPending,
            meshesPending = worldStats.meshesPending,
            vramUsedMb = trackedGpuMb,
            vramBudgetMb = vramBudgetMb,
            regionName = regionName,
        )
    }

    val accentColor = lagSeverityColor(assessment.overallSeverity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val maxWidthCeiling = computePerfOverlayMaxWidthCeiling(clampedScale)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val effectiveMaxWidth = maxWidth.coerceIn(HUD_PERF_OVERLAY_MIN_WIDTH, maxWidthCeiling)
    val isCompactBudget = isCompactHudOverlayHeightBudget(maxHeight)
    val scaledCardPadding = if (isCompactBudget) {
        (8f * clampedScale).dp.coerceAtMost(10.dp)
    } else {
        (density.cardPadding.value * clampedScale).dp
    }
    val scaledListSpacing = if (isCompactBudget) {
        4.dp
    } else {
        (density.listSpacing.value * clampedScale).dp
    }
    val topStripHeight = look.toolPanelChrome.topStripHeight
    val minSingleLineHeaderHeight = lagMeterCollapsedHeaderContentHeight(
        navChrome = layout.navChrome,
        clampedScale = clampedScale,
        compactBudget = isCompactBudget,
    )
    val contentMaxHeight = if (maxHeight != Dp.Unspecified) {
        (maxHeight - topStripHeight).coerceAtLeast(minSingleLineHeaderHeight)
    } else {
        Dp.Unspecified
    }
    val outerHeightModifier = if (contentMaxHeight != Dp.Unspecified) {
        val capModifier = Modifier.heightIn(max = contentMaxHeight)
        if (!isExpanded) {
            capModifier.verticalScroll(rememberScrollState())
        } else {
            capModifier
        }
    } else {
        Modifier
    }

    ThemedHudSurface(
        modifier = modifier
            .widthIn(min = HUD_PERF_OVERLAY_MIN_WIDTH, max = effectiveMaxWidth)
            .testTag("world_lag_meter_overlay"),
        accentColor = accentColor,
        showTopStrip = true,
        paneTitle = stringResource(ViewerResourceBridge.stringResByName("world_tools_lag_meter", "Lag Meter")),
        onDismissRequest = onDisableOverlay,
    ) {
        Column(modifier = outerHeightModifier) {
            if (isStargate) {
                val isLive = assessment.freshness == SimStatsFreshness.LIVE
                val chevronAccentColor = if (isLive) accentColor else cs.onSurfaceVariant
                StargateChevronTelemetryAccent(
                    activeIndex = resolveStargateLagChevronActiveIndex(
                        severity = assessment.overallSeverity,
                        isLive = isLive,
                    ),
                    accentColor = chevronAccentColor,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = (10f * clampedScale).dp,
                            end = (10f * clampedScale).dp,
                            top = if (isCompactBudget) 2.dp else (6f * clampedScale).dp,
                        )
                        .height(if (isCompactBudget) 3.dp else (4f * clampedScale).dp)
                        .testTag("world_lag_meter_stargate_chevron_accent"),
                )
            } else if (isPipBoy) {
                val isLive = assessment.freshness == SimStatsFreshness.LIVE
                val gaugeAccent = if (isLive) accentColor else cs.onSurfaceVariant
                PipBoySegmentedPhosphorGauge(
                    filledSegments = resolvePipBoyLagGaugeSegments(
                        severity = assessment.overallSeverity,
                        isLive = isLive,
                    ),
                    accentColor = gaugeAccent,
                    surfaceBackground = look.viewportOverlaySurface,
                    segmentTestTagPrefix = "world_lag_meter_pipboy_health_segment",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = (10f * clampedScale).dp,
                            end = (10f * clampedScale).dp,
                            top = if (isCompactBudget) 2.dp else (6f * clampedScale).dp,
                        )
                        .height(if (isCompactBudget) 3.dp else (4f * clampedScale).dp)
                        .testTag("world_lag_meter_pipboy_health_gauge"),
                )
            } else if (isCyberpunk) {
                val isLive = assessment.freshness == SimStatsFreshness.LIVE
                val ruleAccent = if (isLive) accentColor else cs.onSurfaceVariant
                CyberpunkTelemetryHeaderRule(
                    fillFraction = resolveCyberpunkLagFillFraction(
                        severity = assessment.overallSeverity,
                        isLive = isLive,
                    ),
                    accentColor = ruleAccent,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = (10f * clampedScale).dp,
                            end = (10f * clampedScale).dp,
                            top = if (isCompactBudget) 2.dp else (6f * clampedScale).dp,
                        )
                        .height(if (isCompactBudget) 3.dp else (4f * clampedScale).dp)
                        .testTag("world_lag_meter_cyberpunk_telemetry_rule"),
                )
            } else if (isArtDeco) {
                val isLive = assessment.freshness == SimStatsFreshness.LIVE
                val ruleAccent = if (isLive) accentColor else cs.onSurfaceVariant
                ArtDecoRuleHeaderDivider(
                    metallic = lp.metallic,
                    fallbackAccent = ruleAccent,
                    showSteppedTicks = !isCompactBudget,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .padding(
                            start = (10f * clampedScale).dp,
                            end = (10f * clampedScale).dp,
                            top = if (isCompactBudget) 2.dp else (6f * clampedScale).dp,
                        )
                        .testTag("world_lag_meter_art_deco_header_rule"),
                )
            }
            LagMeterHeaderRow(
                worldStats = worldStats,
                simTelemetry = simTelemetry,
                assessment = assessment,
                expanded = isExpanded,
                onToggleExpanded = { setExpanded(!isExpanded) },
                onClose = onDisableOverlay,
                scale = clampedScale,
                telemetryVerbosity = telemetryVerbosity,
                compactBudget = isCompactBudget,
            )
            if (isExpanded) {
                if (isArtDeco) {
                    val isLive = assessment.freshness == SimStatsFreshness.LIVE
                    val ruleAccent = if (isLive) accentColor else cs.onSurfaceVariant
                    ArtDecoRuleHeaderDivider(
                        metallic = lp.metallic,
                        fallbackAccent = ruleAccent,
                        showSteppedTicks = true,
                        surfaceBackground = look.viewportOverlaySurface,
                        modifier = Modifier.testTag("world_lag_meter_art_deco_divider"),
                    )
                } else {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                }
                val bodyHeightModifier = if (maxHeight != Dp.Unspecified) {
                    Modifier.weight(1f, fill = false)
                } else {
                    Modifier.adaptiveViewportMaxHeight(
                        viewportFraction = 0.55f,
                        fallbackMaxHeight = 420.dp,
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(bodyHeightModifier)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = scaledCardPadding, vertical = scaledListSpacing)
                        .testTag("world_lag_meter_expanded_body"),
                    verticalArrangement = Arrangement.spacedBy(scaledListSpacing),
                ) {
                    LagMeterCauseSection(
                        assessment = assessment,
                        simTelemetry = simTelemetry,
                        nowMs = effectiveNowMs,
                        regionName = regionName,
                        scale = clampedScale,
                        telemetryVerbosity = telemetryVerbosity,
                    )
                    LagMeterClientSection(
                        worldStats = worldStats,
                        assessment = assessment,
                        trackedGpuMb = trackedGpuMb,
                        expanded = clientExpanded,
                        onToggle = { clientExpanded = !clientExpanded },
                        scale = clampedScale,
                        telemetryVerbosity = telemetryVerbosity,
                    )
                    LagMeterNetworkSection(
                        simTelemetry = simTelemetry,
                        assessment = assessment,
                        nowMs = effectiveNowMs,
                        expanded = networkExpanded,
                        onToggle = { networkExpanded = !networkExpanded },
                        scale = clampedScale,
                        telemetryVerbosity = telemetryVerbosity,
                    )
                    LagMeterSimulatorSection(
                        simTelemetry = simTelemetry,
                        assessment = assessment,
                        expanded = simulatorExpanded,
                        onToggle = { simulatorExpanded = !simulatorExpanded },
                        scale = clampedScale,
                        telemetryVerbosity = telemetryVerbosity,
                    )
                }
            }
        }
    }
}

@Composable
private fun LagMeterHeaderRow(
    worldStats: WorldStats,
    simTelemetry: SimTelemetry,
    assessment: LagMeterAssessment,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onClose: () -> Unit,
    scale: Float,
    telemetryVerbosity: TelemetryVerbosity,
    compactBudget: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val indicatorTextStyle = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .scaledForHudOverlay(scale, LocalLinkpointPackGeometry.current.minMetadataDp)
    val clientColor = lagSeverityColor(assessment.client.severity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)
    val networkColor = lagSeverityColor(assessment.network.severity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)
    val serverColor = lagSeverityColor(assessment.server.severity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)

    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val isLive = assessment.freshness == SimStatsFreshness.LIVE
    val clientChipText = if (isSimple) {
        stringResource(
            FeatureWorldToolsR.string.world_lag_meter_client_chip_simple,
            localizedSimpleHealthLabel(assessment.client.severity),
        )
    } else {
        val clientMetric = if (worldStats.fps > 0) {
            stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_fps_value", "%1\$s FPS"), "${worldStats.fps}")
        } else {
            "—"
        }
        stringResource(FeatureWorldToolsR.string.world_lag_meter_client_chip, clientMetric)
    }
    val networkChipText = if (isSimple) {
        stringResource(
            FeatureWorldToolsR.string.world_lag_meter_network_chip_simple,
            localizedSimpleHealthLabel(assessment.network.severity),
        )
    } else {
        val pingMetric = assessment.effectivePingRttMs?.takeIf { it >= 0L }?.let { "$it ms" } ?: "—"
        stringResource(FeatureWorldToolsR.string.world_lag_meter_network_chip, pingMetric)
    }
    val serverChipText = if (isSimple) {
        stringResource(
            FeatureWorldToolsR.string.world_lag_meter_server_chip_simple,
            localizedSimpleHealthLabel(assessment.server.severity),
        )
    } else {
        val simFpsMetric = simTelemetry.simFps?.let {
            stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_fps_value", "%1\$s FPS"), LocaleFormatters.formatDecimal(it, decimals = 1))
        } ?: "—"
        stringResource(FeatureWorldToolsR.string.world_lag_meter_server_chip, simFpsMetric)
    }

    val expandCd = if (expanded) {
        stringResource(FeatureWorldToolsR.string.world_lag_meter_collapse_cd)
    } else {
        stringResource(FeatureWorldToolsR.string.world_lag_meter_expand_cd)
    }
    val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
    val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))

    val fontScale = currentEffectiveFontScale()
    val headerIndicators: @Composable (Modifier, Boolean) -> Unit = { flowModifier, allowWrap ->
        FlowRow(
            modifier = flowModifier
                .defaultMinSize(minHeight = HUD_MIN_TOUCH_TARGET)
                .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggleExpanded)
                .linkpointExpandableState(
                    expanded = expanded,
                    expandedStateLabel = expandedStateLabel,
                    collapsedStateLabel = collapsedStateLabel,
                )
                .testTag("world_lag_meter_pill"),
            horizontalArrangement = Arrangement.spacedBy((density.listSpacing.value * scale).dp),
            verticalArrangement = Arrangement.spacedBy((2f * scale).dp, Alignment.CenterVertically),
        ) {
            LagStatusIndicator(
                text = clientChipText,
                lampColor = clientColor,
                textColor = if (assessment.client.severity == LagSeverity.WARNING || assessment.client.severity == LagSeverity.CRITICAL) {
                    clientColor
                } else {
                    cs.onSurface
                },
                testTag = "world_lag_meter_client_indicator",
                severityLabel = localizedLagSeverityLabel(assessment.client.severity),
                textStyle = indicatorTextStyle,
                scale = scale,
                allowWrap = allowWrap,
            )
            LagStatusIndicator(
                text = networkChipText,
                lampColor = networkColor,
                textColor = if (isLive && (assessment.network.severity == LagSeverity.WARNING || assessment.network.severity == LagSeverity.CRITICAL)) {
                    networkColor
                } else if (!isLive) {
                    cs.onSurfaceVariant
                } else {
                    cs.onSurface
                },
                testTag = "world_lag_meter_network_indicator",
                severityLabel = localizedLagSeverityLabel(assessment.network.severity),
                textStyle = indicatorTextStyle,
                scale = scale,
                allowWrap = allowWrap,
            )
            LagStatusIndicator(
                text = serverChipText,
                lampColor = serverColor,
                textColor = if (isLive && (assessment.server.severity == LagSeverity.WARNING || assessment.server.severity == LagSeverity.CRITICAL)) {
                    serverColor
                } else if (!isLive) {
                    cs.onSurfaceVariant
                } else {
                    cs.onSurface
                },
                testTag = "world_lag_meter_server_indicator",
                severityLabel = localizedLagSeverityLabel(assessment.server.severity),
                textStyle = indicatorTextStyle,
                scale = scale,
                allowWrap = allowWrap,
            )
        }
    }
    val headerButtons: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onToggleExpanded,
            stateDescription = if (expanded) {
                expandedStateLabel
            } else {
                collapsedStateLabel
            },
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                .testTag("world_lag_meter_expand_button"),
        ) {
            Icon(
                imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                contentDescription = expandCd,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        ThemedIconButton(
            onClick = onClose,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                .testTag("world_lag_meter_close_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_lag_meter_close_cd),
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackControlsAbove = fontScale >= 1.5f || (maxWidth < LAG_METER_STACK_CONTROLS_MIN_WIDTH && fontScale > 1.0f)
        if (stackControlsAbove) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = (10f * scale).dp,
                        end = (6f * scale).dp,
                        top = if (compactBudget) 1.dp else (4f * scale).dp,
                        bottom = if (compactBudget) 1.dp else (4f * scale).dp,
                    ),
                verticalArrangement = Arrangement.spacedBy((2f * scale).dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    headerButtons()
                }
                headerIndicators(Modifier.fillMaxWidth(), true)
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = (10f * scale).dp,
                        end = (2f * scale).dp,
                        top = if (compactBudget) 1.dp else (4f * scale).dp,
                        bottom = if (compactBudget) 1.dp else (4f * scale).dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((density.listSpacing.value * scale / 2f).dp),
            ) {
                headerIndicators(Modifier.weight(1f), false)
                headerButtons()
            }
        }
    }
}

private val LAG_METER_STACK_CONTROLS_MIN_WIDTH: Dp = 260.dp

@Composable
private fun LagStatusIndicator(
    text: String,
    lampColor: Color,
    textColor: Color,
    testTag: String,
    severityLabel: String,
    textStyle: TextStyle,
    scale: Float,
    allowWrap: Boolean = false,
) {
    val badgeShape = LocalLinkpointLook.current.badgeShape
    Row(
        modifier = Modifier
            .semantics(mergeDescendants = true) { stateDescription = severityLabel }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy((4f * scale).dp),
    ) {
        Box(
            modifier = Modifier
                .size((8f * scale).dp)
                .clip(badgeShape)
                .background(lampColor),
        )
        val highFontScale = currentEffectiveFontScale() >= 1.5f
        Text(
            text = text,
            style = textStyle,
            color = textColor,
            maxLines = when {
                allowWrap -> Int.MAX_VALUE
                highFontScale -> 2
                else -> 1
            },
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LagMeterCauseSection(
    assessment: LagMeterAssessment,
    simTelemetry: SimTelemetry,
    nowMs: Long,
    regionName: String?,
    scale: Float,
    telemetryVerbosity: TelemetryVerbosity,
) {
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val resolvedLook = LocalLinkpointLook.current
    val primary = assessment.primaryCause
    val severity = primary?.severity ?: assessment.overallSeverity
    val accentColor = lagSeverityColor(severity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)
    val (_, hudParentSurface) = hudSurfaceColors(
        pack = layout,
        accentColor = accentColor,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = lp,
        resolvedLook = resolvedLook,
    )
    val tintedColors = when (severity) {
        LagSeverity.CRITICAL -> AccessibleControlsDefaults.resolveStatusBadgeColors(
            tone = StatusBadgeTone.ERROR,
            surface = hudParentSurface,
            surfaceVariant = cs.surfaceVariant,
            onSurface = cs.onSurface,
            onSurfaceVariant = cs.onSurfaceVariant,
            primary = cs.primary,
            error = cs.error,
            ok = lp.ok,
            warn = lp.warn,
            outlineVariant = cs.outlineVariant,
            blendFraction = 0.14f,
            brutalist = resolvedLook.chromeProfile == ChromeProfile.BRUTALIST,
            highContrast = resolvedLook.highContrast,
        )

        LagSeverity.WARNING -> AccessibleControlsDefaults.resolveStatusBadgeColors(
            tone = StatusBadgeTone.WARNING,
            surface = hudParentSurface,
            surfaceVariant = cs.surfaceVariant,
            onSurface = cs.onSurface,
            onSurfaceVariant = cs.onSurfaceVariant,
            primary = cs.primary,
            error = cs.error,
            ok = lp.ok,
            warn = lp.warn,
            outlineVariant = cs.outlineVariant,
            blendFraction = 0.14f,
            brutalist = resolvedLook.chromeProfile == ChromeProfile.BRUTALIST,
            highContrast = resolvedLook.highContrast,
        )

        LagSeverity.NORMAL, LagSeverity.UNKNOWN -> null
    }
    val bgColor = tintedColors?.containerColor ?: cs.surfaceContainerLow
    val effectiveBg = tintedColors?.effectiveBackground ?: cs.surfaceContainerLow
    val headingColor = tintedColors?.textTint ?: ColorContrast.ensureMinContrast(
        fg = cs.onSurfaceVariant,
        bg = effectiveBg,
        minRatio = resolvedLook.textFloor,
    )
    val iconTint = tintedColors?.iconTint ?: accentColor
    val bodyTextColor = ColorContrast.ensureMinContrast(
        fg = cs.onSurface,
        bg = effectiveBg,
        minRatio = resolvedLook.textFloor,
    )

    val regionLabel = regionName?.takeIf { it.isNotBlank() }
        ?: stringResource(FeatureWorldToolsR.string.world_lag_meter_region_fallback)
    val ageLabel = lagMeterAgeLabel(simTelemetry.ageMs(nowMs))
    val causeText = localizedLagCauseMessage(
        cause = primary?.cause ?: LagCause.NONE,
        regionLabel = regionLabel,
        ageLabel = ageLabel,
        isSimple = isSimple,
    )

    val isLive = assessment.freshness == SimStatsFreshness.LIVE
    val causeAccent = if (isLive) accentColor else cs.onSurfaceVariant
    val minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp
    ThemedTelemetryCard(
        containerColor = bgColor,
        backdropColor = hudParentSurface,
        accentColor = causeAccent,
        borderColor = tintedColors?.borderColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("world_lag_meter_causes_section"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = (10f * scale).dp, vertical = (8f * scale).dp),
            verticalArrangement = Arrangement.spacedBy((3f * scale).dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
            ) {
                if (severity == LagSeverity.WARNING || severity == LagSeverity.CRITICAL) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size((14f * scale).dp),
                    )
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lag_meter_section_causes),
                    style = MaterialTheme.typography.labelMedium.scaledForHudOverlay(scale, minMetadataDp),
                    fontWeight = FontWeight.SemiBold,
                    color = headingColor,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Text(
                text = causeText,
                style = MaterialTheme.typography.bodySmall.scaledForHudOverlay(scale, minMetadataDp),
                color = bodyTextColor,
                modifier = Modifier.testTag("world_lag_meter_cause_text"),
            )
        }
    }
}

@Composable
private fun LagMeterClientSection(
    worldStats: WorldStats,
    assessment: LagMeterAssessment,
    trackedGpuMb: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    scale: Float,
    telemetryVerbosity: TelemetryVerbosity,
) {
    val cs = MaterialTheme.colorScheme
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val monoSmall = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .scaledForHudOverlay(scale, LocalLinkpointPackGeometry.current.minMetadataDp)
    val fpsText = if (worldStats.fps > 0) "${worldStats.fps}" else "—"
    val frameTimeText = if (worldStats.frameTimeMs > 0f && worldStats.fps > 0) {
        LocaleFormatters.formatMilliseconds(worldStats.frameTimeMs)
    } else {
        "—"
    }
    val hasPacing = worldStats.frameSampleCount > 0
    val p50Text = if (hasPacing && worldStats.p50FrameMs > 0f) LocaleFormatters.formatMilliseconds(worldStats.p50FrameMs) else "—"
    val p95Text = if (hasPacing && worldStats.p95FrameMs > 0f) LocaleFormatters.formatMilliseconds(worldStats.p95FrameMs) else "—"
    val hasDraw = hasPacing ||
        worldStats.drawCalls > 0 ||
        worldStats.triangleCount > 0 ||
        worldStats.mainPassDrawCalls > 0 ||
        worldStats.offscreenDrawCalls > 0
    val drawCallsText = if (hasDraw) LocaleFormatters.formatInteger(worldStats.drawCalls) else "—"
    val kTrisText = if (hasDraw) LocaleFormatters.formatDecimal(worldStats.triangleCount / 1000f, decimals = 1) else "—"
    val drawBreakdownSuffix = if (hasDraw) {
        formatDrawLoadBreakdownSuffix(
            mainPassDrawCalls = worldStats.mainPassDrawCalls,
            mainPassTriangleCount = worldStats.mainPassTriangleCount,
            offscreenDrawCalls = worldStats.offscreenDrawCalls,
            offscreenTriangleCount = worldStats.offscreenTriangleCount,
            drawTelemetryScope = worldStats.drawTelemetryScope,
        )
    } else {
        ""
    }
    val simpleClientSummary = if (worldStats.fps > 0) {
        stringResource(
            FeatureWorldToolsR.string.world_stats_simple_fps_summary,
            localizedSimpleHealthLabel(assessment.client.severity),
            worldStats.fps,
            "",
        )
    } else {
        stringResource(FeatureWorldToolsR.string.world_stats_simple_fps_measuring)
    }

    LagMeterCollapsibleSection(
        title = stringResource(FeatureWorldToolsR.string.world_lag_meter_section_client),
        subtitle = if (isSimple) {
            simpleClientSummary
        } else {
            stringResource(
                FeatureWorldToolsR.string.world_lag_meter_client_summary,
                fpsText,
                worldStats.targetFps,
                frameTimeText,
                trackedGpuMb,
            )
        },
        expanded = expanded,
        onToggle = onToggle,
        sectionTag = "world_lag_meter_client_section",
        headerTag = "world_lag_meter_client_header",
        scale = scale,
    ) {
        if (isSimple) {
            Text(
                text = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_stats_simple_avatars,
                    worldStats.avatars,
                    worldStats.avatars,
                    "",
                ),
                style = monoSmall,
                color = cs.onSurfaceVariant,
            )
            if (worldStats.meshesPending > 0 || worldStats.texturesPending > 0) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_stats_simple_loading),
                    style = monoSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        } else {
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_lag_meter_client_details,
                    drawCallsText,
                    kTrisText,
                    worldStats.drawn,
                    worldStats.objectsInRegion,
                ) + drawBreakdownSuffix,
                style = monoSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_lag_meter_client_details_row"),
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_lag_meter_client_pacing,
                    p50Text,
                    p95Text,
                    worldStats.avatars,
                ),
                style = monoSmall,
                color = cs.onSurfaceVariant,
            )
            if (worldStats.meshesPending > 0 || worldStats.texturesPending > 0) {
                Text(
                    text = pluralStringResource(
                        FeatureWorldToolsR.plurals.world_lag_meter_client_pending,
                        worldStats.meshesPending,
                        worldStats.meshesPending,
                        worldStats.texturesPending,
                    ),
                    style = monoSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LagMeterNetworkSection(
    simTelemetry: SimTelemetry,
    assessment: LagMeterAssessment,
    nowMs: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    scale: Float,
    telemetryVerbosity: TelemetryVerbosity,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val monoSmall = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .scaledForHudOverlay(scale, LocalLinkpointPackGeometry.current.minMetadataDp)
    val pingText = assessment.effectivePingRttMs?.takeIf { it >= 0L }?.let { "$it ms" } ?: "—"
    val lossText = assessment.effectivePacketLossRatio?.let { ratio ->
        "${LocaleFormatters.formatDecimal((ratio * 100f).coerceIn(0f, 100f), decimals = 1)}%"
    } ?: "—"
    val ageLabel = lagMeterAgeLabel(simTelemetry.ageMs(nowMs))
    val freshnessLabel = when (assessment.freshness) {
        SimStatsFreshness.LIVE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_status_live_label, ageLabel)
        SimStatsFreshness.STALE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_status_stale_label, ageLabel)
        SimStatsFreshness.NO_SAMPLE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_status_no_sample_label)
    }
    val freshnessColor = when (assessment.freshness) {
        SimStatsFreshness.LIVE -> lp.ok
        SimStatsFreshness.STALE, SimStatsFreshness.NO_SAMPLE -> cs.onSurfaceVariant
    }

    LagMeterCollapsibleSection(
        title = stringResource(FeatureWorldToolsR.string.world_lag_meter_section_network),
        subtitle = null,
        expanded = expanded,
        onToggle = onToggle,
        sectionTag = "world_lag_meter_network_section",
        headerTag = "world_lag_meter_network_header",
        scale = scale,
    ) {
        if (isSimple) {
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_lag_meter_network_simple_summary,
                    localizedSimpleHealthLabel(assessment.network.severity),
                ),
                style = monoSmall,
                color = cs.onSurface,
            )
        } else {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_network_summary", "Ping RTT %1\$s · Packet Loss %2\$s"), pingText, lossText),
                style = monoSmall,
                color = cs.onSurface,
            )
        }
        Text(
            text = freshnessLabel,
            style = monoSmall,
            color = freshnessColor,
            modifier = Modifier.testTag("world_lag_meter_freshness_label"),
        )
    }
}

@Composable
private fun LagMeterSimulatorSection(
    simTelemetry: SimTelemetry,
    assessment: LagMeterAssessment,
    expanded: Boolean,
    onToggle: () -> Unit,
    scale: Float,
    telemetryVerbosity: TelemetryVerbosity,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val monoSmall = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .scaledForHudOverlay(scale, LocalLinkpointPackGeometry.current.minMetadataDp)
    val simFpsText = simTelemetry.simFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    val dilationText = simTelemetry.timeDilation?.let { LocaleFormatters.formatDecimal(it, decimals = 2) } ?: "—"
    val physicsFpsText = simTelemetry.physicsFps?.let {
        stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_fps_value", "%1\$s FPS"), LocaleFormatters.formatDecimal(it, decimals = 1))
    } ?: "—"
    val agentsText = simTelemetry.activeAgents?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    val scriptsText = simTelemetry.activeScripts?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    val dominant = assessment.server.dominantSubsystem
    val highlightColor = lagSeverityColor(assessment.server.severity, cs.error, lp.warn, lp.ok, cs.onSurfaceVariant)

    LagMeterCollapsibleSection(
        title = stringResource(FeatureWorldToolsR.string.world_lag_meter_section_simulator),
        subtitle = null,
        expanded = expanded,
        onToggle = onToggle,
        sectionTag = "world_lag_meter_simulator_section",
        headerTag = "world_lag_meter_simulator_header",
        scale = scale,
    ) {
        if (isSimple) {
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_lag_meter_sim_simple_summary,
                    localizedSimpleHealthLabel(assessment.server.severity),
                ),
                style = monoSmall,
                color = cs.onSurface,
            )
            simTelemetry.activeAgents?.let { activeAgents ->
                Text(
                    text = pluralStringResource(
                        FeatureWorldToolsR.plurals.world_stats_simple_avatars,
                        activeAgents,
                        activeAgents,
                        "",
                    ),
                    style = monoSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (
                dominant != null &&
                assessment.freshness == SimStatsFreshness.LIVE &&
                (assessment.server.severity == LagSeverity.WARNING || assessment.server.severity == LagSeverity.CRITICAL)
            ) {
                val dominantLabel = when (dominant) {
                    ServerSubsystem.SCRIPTS -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_scripts", "Scripts"))
                    ServerSubsystem.PHYSICS -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_physics", "Physics"))
                    ServerSubsystem.AGENT -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_agent", "Agent"))
                    ServerSubsystem.NET -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_net", "Net"))
                    ServerSubsystem.IMAGE -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_image", "Image"))
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lag_meter_sim_simple_bottleneck, dominantLabel),
                    style = monoSmall,
                    color = highlightColor,
                )
            }
        } else {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_lag_meter_sim_summary, simFpsText, dilationText, physicsFpsText),
                style = monoSmall,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_lag_meter_sim_counts, agentsText, scriptsText),
                style = monoSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Column(verticalArrangement = Arrangement.spacedBy((density.listSpacing.value * scale / 2f).dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
                ) {
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_scripts", "Scripts")),
                        valueMs = simTelemetry.scriptsTimeMs,
                        highlighted = dominant == ServerSubsystem.SCRIPTS,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_scripts"),
                    )
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_physics", "Physics")),
                        valueMs = simTelemetry.physicsTimeMs,
                        highlighted = dominant == ServerSubsystem.PHYSICS,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_physics"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
                ) {
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_agent", "Agent")),
                        valueMs = simTelemetry.agentTimeMs,
                        highlighted = dominant == ServerSubsystem.AGENT,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_agent"),
                    )
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_net", "Net")),
                        valueMs = simTelemetry.netTimeMs,
                        highlighted = dominant == ServerSubsystem.NET,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_net"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy((6f * scale).dp),
                ) {
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_image", "Image")),
                        valueMs = simTelemetry.imageTimeMs,
                        highlighted = dominant == ServerSubsystem.IMAGE,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_image"),
                    )
                    LagSubsystemTile(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_sub_frame", "Frame")),
                        valueMs = simTelemetry.frameTimeMs,
                        highlighted = false,
                        highlightColor = highlightColor,
                        scale = scale,
                        modifier = Modifier.weight(1f).testTag("world_lag_meter_sub_frame"),
                    )
                }
            }
        }
    }
}

@Composable
private fun LagSubsystemTile(
    label: String,
    valueMs: Float?,
    highlighted: Boolean,
    highlightColor: Color,
    scale: Float,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp
    val labelSmallScaled = MaterialTheme.typography.labelSmall.scaledForHudOverlay(scale, minMetadataDp)
    val valueTextStyle = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .copy(fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal)
        .scaledForHudOverlay(scale, minMetadataDp)
    val valueText = valueMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    val highlightedColors = if (highlighted) {
        AccessibleControlsDefaults.resolveTintedSurfaceColors(
            parentSurface = cs.surfaceContainerLow,
            tintSource = highlightColor,
            blendFraction = 0.14f,
            brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val bgColor = highlightedColors?.containerColor ?: cs.surfaceContainer
    val bottleneckStateLabel = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_bottleneck_state", "Primary lag bottleneck"))
    ThemedTelemetryCard(
        useBadgeShape = true,
        containerColor = bgColor,
        backdropColor = cs.surfaceContainerLow,
        accentColor = if (highlighted) highlightColor else cs.onSurfaceVariant,
        borderColor = highlightedColors?.borderColor,
        showBorder = highlightedColors != null,
        modifier = modifier.semantics(mergeDescendants = true) {
            if (highlighted) {
                stateDescription = bottleneckStateLabel
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = (6f * scale).dp, vertical = (4f * scale).dp),
            verticalArrangement = Arrangement.spacedBy((2f * scale).dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = labelSmallScaled,
                    color = highlightedColors?.textTint ?: cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = valueText,
                    style = valueTextStyle,
                    color = highlightedColors?.textTint ?: cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (highlighted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy((3f * scale).dp),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = highlightedColors?.iconTint ?: highlightColor,
                        modifier = Modifier.size((11f * scale).dp),
                    )
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_bottleneck_badge", "Bottleneck")),
                        style = labelSmallScaled,
                        fontWeight = FontWeight.SemiBold,
                        color = highlightedColors?.textTint ?: cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LagMeterCollapsibleSection(
    title: String,
    subtitle: String?,
    expanded: Boolean,
    onToggle: () -> Unit,
    sectionTag: String,
    headerTag: String,
    scale: Float,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp
    val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
    val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))

    ThemedTelemetryCard(
        containerColor = cs.surfaceContainerLow,
        accentColor = cs.primary,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(sectionTag),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = HUD_MIN_TOUCH_TARGET)
                    .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggle)
                    .linkpointExpandableState(
                        expanded = expanded,
                        expandedStateLabel = expandedStateLabel,
                        collapsedStateLabel = collapsedStateLabel,
                    )
                    .padding(horizontal = (10f * scale).dp, vertical = (6f * scale).dp)
                    .testTag(headerTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = (6f * scale).dp),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium.scaledForHudOverlay(scale, minMetadataDp),
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall
                                .withTelemetryTabularMono()
                                .scaledForHudOverlay(scale, minMetadataDp),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = (10f * scale).dp, end = (10f * scale).dp, bottom = (8f * scale).dp),
                    verticalArrangement = Arrangement.spacedBy((density.listSpacing.value * scale / 2f).dp),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun localizedLagSeverityLabel(severity: LagSeverity): String = when (severity) {
    LagSeverity.NORMAL -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_severity_normal", "Normal"))
    LagSeverity.WARNING -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_severity_warning", "Warning"))
    LagSeverity.CRITICAL -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_severity_critical", "Critical"))
    LagSeverity.UNKNOWN -> stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_severity_unknown", "Unknown"))
}

private fun lagSeverityColor(
    severity: LagSeverity,
    errorColor: Color,
    warnColor: Color,
    okColor: Color,
    mutedColor: Color,
): Color = when (severity) {
    LagSeverity.CRITICAL -> errorColor
    LagSeverity.WARNING -> warnColor
    LagSeverity.NORMAL -> okColor
    LagSeverity.UNKNOWN -> mutedColor
}

fun resolvePipBoyLagGaugeSegments(
    severity: LagSeverity,
    isLive: Boolean,
    segmentCount: Int = 8,
): Int {
    if (!isLive || segmentCount <= 0) return 0
    return when (severity) {
        LagSeverity.NORMAL -> segmentCount
        LagSeverity.WARNING -> (segmentCount / 2).coerceAtLeast(1)
        LagSeverity.CRITICAL -> (segmentCount / 4).coerceAtLeast(1)
        LagSeverity.UNKNOWN -> 0
    }
}

fun resolveCyberpunkLagFillFraction(
    severity: LagSeverity,
    isLive: Boolean,
): Float {
    if (!isLive) return 0f
    return when (severity) {
        LagSeverity.NORMAL -> 1f
        LagSeverity.WARNING -> 0.5f
        LagSeverity.CRITICAL -> 0.25f
        LagSeverity.UNKNOWN -> 0f
    }
}

fun resolveStargateLagChevronActiveIndex(
    severity: LagSeverity,
    isLive: Boolean,
): Int {
    if (!isLive) return 0
    return when (severity) {
        LagSeverity.NORMAL -> 6
        LagSeverity.WARNING -> 3
        LagSeverity.CRITICAL -> 1
        LagSeverity.UNKNOWN -> 0
    }
}

@Composable
private fun localizedSimpleHealthLabel(severity: LagSeverity): String = when (severity) {
    LagSeverity.NORMAL -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_smooth)
    LagSeverity.WARNING -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_moderate)
    LagSeverity.CRITICAL -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_heavy)
    LagSeverity.UNKNOWN -> "—"
}

@Composable
private fun lagMeterAgeLabel(ageMs: Long?): String {
    if (ageMs == null) return stringResource(FeatureWorldToolsR.string.world_lag_meter_age_unknown)
    val sec = (ageMs / 1_000L).coerceAtLeast(0L)
    return when {
        sec < 60L -> stringResource(FeatureWorldToolsR.string.world_lag_meter_age_seconds, sec)
        sec < 3_600L -> stringResource(FeatureWorldToolsR.string.world_lag_meter_age_minutes, sec / 60L)
        sec < 86_400L -> stringResource(FeatureWorldToolsR.string.world_lag_meter_age_hours, sec / 3_600L)
        else -> stringResource(FeatureWorldToolsR.string.world_lag_meter_age_days, sec / 86_400L)
    }
}

@Composable
private fun localizedLagCauseMessage(
    cause: LagCause,
    regionLabel: String,
    ageLabel: String,
    isSimple: Boolean,
): String = when (cause) {
    LagCause.NONE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_status_healthy)

    LagCause.CLIENT_UNMEASURED -> if (isSimple) {
        stringResource(FeatureWorldToolsR.string.world_stats_simple_fps_measuring)
    } else {
        stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_client_unmeasured)
    }

    LagCause.CLIENT_LOADING_ASSETS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_client_loading_assets)

    LagCause.CLIENT_HIGH_VRAM -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_client_high_vram)

    LagCause.CLIENT_LOW_FPS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_client_low_fps)

    LagCause.TELEMETRY_STALE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_telemetry_stale, ageLabel)

    LagCause.TELEMETRY_NO_SAMPLE -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_telemetry_no_sample)

    LagCause.NETWORK_NO_PING -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_network_no_ping)

    LagCause.NETWORK_PACKET_LOSS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_network_packet_loss)

    LagCause.NETWORK_HIGH_PING -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_network_high_ping)

    LagCause.SERVER_NO_DATA -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_no_data)

    LagCause.SERVER_SCRIPTS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_scripts, regionLabel)

    LagCause.SERVER_PHYSICS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_physics, regionLabel)

    LagCause.SERVER_AGENTS -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_agents, regionLabel)

    LagCause.SERVER_NET -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_net, regionLabel)

    LagCause.SERVER_IMAGES -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_images, regionLabel)

    LagCause.SERVER_GENERAL -> stringResource(FeatureWorldToolsR.string.world_lag_meter_cause_server_general, regionLabel)
}
