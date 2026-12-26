package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val DefaultSimTelemetryFlow: StateFlow<SimTelemetry> = MutableStateFlow(SimTelemetry())

internal data class StackedTelemetryHeightBudget(
    val lagMeterMaxHeight: Dp,
    val perfMonitorMaxHeight: Dp,
    val renderStatsMaxHeight: Dp,
    val useCompactScrollHost: Boolean,
    val compactAccordionMode: Boolean,
)

internal fun allocateStackedTelemetryHeights(
    maxOverlayHeight: Dp,
    showLagMeter: Boolean,
    perfMonitorEnabled: Boolean,
    showRenderStats: Boolean,
    lagMeterExpanded: Boolean,
    perfMonitorExpanded: Boolean,
    stackGap: Dp = 6.dp,
): StackedTelemetryHeightBudget {
    if (maxOverlayHeight == Dp.Unspecified) {
        return StackedTelemetryHeightBudget(
            lagMeterMaxHeight = Dp.Unspecified,
            perfMonitorMaxHeight = Dp.Unspecified,
            renderStatsMaxHeight = Dp.Unspecified,
            useCompactScrollHost = false,
            compactAccordionMode = false,
        )
    }
    val effectiveCap = maxOverlayHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val hasSecondary = perfMonitorEnabled || showRenderStats
    if (!showLagMeter || !hasSecondary) {
        return StackedTelemetryHeightBudget(
            lagMeterMaxHeight = effectiveCap,
            perfMonitorMaxHeight = effectiveCap,
            renderStatsMaxHeight = effectiveCap,
            useCompactScrollHost = false,
            compactAccordionMode = false,
        )
    }

    val availableForCards = (effectiveCap - stackGap).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val collapsedHeaderHeight = HUD_MIN_TOUCH_TARGET + 4.dp
    val minExpandedCardHeight = collapsedHeaderHeight + 36.dp

    if (perfMonitorEnabled) {
        val compactAccordionMode = availableForCards < minExpandedCardHeight * 2
        val effectivePerfExpanded = if (compactAccordionMode && lagMeterExpanded) false else perfMonitorExpanded
        return when {
            lagMeterExpanded && !effectivePerfExpanded -> {
                val remaining = availableForCards - collapsedHeaderHeight
                if (remaining >= minExpandedCardHeight) {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = remaining,
                        perfMonitorMaxHeight = collapsedHeaderHeight,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = false,
                        compactAccordionMode = compactAccordionMode,
                    )
                } else {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = minOf(effectiveCap, minExpandedCardHeight),
                        perfMonitorMaxHeight = collapsedHeaderHeight,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = true,
                        compactAccordionMode = true,
                    )
                }
            }

            !lagMeterExpanded && effectivePerfExpanded -> {
                val remaining = availableForCards - collapsedHeaderHeight
                if (remaining >= minExpandedCardHeight) {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = collapsedHeaderHeight,
                        perfMonitorMaxHeight = remaining,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = false,
                        compactAccordionMode = compactAccordionMode,
                    )
                } else {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = collapsedHeaderHeight,
                        perfMonitorMaxHeight = minOf(effectiveCap, minExpandedCardHeight),
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = true,
                        compactAccordionMode = true,
                    )
                }
            }

            !lagMeterExpanded && !effectivePerfExpanded -> {
                val perCard = maxOf(collapsedHeaderHeight, availableForCards / 2f)
                StackedTelemetryHeightBudget(
                    lagMeterMaxHeight = perCard,
                    perfMonitorMaxHeight = perCard,
                    renderStatsMaxHeight = effectiveCap,
                    useCompactScrollHost = availableForCards < collapsedHeaderHeight * 2,
                    compactAccordionMode = compactAccordionMode,
                )
            }

            else -> {
                val perCard = (availableForCards / 2f).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                StackedTelemetryHeightBudget(
                    lagMeterMaxHeight = perCard,
                    perfMonitorMaxHeight = perCard,
                    renderStatsMaxHeight = effectiveCap,
                    useCompactScrollHost = false,
                    compactAccordionMode = false,
                )
            }
        }
    }

    // Stacked showLagMeter + showRenderStats
    return if (lagMeterExpanded) {
        val renderStatsShare = minOf(collapsedHeaderHeight, (availableForCards * 0.35f).coerceAtLeast(36.dp))
        val remainingForLag = availableForCards - renderStatsShare
        if (remainingForLag >= minExpandedCardHeight) {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = remainingForLag,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = renderStatsShare,
                useCompactScrollHost = false,
                compactAccordionMode = false,
            )
        } else {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = minOf(effectiveCap, minExpandedCardHeight),
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = minOf(effectiveCap, collapsedHeaderHeight),
                useCompactScrollHost = true,
                compactAccordionMode = false,
            )
        }
    } else {
        val remainingForRenderStats = availableForCards - collapsedHeaderHeight
        if (remainingForRenderStats >= 36.dp) {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = collapsedHeaderHeight,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = remainingForRenderStats,
                useCompactScrollHost = false,
                compactAccordionMode = false,
            )
        } else {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = collapsedHeaderHeight,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = minOf(effectiveCap, collapsedHeaderHeight),
                useCompactScrollHost = true,
                compactAccordionMode = false,
            )
        }
    }
}

