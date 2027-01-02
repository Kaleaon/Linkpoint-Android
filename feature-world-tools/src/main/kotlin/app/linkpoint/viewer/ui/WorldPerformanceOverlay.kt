package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.MeteredTrafficSubsystem
import app.linkpoint.viewer.net.ThermalHealthLevel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PipBoySegmentedPhosphorGauge
import app.linkpoint.viewer.ui.components.StargateChevronTelemetryAccent
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkFpsRatio
import app.linkpoint.viewer.ui.components.resolvePipBoyFpsGaugeSegments
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.WorldStats
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as ViewerUiComponentsR

/**
 * Resident-facing Mobile Health summary state rendered inside [WorldPerformanceMonitorOverlay].
 * Combines plain-language thermal health, top metered data consumer, hourly burn-rate forecast,
 * and one-tap preset/thermal-coordination actions.
 */
data class MobileHealthOverlayState(
    val thermalHealthLevel: ThermalHealthLevel = ThermalHealthLevel.UNKNOWN,
    val thermalStepDownActive: Boolean = false,
    val effectivePreset: CellularDataSaverPreset = CellularDataSaverPreset.BALANCED,
    val savedPreset: CellularDataSaverPreset = CellularDataSaverPreset.BALANCED,
    val thermalCoordinationEnabled: Boolean = false,
    val topSubsystem: MeteredTrafficSubsystem? = null,
    val topSubsystemBytes: Long = 0L,
    val hourlyForecastMbPerHour: Double? = null,
    val meteredSessionBytes: Long = 0L,
)

/**
 * Expanded live Performance Monitor Overlay displayed on [WorldScreen] when activated from
 * Developer Settings (`host.performanceMonitorEnabled`). All counters come directly from
 * [WorldStats] and [PredictivePreloadTelemetry]; unmeasured values display `"—"`.
 */
@Composable
fun WorldPerformanceMonitorOverlay(
    stats: WorldStats,
    vramBudgetMb: Int,
    preloadTelemetry: PredictivePreloadTelemetry,
    diagnosticHudEnabled: Boolean,
    onDisableOverlay: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    assetTelemetry: AssetPipelineTelemetry? = null,
    streamerStats: TextureStreamerTelemetry? = null,
    networkTelemetry: NetworkTelemetry? = null,
    avatarComplexity: AvatarComplexitySummary? = null,
    simTelemetry: SimTelemetry? = null,
    thermalGovernor: ThermalGovernorTelemetry? = stats.thermalGovernor,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxHeight: Dp = Dp.Unspecified,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.ADVANCED,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    onOpenTextureConsole: (() -> Unit)? = null,
    mobileHealthState: MobileHealthOverlayState? = null,
    onSelectDataSaverPreset: ((CellularDataSaverPreset) -> Unit)? = null,
    onToggleThermalCoordination: ((Boolean) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isAdvanced = telemetryVerbosity == TelemetryVerbosity.ADVANCED
    var assetSectionExpanded by rememberSaveable { mutableStateOf(false) }
    var networkSectionExpanded by rememberSaveable { mutableStateOf(false) }

    val fpsColor = when {
        stats.fps <= 0 -> cs.onSurfaceVariant
        stats.fps >= (stats.targetFps * 0.8f).toInt().coerceAtLeast(24) -> lp.ok
        stats.fps >= 20 -> lp.warn
        else -> cs.error
    }
    val frameTimeText = if (stats.frameTimeMs > 0f && stats.fps > 0) {
        LocaleFormatters.formatMilliseconds(stats.frameTimeMs)
    } else {
        "—"
    }
    val fpsText = if (stats.fps > 0) "${stats.fps}" else "—"
    val hasPacingSamples = stats.frameSampleCount > 0
    val p50Text = if (hasPacingSamples && stats.p50FrameMs > 0f) {
        LocaleFormatters.formatMilliseconds(stats.p50FrameMs)
    } else {
        "—"
    }
    val p95Text = if (hasPacingSamples && stats.p95FrameMs > 0f) {
        LocaleFormatters.formatMilliseconds(stats.p95FrameMs)
    } else {
        "—"
    }
    val p99Text = if (hasPacingSamples && stats.p99FrameMs > 0f) {
        LocaleFormatters.formatMilliseconds(stats.p99FrameMs)
    } else {
        "—"
    }
    val jankText = if (hasPacingSamples) {
        val jankPctText = LocaleFormatters.formatDecimal(stats.jankPercent, decimals = 1)
        "${stats.jankFrames}/${stats.frameSampleCount} ($jankPctText%)"
    } else {
        "—"
    }
    val cpuFrameText = if (stats.cpuFrameMs > 0f) {
        LocaleFormatters.formatMilliseconds(stats.cpuFrameMs)
    } else {
        "—"
    }
    val sourceBadge = stringResource(FeatureWorldToolsR.string.world_world_performance_source_render_loop)
    val hasPhaseSamples = hasPacingSamples ||
        stats.syncPhaseMs > 0f ||
        stats.avatarSkinPhaseMs > 0f ||
        stats.uiPhaseMs > 0f ||
        stats.swapPhaseMs > 0f
    val syncPhaseText = if (hasPhaseSamples) LocaleFormatters.formatMilliseconds(stats.syncPhaseMs) else "—"
    val skinPhaseText = if (hasPhaseSamples) LocaleFormatters.formatMilliseconds(stats.avatarSkinPhaseMs) else "—"
    val uiPhaseText = if (hasPhaseSamples) LocaleFormatters.formatMilliseconds(stats.uiPhaseMs) else "—"
    val swapPhaseText = if (hasPhaseSamples) LocaleFormatters.formatMilliseconds(stats.swapPhaseMs) else "—"
    val hasDrawLoad = hasPacingSamples ||
        stats.drawCalls > 0 ||
        stats.triangleCount > 0 ||
        stats.mainPassDrawCalls > 0 ||
        stats.offscreenDrawCalls > 0
    val drawCallsText = if (hasDrawLoad) LocaleFormatters.formatInteger(stats.drawCalls) else "—"
    val kTrisText = if (hasDrawLoad) LocaleFormatters.formatDecimal(stats.triangleCount / 1000f, decimals = 1) else "—"
    val drawBreakdownSuffix = if (hasDrawLoad) {
        formatDrawLoadBreakdownSuffix(
            mainPassDrawCalls = stats.mainPassDrawCalls,
            mainPassTriangleCount = stats.mainPassTriangleCount,
            offscreenDrawCalls = stats.offscreenDrawCalls,
            offscreenTriangleCount = stats.offscreenTriangleCount,
            drawTelemetryScope = stats.drawTelemetryScope,
        )
    } else {
        ""
    }
    val trackedGpuMb = if (stats.trackedGpuMemoryMb > 0) stats.trackedGpuMemoryMb else stats.vramUsedMb
    val nativePssText = if (stats.nativePssMb >= 0) "${stats.nativePssMb}" else "—"
    val gfxPssText = if (stats.graphicsPssMb >= 0) "${stats.graphicsPssMb}" else "—"
    val totalPssText = if (stats.totalPssMb >= 0) "${stats.totalPssMb}" else "—"
    val effectiveGpuDurationMs = stats.gpuDurationMeanMs ?: stats.gpuFrameMs.takeIf { it > 0f }
    val gpuTimeText = formatGpuTimeText(
        gpuDurationMeanMs = effectiveGpuDurationMs,
        gpuDurationSource = stats.gpuDurationSource,
    )
    val simFpsText = stats.simFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    val timeDilationText = stats.timeDilation?.let { LocaleFormatters.formatDecimal(it, decimals = 2) } ?: "—"
    val pingText = stats.pingRttMs?.let { "${it}ms" } ?: "—"
    val effectiveLossRatio = networkTelemetry?.takeIf { it.hasUdpActivity }?.windowPacketLossRatio ?: stats.packetLossRatio
    val lossText = effectiveLossRatio?.let { "${LocaleFormatters.formatDecimal(it * 100f, decimals = 1)}%" } ?: "—"
    val eqLatencyText = stats.eventQueueLatencyMs?.let { "${it}ms" } ?: "—"
    val j2kDecodeText = stats.j2kMeanDecodeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    val effectiveTextureCacheHitRate = assetTelemetry?.textures?.overallCacheHitRate ?: stats.textureCacheHitRate
    val cacheHitText = effectiveTextureCacheHitRate?.let { "${LocaleFormatters.formatDecimal(it * 100f, decimals = 0)}%" } ?: "—"
    val budgetTierText = thermalGovernor?.budgetTier ?: stats.budgetTier ?: "—"
    val thermalPressureText = thermalGovernor?.thermalPressure ?: stats.thermalPressure ?: "—"
    val thermalHeadroomText = thermalGovernor?.let { gov ->
        gov.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }?.let {
            "${gov.thermalHeadroomTier} ${LocaleFormatters.formatDecimal(it, decimals = 2)}"
        } ?: gov.thermalHeadroomTier
    } ?: stats.thermalHeadroom?.takeIf { it.isFinite() && it >= 0f }
        ?.let { hr ->
            val formatted = LocaleFormatters.formatDecimal(hr, decimals = 2)
            stats.thermalHeadroomTier?.let { tier -> "$tier $formatted" } ?: formatted
        }
        ?: stats.thermalHeadroomTier
        ?: "—"
    val gameModeText = thermalGovernor?.androidGameMode ?: stats.androidGameMode ?: "—"
    val syncLabel = when {
        stats.batterySaverActive -> "Eco ${stats.maxRenderScalePercent}%"
        stats.vsyncStatus.isNotBlank() -> "${stats.vsyncStatus} (${stats.maxRenderScalePercent}%)"
        else -> "${stats.maxRenderScalePercent}%"
    }
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val maxWidthCeiling = computePerfOverlayMaxWidthCeiling(clampedScale)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val effectiveMaxWidth = maxWidth.coerceIn(HUD_PERF_OVERLAY_MIN_WIDTH, maxWidthCeiling)
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val isStargate = pack.navChrome == NavChrome.STARGATE_COMMAND
    val isPipBoy = pack.navChrome == NavChrome.PIP_BOY
    val isCyberpunk = pack.navChrome == NavChrome.CYBERPUNK
    val isArtDeco = pack.navChrome == NavChrome.LEFT_RAIL
    val stargateColors = if (isStargate) {
        stargateTacticalColors(
            colorScheme = cs,
            accentColor = fpsColor,
            surfaceBackground = look.viewportOverlaySurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val pipBoyColors = remember(isPipBoy, cs, fpsColor, look.viewportOverlaySurface, look.highContrast) {
        if (isPipBoy) {
            pipBoyTelemetryColors(
                colorScheme = cs,
                accentColor = fpsColor,
                surfaceBackground = look.viewportOverlaySurface,
                highContrast = look.highContrast,
            )
        } else {
            null
        }
    }
    val cyberpunkColors = if (isCyberpunk) {
        cyberpunkTacticalColors(
            colorScheme = cs,
            accentColor = fpsColor,
            surfaceBackground = look.viewportOverlaySurface,
            highContrast = look.highContrast,
        )
    } else {
        null
    }
    val minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp
    val headerTextStyle = MaterialTheme.typography.labelMedium
        .withTelemetryTabularMono()
        .copy(fontWeight = FontWeight.Bold)
        .scaledForHudOverlay(clampedScale, minMetadataDp)
    val bodyTextStyle = MaterialTheme.typography.labelSmall
        .withTelemetryTabularMono()
        .scaledForHudOverlay(clampedScale, minMetadataDp)
    val isCompactBudget = isCompactHudOverlayHeightBudget(maxHeight)
    val horizontalPad = (10f * clampedScale).dp
    val verticalPad = if (isCompactBudget) 2.dp else (6f * clampedScale).dp
    val rowSpacing = if (isCompactBudget) 2.dp else (3f * clampedScale).dp
    val headerGap = (6f * clampedScale).dp
    val speedIconSize = (16f * clampedScale).dp
    val topStripHeight = look.toolPanelChrome.topStripHeight
    val heightCapModifier = if (maxHeight != Dp.Unspecified) {
        Modifier.heightIn(max = (maxHeight - topStripHeight).coerceAtLeast(HUD_MIN_TOUCH_TARGET))
    } else {
        Modifier
    }

    ThemedHudSurface(
        modifier = modifier
            .widthIn(min = HUD_PERF_OVERLAY_MIN_WIDTH, max = effectiveMaxWidth)
            .testTag("world_performance_monitor_overlay"),
        accentColor = fpsColor,
        showTopStrip = true,
        paneTitle = stringResource(ViewerResourceBridge.stringResByName("shell_dev_perf_overlay_title", "Performance Monitor Overlay")),
        onDismissRequest = onDisableOverlay,
    ) {
        Column(
            modifier = Modifier
                .then(heightCapModifier)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = horizontalPad, vertical = verticalPad),
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            if (isStargate) {
                val activeChevron = when {
                    stats.fps <= 0 -> 0
                    stats.fps >= (stats.targetFps * 0.8f).toInt().coerceAtLeast(24) -> 6
                    stats.fps >= 20 -> 3
                    else -> 1
                }
                StargateChevronTelemetryAccent(
                    activeIndex = activeChevron,
                    accentColor = fpsColor,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .testTag("world_perf_overlay_stargate_chevron_accent"),
                )
            } else if (isPipBoy) {
                PipBoySegmentedPhosphorGauge(
                    filledSegments = resolvePipBoyFpsGaugeSegments(
                        fps = stats.fps,
                        targetFps = stats.targetFps,
                    ),
                    accentColor = fpsColor,
                    surfaceBackground = look.viewportOverlaySurface,
                    segmentTestTagPrefix = "world_perf_overlay_pipboy_fps_segment",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((4f * clampedScale).dp)
                        .testTag("world_perf_overlay_pipboy_fps_gauge"),
                )
            } else if (isCyberpunk) {
                CyberpunkTelemetryHeaderRule(
                    fillFraction = resolveCyberpunkFpsRatio(
                        fps = stats.fps,
                        targetFps = stats.targetFps,
                    ),
                    accentColor = fpsColor,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height((4f * clampedScale).dp)
                        .testTag("world_perf_overlay_cyberpunk_telemetry_rule"),
                )
            } else if (isArtDeco) {
                ArtDecoRuleHeaderDivider(
                    metallic = lp.metallic,
                    fallbackAccent = fpsColor,
                    showSteppedTicks = !isCompactBudget,
                    surfaceBackground = look.viewportOverlaySurface,
                    modifier = Modifier.testTag("world_perf_overlay_art_deco_header_rule"),
                )
            }
            val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
            val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(headerGap),
            ) {
                val headerContentModifier = if (onToggleExpanded != null) {
                    Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = HUD_MIN_TOUCH_TARGET)
                        .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggleExpanded)
                        .linkpointExpandableState(
                            expanded = expanded,
                            expandedStateLabel = expandedStateLabel,
                            collapsedStateLabel = collapsedStateLabel,
                        )
                        .testTag("world_perf_overlay_header_toggle")
                } else {
                    Modifier.weight(1f)
                }
                Row(
                    modifier = headerContentModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(headerGap),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.PerformanceFps,
                        contentDescription = null,
                        tint = fpsColor,
                        modifier = Modifier.size(speedIconSize),
                    )
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_world_performance_perf_fps", "PERF [%1\$s] · %2\$s/%3\$s FPS · %4\$s"), stats.engineLabel, fpsText, stats.targetFps, frameTimeText),
                        style = headerTextStyle,
                        color = fpsColor,
                        maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    if (onToggleExpanded != null) {
                        Icon(
                            imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onDisableOverlay,
                    modifier = Modifier
                        .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                        .testTag("world_perf_overlay_close_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_perf_overlay_hide_cd),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (expanded) {
                if (isArtDeco) {
                    ArtDecoRuleHeaderDivider(
                        metallic = lp.metallic,
                        fallbackAccent = fpsColor,
                        showSteppedTicks = true,
                        surfaceBackground = look.viewportOverlaySurface,
                        modifier = Modifier.testTag("world_perf_overlay_art_deco_divider"),
                    )
                } else {
                    ThemedHorizontalDivider(
                        style = ThemedDividerStyle.SUBTLE,
                        color = stargateColors?.divider ?: pipBoyColors?.border ?: cyberpunkColors?.divider ?: Color.Unspecified,
                    )
                }

                if (mobileHealthState != null) {
                    PerfOverlayMobileHealthCard(
                        state = mobileHealthState,
                        bodyTextStyle = bodyTextStyle,
                        rowSpacing = rowSpacing,
                        onSelectDataSaverPreset = onSelectDataSaverPreset,
                        onToggleThermalCoordination = onToggleThermalCoordination,
                    )
                    ThemedHorizontalDivider(
                        style = ThemedDividerStyle.SUBTLE,
                        color = stargateColors?.divider ?: pipBoyColors?.border ?: cyberpunkColors?.divider ?: Color.Unspecified,
                    )
                }

                Text(
                    text = stringResource(
                        ViewerResourceBridge.stringResByName("world_world_performance_pacing_percentiles_jank", "P50/95/99: %1\$s/%2\$s/%3\$s · Jank: %4\$s"),
                        p50Text,
                        p95Text,
                        p99Text,
                        jankText,
                    ),
                    style = bodyTextStyle,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("world_perf_overlay_pacing_row"),
                )
                Text(
                    text = stringResource(
                        ViewerResourceBridge.stringResByName("world_world_performance_cpu_gpu_ui_source", "CPU: %1\$s · GPU: %2\$s [%3\$s]"),
                        cpuFrameText,
                        gpuTimeText,
                        sourceBadge,
                    ),
                    style = bodyTextStyle,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("world_perf_overlay_cpu_gpu_row"),
                )
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.world_world_performance_gpu_sim_net_j2k,
                        simFpsText,
                        timeDilationText,
                        pingText,
                        lossText,
                        eqLatencyText,
                        j2kDecodeText,
                        cacheHitText,
                    ),
                    style = bodyTextStyle,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("world_perf_overlay_gpu_sim_net_j2k_row"),
                )
                if (isAdvanced) {
                    Text(
                        text = stringResource(
                            ViewerResourceBridge.stringResByName("world_world_performance_phases_sync_skin_ui_swap", "Phases: sync %1\$s · skin %2\$s · ui %3\$s · swap %4\$s"),
                            syncPhaseText,
                            skinPhaseText,
                            uiPhaseText,
                            swapPhaseText,
                        ),
                        style = bodyTextStyle,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("world_perf_overlay_phases_row"),
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_world_performance_draw_calls_ktris,
                            drawCallsText,
                            kTrisText,
                        ) + drawBreakdownSuffix,
                        style = bodyTextStyle,
                        color = cs.onSurface,
                        modifier = Modifier.testTag("world_perf_overlay_draw_load_row"),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_world_performance_scene_drawn_culled_lights_water, stats.drawn, stats.objectsInRegion, stats.culled, stats.lights, stats.waterPrims),
                        style = bodyTextStyle,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_world_performance_avatars_att_gpu_skin_jelly, stats.avatars, stats.attachments, stats.gpuSkinned, stats.jellyDolls),
                        style = bodyTextStyle,
                        color = cs.onSurface,
                    )
                    val onLabel = stringResource(ViewerResourceBridge.stringResByName("world_always_run_state_on", "On"))
                    val offLabel = stringResource(ViewerResourceBridge.stringResByName("settings_cellular_data_saver_mode_off", "Off"))
                    val gpuOverloadText = (thermalGovernor?.gpuOverloaded ?: stats.gpuOverloaded)
                        ?.let { if (it) onLabel else offLabel } ?: "—"
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_perf_overlay_thermal,
                            budgetTierText,
                            thermalPressureText,
                            thermalHeadroomText,
                            gameModeText,
                            gpuOverloadText,
                        ),
                        style = bodyTextStyle,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("world_perf_overlay_thermal_row"),
                    )
                    WorldPerformanceMemoryAndVramRows(
                        trackedGpuMb = trackedGpuMb,
                        vramBudgetMb = vramBudgetMb,
                        stats = stats,
                        nativePssText = nativePssText,
                        gfxPssText = gfxPssText,
                        totalPssText = totalPssText,
                        syncLabel = syncLabel,
                        onLabel = onLabel,
                        offLabel = offLabel,
                        bodyTextStyle = bodyTextStyle,
                        textColor = cs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_world_performance_queue_m_t_fail_ptcl,
                            stats.meshesPending,
                            stats.texturesPending,
                            stats.meshesFailed,
                            stats.particles,
                            preloadTelemetry.totalMipsDecoded,
                            preloadTelemetry.totalMipsUpgraded,
                            if (diagnosticHudEnabled) onLabel else offLabel,
                        ),
                        style = bodyTextStyle,
                        color = cs.onSurfaceVariant,
                    )

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    PerfOverlaySectionToggle(
                        title = stringResource(FeatureWorldToolsR.string.world_perf_overlay_section_asset_pipeline),
                        expanded = assetSectionExpanded,
                        onToggle = { assetSectionExpanded = !assetSectionExpanded },
                        testTag = "world_perf_overlay_asset_toggle",
                        textStyle = bodyTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    )
                    if (assetSectionExpanded) {
                        PerfOverlayAssetSection(
                            assetTelemetry = assetTelemetry,
                            streamerStats = streamerStats,
                            gpuTextureEvictions = stats.gpuTextureEvictions,
                            gpuTextureEvictedBytes = stats.gpuTextureEvictedBytes,
                            j2kDecodeMegapixelsPerSec = stats.j2kDecodeMegapixelsPerSec,
                            j2kDecodeMegabytesPerSec = stats.j2kDecodeMegabytesPerSec,
                            pboStagingBytes = stats.pboStagingBytes,
                            pboUploadCount = stats.pboUploadCount,
                            pboCpuFallbackCount = stats.pboCpuFallbackCount,
                            bodyTextStyle = bodyTextStyle,
                            rowSpacing = (2f * clampedScale).dp,
                            onOpenTextureConsole = onOpenTextureConsole,
                        )
                    }

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    PerfOverlaySectionToggle(
                        title = stringResource(FeatureWorldToolsR.string.world_perf_overlay_section_network_sim),
                        expanded = networkSectionExpanded,
                        onToggle = { networkSectionExpanded = !networkSectionExpanded },
                        testTag = "world_perf_overlay_network_toggle",
                        textStyle = bodyTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    )
                    if (networkSectionExpanded) {
                        PerfOverlayNetworkSection(
                            networkTelemetry = networkTelemetry,
                            assetTelemetry = assetTelemetry,
                            simTelemetry = simTelemetry,
                            bodyTextStyle = bodyTextStyle,
                            rowSpacing = (2f * clampedScale).dp,
                        )
                    }
                }
                val hasArc = avatarComplexity != null && avatarComplexity.hasAnyData
                val totalArcText = if (hasArc) LocaleFormatters.formatInteger(avatarComplexity.totalNearbyArc.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) else "—"
                val selfArcText = avatarComplexity?.selfArc?.let { LocaleFormatters.formatInteger(it) } ?: "—"
                val overLimitText = if (hasArc) LocaleFormatters.formatInteger(avatarComplexity.overLimitCount) else "—"
                val arcJellyText = if (hasArc) LocaleFormatters.formatInteger(avatarComplexity.jellyDollCount) else "—"
                val arcLimitText = if (hasArc) {
                    if (avatarComplexity.maxComplexityLimit > 0) {
                        LocaleFormatters.formatInteger(avatarComplexity.maxComplexityLimit)
                    } else {
                        "∞"
                    }
                } else {
                    "—"
                }
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.world_perf_overlay_arc_summary,
                        totalArcText,
                        selfArcText,
                        overLimitText,
                        arcJellyText,
                        arcLimitText,
                    ),
                    style = bodyTextStyle,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("world_perf_overlay_arc_row"),
                )
                if (isAdvanced && hasArc && avatarComplexity.topHeaviestAvatars.isNotEmpty()) {
                    val topArcText = avatarComplexity.topHeaviestAvatars.joinToString(", ") { entry ->
                        val scoreStr = LocaleFormatters.formatInteger(entry.score)
                        val jellySuffix = if (entry.isJellyDoll) "(J)" else ""
                        val trisStr = LocaleFormatters.formatDecimal(entry.triangleEstimate / 1000f, decimals = 1)
                        "$scoreStr$jellySuffix (${entry.attachmentCount}att/${trisStr}k)"
                    }
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_perf_overlay_arc_top,
                            topArcText,
                        ),
                        style = bodyTextStyle,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("world_perf_overlay_arc_top_row"),
                    )
                }
            }
        }
    }
}