@Composable
internal fun WorldStatsAndPerformanceOverlay(
    perfMonitorEnabled: Boolean,
    showRenderStats: Boolean,
    latestWorldStatsFlow: StateFlow<WorldStats>,
    preloadTelemetryFlow: StateFlow<PredictivePreloadTelemetry>,
    vramBudgetMb: Int,
    developerMode: Boolean,
    onDisablePerfMonitor: () -> Unit,
    modifier: Modifier = Modifier,
    maxOverlayWidth: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    showLagMeter: Boolean = false,
    simTelemetryFlow: StateFlow<SimTelemetry> = DefaultSimTelemetryFlow,
    regionName: String? = null,
    onDisableLagMeter: () -> Unit = {},
    circuitPingRttMsProvider: () -> Long? = { null },
    circuitPacketLossRatioProvider: () -> Float? = { null },
    assetTelemetryProvider: () -> AssetPipelineTelemetry? = { null },
    streamerStatsProvider: () -> TextureStreamerTelemetry? = { null },
    networkTelemetryProvider: () -> NetworkTelemetry? = { null },
    avatarComplexityProvider: () -> AvatarComplexitySummary? = { null },
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxOverlayHeight: Dp = Dp.Unspecified,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.SIMPLE,
    onOpenTextureConsole: (() -> Unit)? = null,
) {
    val stackGap = LocalLinkpointLook.current.densityTokens.listSpacing
    var lagMeterExpanded by rememberSaveable { mutableStateOf(false) }
    var perfMonitorExpanded by rememberSaveable { mutableStateOf(true) }
    val budget = allocateStackedTelemetryHeights(
        maxOverlayHeight = maxOverlayHeight,
        showLagMeter = showLagMeter,
        perfMonitorEnabled = perfMonitorEnabled,
        showRenderStats = showRenderStats,
        lagMeterExpanded = lagMeterExpanded,
        perfMonitorExpanded = perfMonitorExpanded,
        stackGap = stackGap,
    )
    val effectivePerfExpanded = if (budget.compactAccordionMode && showLagMeter && lagMeterExpanded) {
        false
    } else {
        perfMonitorExpanded
    }
    val onLagExpandedChange: (Boolean) -> Unit = { next ->
        lagMeterExpanded = next
        if (budget.compactAccordionMode && perfMonitorEnabled) {
            perfMonitorExpanded = !next
        }
    }
    val onTogglePerfExpanded: (() -> Unit)? = if (showLagMeter && budget.compactAccordionMode) {
        {
            val next = !effectivePerfExpanded
            perfMonitorExpanded = next
            if (next) {
                lagMeterExpanded = false
            }
        }
    } else {
        null
    }

    if (!budget.useCompactScrollHost && showLagMeter) {
        WorldScopedLagMeterOverlay(
            latestWorldStatsFlow = latestWorldStatsFlow,
            simTelemetryFlow = simTelemetryFlow,
            regionName = regionName,
            vramBudgetMb = vramBudgetMb,
            onDisableOverlay = onDisableLagMeter,
            modifier = modifier,
            maxOverlayWidth = maxOverlayWidth,
            circuitPingRttMsProvider = circuitPingRttMsProvider,
            circuitPacketLossRatioProvider = circuitPacketLossRatioProvider,
            perfOverlayScale = perfOverlayScale,
            maxOverlayHeight = budget.lagMeterMaxHeight,
            telemetryVerbosity = telemetryVerbosity,
            expanded = lagMeterExpanded,
            onExpandedChange = onLagExpandedChange,
        )
    }
    if (!perfMonitorEnabled && !showRenderStats) return
    val stats by latestWorldStatsFlow.collectAsStateWithLifecycle()
    val renderSecondaryOverlay: @Composable () -> Unit = {
        if (perfMonitorEnabled) {
            WorldScopedPerformanceMonitorOverlay(
                stats = stats,
                vramBudgetMb = vramBudgetMb,
                preloadTelemetryFlow = preloadTelemetryFlow,
                diagnosticHudEnabled = developerMode,
                onDisableOverlay = onDisablePerfMonitor,
                modifier = modifier,
                maxOverlayWidth = maxOverlayWidth,
                assetTelemetryProvider = assetTelemetryProvider,
                streamerStatsProvider = streamerStatsProvider,
                networkTelemetryProvider = networkTelemetryProvider,
                avatarComplexityProvider = avatarComplexityProvider,
                simTelemetryFlow = simTelemetryFlow,
                perfOverlayScale = perfOverlayScale,
                maxOverlayHeight = budget.perfMonitorMaxHeight,
                telemetryVerbosity = telemetryVerbosity,
                expanded = effectivePerfExpanded,
                onToggleExpanded = onTogglePerfExpanded,
                onOpenTextureConsole = onOpenTextureConsole,
            )
        } else if (showRenderStats) {
            val cs = MaterialTheme.colorScheme
            val layout = LocalLinkpointLayout.current
            val look = LocalLinkpointLook.current
            val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
            val isStargate = layout.navChrome == NavChrome.STARGATE_COMMAND
            val isCyberpunk = layout.navChrome == NavChrome.CYBERPUNK
            val isArtDeco = layout.navChrome == NavChrome.LEFT_RAIL
            val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
            val minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp
            val scaledStatsStyle = MaterialTheme.typography.labelSmall
                .withTelemetryTabularMono()
                .scaledForHudOverlay(clampedScale, minMetadataDp)
            val renderStatsHeightCap = budget.renderStatsMaxHeight
            val statsScrollModifier = if (renderStatsHeightCap != Dp.Unspecified) {
                Modifier
                    .heightIn(max = renderStatsHeightCap)
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier
            }
            val statsContent: @Composable () -> Unit = {
                Column(
                    statsScrollModifier.padding(
                        horizontal = (8f * clampedScale).dp,
                        vertical = (5f * clampedScale).dp,
                    ),
                ) {
                    if (telemetryVerbosity == TelemetryVerbosity.SIMPLE) {
                        val fpsSummary = if (stats.fps > 0) {
                            val healthLabel = when {
                                stats.fps >= 30 -> stringResource(R.string.world_telemetry_health_smooth)
                                stats.fps >= 15 -> stringResource(R.string.world_telemetry_health_moderate)
                                else -> stringResource(R.string.world_telemetry_health_heavy)
                            }
                            val saverSuffix = if (stats.batterySaverActive) {
                                stringResource(R.string.world_stats_simple_battery_saver_suffix)
                            } else {
                                ""
                            }
                            stringResource(
                                R.string.world_stats_simple_fps_summary,
                                healthLabel,
                                stats.fps,
                                saverSuffix,
                            )
                        } else {
                            stringResource(R.string.world_stats_simple_fps_measuring)
                        }
                        Text(
                            text = fpsSummary,
                            style = scaledStatsStyle,
                        )
                        val shadowSuffix = if (stats.sunShadowsActive) {
                            stringResource(R.string.world_stats_simple_shadows_suffix)
                        } else {
                            ""
                        }
                        Text(
                            text = pluralStringResource(
                                R.plurals.world_stats_simple_avatars,
                                stats.avatars,
                                stats.avatars,
                                shadowSuffix,
                            ),
                            style = scaledStatsStyle,
                        )
                        if (stats.meshesPending > 0 || stats.texturesPending > 0) {
                            Text(
                                text = stringResource(R.string.world_stats_simple_loading),
                                style = scaledStatsStyle,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    } else {
                        val cullSuffix = if (stats.culled > 0) " (${stats.culled} culled)" else ""
                        val syncSuffix = when {
                            stats.batterySaverActive -> " · Eco ${stats.maxRenderScalePercent}%"
                            stats.vsyncStatus.isNotBlank() -> " · ${stats.vsyncStatus}"
                            else -> ""
                        }
                        Text(
                            stringResource(
                                R.string.world_world_objs_fps_mb,
                                stats.engineLabel,
                                stats.drawn,
                                stats.objectsInRegion,
                                cullSuffix,
                                stats.fps,
                                syncSuffix,
                                stats.vramUsedMb,
                            ),
                            style = scaledStatsStyle,
                        )
                        val jellySuffix = if (stats.jellyDolls > 0) stringResource(R.string.world_hud_stats_jelly_dolls_suffix, stats.jellyDolls) else ""
                        val attachSuffix = if (stats.attachments > 0) stringResource(R.string.world_hud_stats_attachments_suffix, stats.attachments) else ""
                        val gpuSuffix = if (stats.gpuSkinned > 0) stringResource(R.string.world_hud_stats_gpu_skin_suffix, stats.gpuSkinned) else ""
                        val particlesLabel = pluralStringResource(R.plurals.world_hud_stats_particles, stats.particles, stats.particles)
                        val shadowSuffix = if (stats.sunShadowsActive) stringResource(R.string.world_hud_stats_shadows_suffix) else ""
                        Text(
                            stringResource(
                                R.string.world_world_avatars_particles,
                                stats.avatars,
                                attachSuffix,
                                gpuSuffix,
                                jellySuffix,
                                particlesLabel,
                                shadowSuffix,
                            ),
                            style = scaledStatsStyle,
                        )
                        if (stats.meshesPending > 0 || stats.texturesPending > 0) {
                            Text(
                                stringResource(
                                    R.string.world_world_loading_meshes_textures,
                                    stats.meshesPending,
                                    stats.texturesPending,
                                ),
                                style = scaledStatsStyle,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            // Compact telemetry strip (toggled via World Tools -> Stats)
            if (isPipBoy || isStargate || isCyberpunk || isArtDeco) {
                ThemedHudSurface(
                    modifier = modifier
                        .widthIn(max = maxOverlayWidth)
                        .semantics(mergeDescendants = true) {}
                        .testTag("world_render_stats_overlay"),
                    accentColor = cs.primary,
                    showTopStrip = false,
                    content = statsContent,
                )
            } else {
                val statsSurface = cs.hudOverlaySurface(look)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = statsSurface,
                    contentColor = cs.onSurface,
                    border = if (layout.borderWidth > 0.dp) {
                        look.borderStroke(
                            cs.hudOverlayBorderColor(look, surfaceBackground = statsSurface),
                            width = layout.borderWidth,
                        )
                    } else {
                        look.viewportOverlayBorder
                    },
                    useDefaultBorder = false,
                    modifier = modifier
                        .widthIn(max = maxOverlayWidth)
                        .semantics(mergeDescendants = true) {}
                        .testTag("world_render_stats_overlay"),
                    content = statsContent,
                )
            }
        }
    }
    if (budget.useCompactScrollHost) {
        Column(
            modifier = Modifier
                .heightIn(max = maxOverlayHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET))
                .verticalScroll(rememberScrollState())
                .testTag("world_telemetry_compact_scroll_host"),
            verticalArrangement = Arrangement.spacedBy(stackGap),
        ) {
            if (showLagMeter) {
                WorldScopedLagMeterOverlay(
                    latestWorldStatsFlow = latestWorldStatsFlow,
                    simTelemetryFlow = simTelemetryFlow,
                    regionName = regionName,
                    vramBudgetMb = vramBudgetMb,
                    onDisableOverlay = onDisableLagMeter,
                    modifier = modifier,
                    maxOverlayWidth = maxOverlayWidth,
                    circuitPingRttMsProvider = circuitPingRttMsProvider,
                    circuitPacketLossRatioProvider = circuitPacketLossRatioProvider,
                    perfOverlayScale = perfOverlayScale,
                    maxOverlayHeight = budget.lagMeterMaxHeight,
                    telemetryVerbosity = telemetryVerbosity,
                    expanded = lagMeterExpanded,
                    onExpandedChange = onLagExpandedChange,
                )
            }
            renderSecondaryOverlay()
        }
    } else {
        renderSecondaryOverlay()
    }
}

@Composable
private fun WorldScopedPerformanceMonitorOverlay(
    stats: WorldStats,
    vramBudgetMb: Int,
    preloadTelemetryFlow: StateFlow<PredictivePreloadTelemetry>,
    diagnosticHudEnabled: Boolean,
    onDisableOverlay: () -> Unit,
    modifier: Modifier = Modifier,
    maxOverlayWidth: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    assetTelemetryProvider: () -> AssetPipelineTelemetry? = { null },
    streamerStatsProvider: () -> TextureStreamerTelemetry? = { null },
    networkTelemetryProvider: () -> NetworkTelemetry? = { null },
    avatarComplexityProvider: () -> AvatarComplexitySummary? = { null },
    simTelemetryFlow: StateFlow<SimTelemetry> = DefaultSimTelemetryFlow,
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxOverlayHeight: Dp = Dp.Unspecified,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.SIMPLE,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    onOpenTextureConsole: (() -> Unit)? = null,
) {
    val preloadTelemetry by preloadTelemetryFlow.collectAsStateWithLifecycle()
    val simTelemetry by simTelemetryFlow.collectAsStateWithLifecycle()
    val assetTelemetry = remember(stats) { assetTelemetryProvider() }
    val streamerStats = remember(stats) { streamerStatsProvider() }
    val networkTelemetry = remember(stats) { networkTelemetryProvider() }
    val avatarComplexity = remember(stats) { avatarComplexityProvider() }
    WorldPerformanceMonitorOverlay(
        stats = stats,
        vramBudgetMb = vramBudgetMb,
        preloadTelemetry = preloadTelemetry,
        diagnosticHudEnabled = diagnosticHudEnabled,
        onDisableOverlay = onDisableOverlay,
        modifier = modifier,
        maxWidth = maxOverlayWidth,
        assetTelemetry = assetTelemetry,
        streamerStats = streamerStats,
        networkTelemetry = networkTelemetry,
        avatarComplexity = avatarComplexity,
        simTelemetry = simTelemetry,
        scale = perfOverlayScale,
        maxHeight = maxOverlayHeight,
        telemetryVerbosity = telemetryVerbosity,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        onOpenTextureConsole = onOpenTextureConsole,
    )
}

@Composable
private fun WorldScopedLagMeterOverlay(
    latestWorldStatsFlow: StateFlow<WorldStats>,
    simTelemetryFlow: StateFlow<SimTelemetry>,
    regionName: String?,
    vramBudgetMb: Int,
    onDisableOverlay: () -> Unit,
    modifier: Modifier = Modifier,
    maxOverlayWidth: Dp = HUD_PERF_OVERLAY_MAX_WIDTH,
    circuitPingRttMsProvider: () -> Long? = { null },
    circuitPacketLossRatioProvider: () -> Float? = { null },
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxOverlayHeight: Dp = Dp.Unspecified,
    telemetryVerbosity: TelemetryVerbosity = TelemetryVerbosity.SIMPLE,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    val stats by latestWorldStatsFlow.collectAsStateWithLifecycle()
    val simTelemetry by simTelemetryFlow.collectAsStateWithLifecycle()
    WorldLagMeterOverlay(
        worldStats = stats,
        simTelemetry = simTelemetry,
        regionName = regionName,
        vramBudgetMb = vramBudgetMb,
        onDisableOverlay = onDisableOverlay,
        modifier = modifier,
        maxWidth = maxOverlayWidth,
        circuitPingRttMs = circuitPingRttMsProvider(),
        circuitPacketLossRatio = circuitPacketLossRatioProvider(),
        scale = perfOverlayScale,
        maxHeight = maxOverlayHeight,
        telemetryVerbosity = telemetryVerbosity,
        expanded = expanded,
        onExpandedChange = onExpandedChange,
    )
}