@Composable
private fun PerfOverlaySectionToggle(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    textStyle: TextStyle,
) {
    val cs = MaterialTheme.colorScheme
    val stateText = stringResource(
        if (expanded) {
            FeatureWorldToolsR.string.world_perf_overlay_section_expanded
        } else {
            FeatureWorldToolsR.string.world_perf_overlay_section_collapsed
        },
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = HUD_MIN_TOUCH_TARGET)
            .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggle)
            .semantics(mergeDescendants = true) {
                stateDescription = stateText
            }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = title,
            style = textStyle,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PerfOverlayAssetSection(
    assetTelemetry: AssetPipelineTelemetry?,
    streamerStats: TextureStreamerTelemetry?,
    gpuTextureEvictions: Long = 0L,
    gpuTextureEvictedBytes: Long = 0L,
    j2kDecodeMegapixelsPerSec: Float? = null,
    j2kDecodeMegabytesPerSec: Float? = null,
    pboStagingBytes: Long = 0L,
    pboUploadCount: Long = 0L,
    pboCpuFallbackCount: Long = 0L,
    bodyTextStyle: TextStyle,
    rowSpacing: Dp,
    onOpenTextureConsole: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val texDecodeText = formatDecodeSummary(assetTelemetry?.textures)
    val meshDecodeText = formatDecodeSummary(assetTelemetry?.meshes)
    val matDecodeText = formatDecodeSummary(assetTelemetry?.materials)
    val sculptDecodeText = formatDecodeSummary(assetTelemetry?.sculpts)
    val hasEvictions = gpuTextureEvictions > 0L || gpuTextureEvictedBytes > 0L
    val evictCountText = if (hasEvictions) LocaleFormatters.formatInteger(gpuTextureEvictions) else "—"
    val evictMbText = if (hasEvictions) {
        LocaleFormatters.formatDecimal(gpuTextureEvictedBytes / (1024f * 1024f), decimals = 1)
    } else {
        "—"
    }
    val texHttpText = formatHttpFetchSummary(assetTelemetry?.textures)
    val meshHttpText = formatHttpFetchSummary(assetTelemetry?.meshes)
    val matHttpText = formatHttpFetchSummary(assetTelemetry?.materials)
    val sculptHttpText = formatHttpFetchSummary(assetTelemetry?.sculpts)
    val hasCacheStats = assetTelemetry != null && assetTelemetry.hasAnyActivity
    val ramHitText = assetTelemetry?.ramHitRate?.let { "${LocaleFormatters.formatDecimal(it * 100f, decimals = 0)}%" } ?: "—"
    val diskHitText = assetTelemetry?.diskHitRate?.let { "${LocaleFormatters.formatDecimal(it * 100f, decimals = 0)}%" } ?: "—"
    val missText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalMisses) else "—"
    val coalescedText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalCoalescedJoins) else "—"
    val errText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpErrors) else "—"
    val err429Text = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpErrors429) else "—"
    val err5xxText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpErrors5xx) else "—"
    val err4xxText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpErrors4xx) else "—"
    val errTimeoutText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpTimeouts) else "—"
    val errRetryText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalHttpRetries) else "—"
    val activeHttpText = if (hasCacheStats) LocaleFormatters.formatInteger(assetTelemetry.totalActiveHttp) else "—"
    val qText = streamerStats?.let { LocaleFormatters.formatInteger(it.queuedCount) } ?: "—"
    val actText = streamerStats?.let { LocaleFormatters.formatInteger(it.activeCount) } ?: "—"
    val gpuCountText = streamerStats?.let { LocaleFormatters.formatInteger(it.readyForGpuCount) } ?: "—"
    val gpuMbText = streamerStats?.let { LocaleFormatters.formatDecimal(it.readyForGpuBytes / (1024f * 1024f), decimals = 1) } ?: "—"
    val failText = streamerStats?.let { LocaleFormatters.formatInteger(it.failedStreams) } ?: "—"
    val j2kMpxText = j2kDecodeMegapixelsPerSec?.takeIf { it.isFinite() && it >= 0f }
        ?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    val j2kMbText = j2kDecodeMegabytesPerSec?.takeIf { it.isFinite() && it >= 0f }
        ?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    val httpErrRateText = if (hasCacheStats) {
        assetTelemetry.windowHttpErrorRate
            .takeIf { it.isFinite() }
            ?.coerceIn(0f, 1f)
            ?.let { "${LocaleFormatters.formatDecimal(it * 100f, decimals = 1)}%" }
            ?: "—"
    } else {
        "—"
    }
    val clampedPboStagingBytes = pboStagingBytes.coerceAtLeast(0L)
    val clampedPboUploadCount = pboUploadCount.coerceAtLeast(0L)
    val clampedPboCpuFallbackCount = pboCpuFallbackCount.coerceAtLeast(0L)
    val hasPboActivity = clampedPboStagingBytes > 0L || clampedPboUploadCount > 0L || clampedPboCpuFallbackCount > 0L
    val pboStagingMbText = if (hasPboActivity) {
        LocaleFormatters.formatDecimal(clampedPboStagingBytes / (1024f * 1024f), decimals = 2)
    } else {
        "—"
    }
    val pboUploadsText = if (hasPboActivity) LocaleFormatters.formatInteger(clampedPboUploadCount) else "—"
    val pboFallbacksText = if (hasPboActivity) LocaleFormatters.formatInteger(clampedPboCpuFallbackCount) else "—"

    Column(
        modifier = Modifier.testTag("world_perf_overlay_asset_section"),
        verticalArrangement = Arrangement.spacedBy(rowSpacing),
    ) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_decode,
                texDecodeText,
                meshDecodeText,
                matDecodeText,
            ),
            style = bodyTextStyle,
            color = cs.onSurface,
            modifier = Modifier.testTag("world_perf_overlay_asset_decode_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_sculpt_evictions,
                sculptDecodeText,
                evictCountText,
                evictMbText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_evictions_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_http,
                texHttpText,
                meshHttpText,
                matHttpText,
                sculptHttpText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_http_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_cache,
                ramHitText,
                diskHitText,
                missText,
                coalescedText,
                errText,
                activeHttpText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_cache_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_streamer,
                qText,
                actText,
                gpuCountText,
                gpuMbText,
                failText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_streamer_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_asset_rates,
                j2kMpxText,
                j2kMbText,
                httpErrRateText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_rates_row"),
        )
        Text(
            text = stringResource(
                ViewerResourceBridge.stringResByName("world_perf_overlay_asset_http_errors", "HTTP errs: 429 %1\$s · 5xx %2\$s · 4xx %3\$s · timeout %4\$s · retry %5\$s"),
                err429Text,
                err5xxText,
                err4xxText,
                errTimeoutText,
                errRetryText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_http_errors_row"),
        )
        Text(
            text = stringResource(
                ViewerResourceBridge.stringResByName("world_perf_overlay_asset_pbo", "PBO: %1\$s MB · %2\$s up · %3\$s CPU fallback"),
                pboStagingMbText,
                pboUploadsText,
                pboFallbacksText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_asset_pbo_row"),
        )
        if (onOpenTextureConsole != null) {
            val openConsoleCd = stringResource(FeatureWorldToolsR.string.world_perf_overlay_open_texture_console_cd)
            ThemedClickableSurface(
                onClick = onOpenTextureConsole,
                shape = LocalLinkpointLook.current.tileShape,
                color = cs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics(mergeDescendants = true) { contentDescription = openConsoleCd }
                    .testTag("world_perf_overlay_open_texture_console_button"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Texture,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_perf_overlay_open_texture_console),
                        style = bodyTextStyle.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PerfOverlayNetworkSection(
    networkTelemetry: NetworkTelemetry?,
    assetTelemetry: AssetPipelineTelemetry?,
    simTelemetry: SimTelemetry?,
    bodyTextStyle: TextStyle,
    rowSpacing: Dp,
) {
    val cs = MaterialTheme.colorScheme
    val hasUdp = networkTelemetry != null && networkTelemetry.hasUdpActivity
    val inKbpsText = if (hasUdp) LocaleFormatters.formatDecimal(networkTelemetry.udpInKbps, decimals = 1) else "—"
    val outKbpsText = if (hasUdp) LocaleFormatters.formatDecimal(networkTelemetry.udpOutKbps, decimals = 1) else "—"
    val hasHttpAssets = assetTelemetry != null && assetTelemetry.hasHttpBandwidthActivity
    val httpInKbpsText = if (hasHttpAssets) LocaleFormatters.formatDecimal(assetTelemetry.totalHttpInKbps, decimals = 1) else "—"
    val httpTotalMbText = if (hasHttpAssets) {
        LocaleFormatters.formatDecimal(assetTelemetry.totalHttpBytesIn / (1024f * 1024f), decimals = 2)
    } else {
        "—"
    }
    val lossText = if (hasUdp) "${LocaleFormatters.formatDecimal(networkTelemetry.windowPacketLossRatio * 100f, decimals = 1)}%" else "—"
    val resendRateText = if (hasUdp) "${LocaleFormatters.formatDecimal(networkTelemetry.windowResendRate.coerceIn(0f, 1f) * 100f, decimals = 1)}%" else "—"
    val resentText = if (hasUdp) LocaleFormatters.formatInteger(networkTelemetry.packetsResent.toInt()) else "—"
    val lostText = if (hasUdp) LocaleFormatters.formatInteger(networkTelemetry.packetsLost.toInt()) else "—"
    val pingMs = networkTelemetry?.pingRttMs ?: simTelemetry?.pingRttMs
    val pingText = pingMs?.let { LocaleFormatters.formatMilliseconds(it.toFloat()) } ?: "—"
    val hasEq = networkTelemetry != null && networkTelemetry.hasEventQueueSamples
    val eqLastText = if (hasEq) {
        networkTelemetry.eventQueueLastPollMs?.let { LocaleFormatters.formatMilliseconds(it.toFloat()) } ?: "—"
    } else {
        "—"
    }
    val eqAvgText = if (hasEq) {
        networkTelemetry.eventQueueAvgPollMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val eqMaxText = if (hasEq) {
        networkTelemetry.eventQueueMaxPollMs?.let { LocaleFormatters.formatMilliseconds(it.toFloat()) } ?: "—"
    } else {
        "—"
    }
    val hasSim = simTelemetry != null && simTelemetry.hasLiveSample
    val simFpsText = if (hasSim) {
        simTelemetry.simFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    } else {
        "—"
    }
    val tdText = if (hasSim) {
        simTelemetry.timeDilation?.let { LocaleFormatters.formatDecimal(it, decimals = 2) } ?: "—"
    } else {
        "—"
    }
    val physText = if (hasSim) {
        simTelemetry.physicsFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    } else {
        "—"
    }
    val agentsText = if (hasSim) {
        simTelemetry.activeAgents?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    } else {
        "—"
    }
    val scriptsText = if (hasSim) {
        simTelemetry.activeScripts?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    } else {
        "—"
    }
    val eqIdleText = if (networkTelemetry != null && (hasEq || networkTelemetry.eventQueueIdleTimeouts > 0L)) {
        LocaleFormatters.formatInteger(networkTelemetry.eventQueueIdleTimeouts.toInt())
    } else {
        "—"
    }
    val simFrameMsText = if (hasSim) {
        simTelemetry.frameTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simNetMsText = if (hasSim) {
        simTelemetry.netTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simPhysicsMsText = if (hasSim) {
        simTelemetry.physicsTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simScriptsMsText = if (hasSim) {
        simTelemetry.scriptsTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simAgentMsText = if (hasSim) {
        simTelemetry.agentTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simImageMsText = if (hasSim) {
        simTelemetry.imageTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simObjectsText = if (hasSim) {
        simTelemetry.simObjects?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    } else {
        "—"
    }
    val simActiveObjectsText = if (hasSim) {
        simTelemetry.activeObjects?.let { LocaleFormatters.formatInteger(it) } ?: "—"
    } else {
        "—"
    }
    val simSpareMsText = if (hasSim) {
        simTelemetry.spareTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simSleepMsText = if (hasSim) {
        simTelemetry.sleepTimeMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: "—"
    } else {
        "—"
    }
    val simScriptIpsText = if (hasSim) {
        simTelemetry.scriptIps?.let { LocaleFormatters.formatInteger(it.roundToInt()) } ?: "—"
    } else {
        "—"
    }
    val simInPpsText = if (hasSim) {
        simTelemetry.inPps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    } else {
        "—"
    }
    val simOutPpsText = if (hasSim) {
        simTelemetry.outPps?.let { LocaleFormatters.formatDecimal(it, decimals = 1) } ?: "—"
    } else {
        "—"
    }

    Column(
        modifier = Modifier.testTag("world_perf_overlay_network_section"),
        verticalArrangement = Arrangement.spacedBy(rowSpacing),
    ) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_udp,
                inKbpsText,
                outKbpsText,
                lossText,
                resentText,
                lostText,
            ),
            style = bodyTextStyle,
            color = cs.onSurface,
            modifier = Modifier.testTag("world_perf_overlay_network_udp_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_eq,
                pingText,
                eqLastText,
                eqAvgText,
                eqMaxText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_eq_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_http,
                httpInKbpsText,
                httpTotalMbText,
            ),
            style = bodyTextStyle,
            color = cs.onSurface,
            modifier = Modifier.testTag("world_perf_overlay_network_http_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_resend_rate,
                resendRateText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_resend_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_eq_idle,
                eqIdleText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_eq_idle_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_sim,
                simFpsText,
                tdText,
                physText,
                agentsText,
                scriptsText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_sim_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_sim_times,
                simFrameMsText,
                simNetMsText,
                simPhysicsMsText,
                simScriptsMsText,
                simAgentMsText,
                simImageMsText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_sim_times_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_sim_objects,
                simObjectsText,
                simActiveObjectsText,
                simSpareMsText,
                simSleepMsText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_sim_objects_row"),
        )
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_perf_overlay_network_sim_rates,
                simScriptIpsText,
                simInPpsText,
                simOutPpsText,
            ),
            style = bodyTextStyle,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_perf_overlay_network_sim_rates_row"),
        )
    }
}

fun formatGpuFrameText(
    gpuFrameMs: Float,
    gpuDurationSource: String?,
): String = if (gpuFrameMs > 0f) {
    formatGpuTimeText(
        gpuDurationMeanMs = gpuFrameMs,
        gpuDurationSource = gpuDurationSource,
    )
} else {
    "—"
}

fun formatGpuTimeText(
    gpuDurationMeanMs: Float?,
    gpuDurationSource: String?,
): String {
    val formattedMs = gpuDurationMeanMs?.let { LocaleFormatters.formatMilliseconds(it) } ?: return "—"
    val qualifier = when (gpuDurationSource) {
        FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME -> " (wall)"
        FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK -> " (swap wall)"
        FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED -> " (GL)"
        else -> ""
    }
    return "$formattedMs$qualifier"
}

fun formatDrawTelemetryScopeLabel(drawTelemetryScope: String?): String? = when (drawTelemetryScope?.trim()) {
    null, "" -> null
    FramePerformanceTelemetry.DRAW_SCOPE_CULLED_EXACT -> "exact"
    FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE -> "cpu est"
    else -> drawTelemetryScope.trim()
}

fun formatDrawLoadBreakdownSuffix(
    mainPassDrawCalls: Int,
    mainPassTriangleCount: Int,
    offscreenDrawCalls: Int,
    offscreenTriangleCount: Int,
    drawTelemetryScope: String?,
): String {
    val safeOffscreenCalls = offscreenDrawCalls.coerceAtLeast(0)
    val safeOffscreenTris = offscreenTriangleCount.coerceAtLeast(0)
    val scopeLabel = formatDrawTelemetryScopeLabel(drawTelemetryScope)
    if (safeOffscreenCalls == 0 && safeOffscreenTris == 0 && scopeLabel == null) {
        return ""
    }
    val mainCallsText = LocaleFormatters.formatInteger(mainPassDrawCalls.coerceAtLeast(0))
    val mainKTrisText = LocaleFormatters.formatDecimal(mainPassTriangleCount.coerceAtLeast(0) / 1000f, decimals = 1)
    val offCallsText = LocaleFormatters.formatInteger(safeOffscreenCalls)
    val offKTrisText = LocaleFormatters.formatDecimal(safeOffscreenTris / 1000f, decimals = 1)
    val scopeSuffix = scopeLabel?.let { " [$it]" }.orEmpty()
    return " (M:$mainCallsText/${mainKTrisText}K · O:$offCallsText/${offKTrisText}K)$scopeSuffix"
}

fun formatDecodeSummary(fetcher: AssetFetcherTelemetry?): String {
    if (fetcher == null) return "—"
    return formatLatencySummary(
        count = fetcher.decodeCount,
        avgMs = fetcher.decodeAvgMs,
        p50Ms = fetcher.decodeP50Ms,
        p95Ms = fetcher.decodeP95Ms,
    )
}

fun formatHttpFetchSummary(fetcher: AssetFetcherTelemetry?): String {
    if (fetcher == null) return "—"
    return formatLatencySummary(
        count = fetcher.httpFetchCount,
        avgMs = fetcher.httpFetchAvgMs,
        p50Ms = fetcher.httpFetchP50Ms,
        p95Ms = fetcher.httpFetchP95Ms,
    )
}

private fun formatLatencySummary(
    count: Long,
    avgMs: Float,
    p50Ms: Float,
    p95Ms: Float,
): String {
    if (count <= 0L || !avgMs.isFinite()) return "—"
    val avgText = LocaleFormatters.formatMilliseconds(avgMs)
    val p50Text = p50Ms.takeIf { it.isFinite() && it > 0f }
        ?.let { "p50 ${LocaleFormatters.formatDecimal(it, decimals = 1)}" }
    val p95Text = p95Ms.takeIf { it.isFinite() && it > 0f }
        ?.let { "p95 ${LocaleFormatters.formatDecimal(it, decimals = 1)}" }
    val percentiles = listOfNotNull(p50Text, p95Text)
    return if (percentiles.isEmpty()) {
        avgText
    } else {
        "$avgText (${percentiles.joinToString("/")})"
    }
}

@Composable
private fun PerfOverlayMobileHealthCard(
    state: MobileHealthOverlayState,
    bodyTextStyle: TextStyle,
    rowSpacing: Dp,
    onSelectDataSaverPreset: ((CellularDataSaverPreset) -> Unit)?,
    onToggleThermalCoordination: ((Boolean) -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val thermalLabel = when (state.thermalHealthLevel) {
        ThermalHealthLevel.COOL -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_cool)
        ThermalHealthLevel.WARM -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_warm)
        ThermalHealthLevel.HOT -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_hot)
        ThermalHealthLevel.CRITICAL -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_critical)
        ThermalHealthLevel.UNKNOWN -> "—"
    }
    val topSubsystemLabel = when (state.topSubsystem) {
        MeteredTrafficSubsystem.TEXTURES -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_textures)
        MeteredTrafficSubsystem.MESHES -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_meshes)
        MeteredTrafficSubsystem.MATERIALS -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_materials)
        MeteredTrafficSubsystem.SCULPTS -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_sculpts)
        MeteredTrafficSubsystem.UDP -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_udp)
        MeteredTrafficSubsystem.PARCEL_AUDIO -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_parcel_audio)
        MeteredTrafficSubsystem.VOICE -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_voice)
        MeteredTrafficSubsystem.OTHER -> stringResource(ViewerUiComponentsR.string.settings_cellular_data_saver_breakdown_other)
        null -> "—"
    }
    val dataRateText = when {
        state.hourlyForecastMbPerHour != null -> stringResource(
            ViewerUiComponentsR.string.settings_cellular_data_saver_forecast_rate_mb_hr,
            LocaleFormatters.formatDecimal(state.hourlyForecastMbPerHour, decimals = 1),
        )

        state.meteredSessionBytes > 0L -> stringResource(
            ViewerUiComponentsR.string.settings_cellular_data_saver_usage_label,
            LocaleFormatters.formatDecimal(
                CellularDataSaverPolicy.bytesToMegabytes(state.meteredSessionBytes),
                decimals = 1,
            ),
        )

        else -> "—"
    }
    val effectivePresetShortLabel = mobileHealthPresetLabel(state.effectivePreset)

    ThemedSurface(
        containerColor = cs.surfaceVariant,
        shape = look.tileShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("world_perf_overlay_mobile_health_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val thermalColor = when (state.thermalHealthLevel) {
            ThermalHealthLevel.COOL -> lp.ok
            ThermalHealthLevel.WARM -> lp.warn
            ThermalHealthLevel.HOT -> lp.warn
            ThermalHealthLevel.CRITICAL -> contentCs.error
            ThermalHealthLevel.UNKNOWN -> contentCs.onSurfaceVariant
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
            verticalArrangement = Arrangement.spacedBy(rowSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_title),
                    style = bodyTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (state.thermalStepDownActive) {
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_stepdown,
                            effectivePresetShortLabel,
                        ),
                        style = bodyTextStyle,
                        color = lp.warn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("world_perf_overlay_mobile_health_stepdown"),
                    )
                }
            }
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal,
                    thermalLabel,
                ),
                style = bodyTextStyle,
                color = thermalColor,
                modifier = Modifier.testTag("world_perf_overlay_mobile_health_thermal"),
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_perf_overlay_mobile_health_data,
                    topSubsystemLabel,
                    dataRateText,
                ),
                style = bodyTextStyle,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("world_perf_overlay_mobile_health_data"),
            )
            if (onSelectDataSaverPreset != null || onToggleThermalCoordination != null) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    if (onSelectDataSaverPreset != null) {
                        for (preset in CellularDataSaverPreset.entries) {
                            ThemedChip(
                                label = mobileHealthPresetLabel(preset),
                                selected = state.savedPreset == preset,
                                accent = contentCs.primary,
                                role = Role.RadioButton,
                                onClick = { onSelectDataSaverPreset(preset) },
                                modifier = Modifier.testTag("world_perf_overlay_preset_${preset.key}"),
                            )
                        }
                    }
                    if (onToggleThermalCoordination != null) {
                        ThemedChip(
                            label = stringResource(
                                if (state.thermalCoordinationEnabled) {
                                    FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_auto_on
                                } else {
                                    FeatureWorldToolsR.string.world_perf_overlay_mobile_health_thermal_auto_off
                                },
                            ),
                            selected = state.thermalCoordinationEnabled,
                            accent = contentCs.secondary,
                            role = Role.Switch,
                            onClick = { onToggleThermalCoordination(!state.thermalCoordinationEnabled) },
                            modifier = Modifier.testTag("world_perf_overlay_thermal_toggle"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorldPerformanceMemoryAndVramRows(
    trackedGpuMb: Int,
    vramBudgetMb: Int,
    stats: WorldStats,
    nativePssText: String,
    gfxPssText: String,
    totalPssText: String,
    syncLabel: String,
    onLabel: String,
    offLabel: String,
    bodyTextStyle: TextStyle,
    textColor: Color,
) {
    Text(
        text = viewerStringResource(
            "world_world_performance_memory_gpu_pss",
            "GPU: %1\$s/%2\$sMB (T:%3\$s G:%4\$s S:%5\$s) · PSS: %6\$s/%7\$s/%8\$sMB",
            trackedGpuMb,
            vramBudgetMb,
            stats.textureMemoryMb,
            stats.geometryMemoryMb,
            stats.shadowBufferMemoryMb,
            nativePssText,
            gfxPssText,
            totalPssText,
        ),
        style = bodyTextStyle,
        color = textColor,
        modifier = Modifier.testTag("world_perf_overlay_memory_row"),
    )
    Text(
        text = viewerStringResource(
            "world_world_performance_vram_mb_sync_csm_ibl",
            "VRAM: %1\$s/%2\$sMB · Sync: %3\$s · CSM=%4\$s · IBL=%5\$s",
            trackedGpuMb,
            vramBudgetMb,
            syncLabel,
            if (stats.sunShadowsActive) onLabel else offLabel,
            if (stats.dynamicSkyIbl) onLabel else offLabel,
        ),
        style = bodyTextStyle,
        color = textColor,
    )
}

@Composable
private fun mobileHealthPresetLabel(preset: CellularDataSaverPreset): String = when (preset) {
    CellularDataSaverPreset.BALANCED -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_preset_balanced)
    CellularDataSaverPreset.STRICT -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_preset_strict)
    CellularDataSaverPreset.ULTRA -> stringResource(FeatureWorldToolsR.string.world_perf_overlay_mobile_health_preset_ultra)
}
