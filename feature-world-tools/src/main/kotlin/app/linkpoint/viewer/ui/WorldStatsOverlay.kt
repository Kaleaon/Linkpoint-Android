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
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private val DefaultSimTelemetryFlow: StateFlow<SimTelemetry> = MutableStateFlow(SimTelemetry())
private val DEFAULT_COLLAPSED_HEADER_HEIGHT: Dp = HUD_MIN_TOUCH_TARGET + 4.dp

fun lagMeterAccentHeight(
    navChrome: NavChrome,
    clampedScale: Float,
    compactBudget: Boolean,
): Dp = if (
    navChrome == NavChrome.STARGATE_COMMAND ||
    navChrome == NavChrome.PIP_BOY ||
    navChrome == NavChrome.CYBERPUNK
) {
    if (compactBudget) 5.dp else (10f * clampedScale).dp
} else if (navChrome == NavChrome.LEFT_RAIL) {
    if (compactBudget) 6.dp else (6f * clampedScale).dp + 6.dp
} else {
    0.dp
}

fun lagMeterCollapsedHeaderContentHeight(
    navChrome: NavChrome,
    clampedScale: Float,
    compactBudget: Boolean = true,
): Dp {
    val accentHeight = lagMeterAccentHeight(
        navChrome = navChrome,
        clampedScale = clampedScale,
        compactBudget = compactBudget,
    )
    val headerVerticalPadding = if (compactBudget) 2.dp else (8f * clampedScale).dp
    return accentHeight + headerVerticalPadding + HUD_MIN_TOUCH_TARGET
}

fun perfMonitorCollapsedHeaderContentHeight(
    navChrome: NavChrome,
    clampedScale: Float,
    compactBudget: Boolean = true,
): Dp {
    val verticalPad = if (compactBudget) 2.dp else (6f * clampedScale).dp
    val rowSpacing = if (compactBudget) 2.dp else (3f * clampedScale).dp
    val accentHeight = if (navChrome == NavChrome.STARGATE_COMMAND) {
        4.dp
    } else if (navChrome == NavChrome.PIP_BOY || navChrome == NavChrome.CYBERPUNK) {
        (4f * clampedScale).dp
    } else if (navChrome == NavChrome.LEFT_RAIL) {
        if (compactBudget) 4.dp else 6.dp
    } else {
        0.dp
    }
    val accentWithGap = if (accentHeight > 0.dp) accentHeight + rowSpacing else 0.dp
    return verticalPad * 2 + accentWithGap + HUD_MIN_TOUCH_TARGET
}

data class StackedTelemetryHeightBudget(
    val lagMeterMaxHeight: Dp,
    val perfMonitorMaxHeight: Dp,
    val renderStatsMaxHeight: Dp,
    val useCompactScrollHost: Boolean,
    val compactAccordionMode: Boolean,
)

fun allocateStackedTelemetryHeights(
    maxOverlayHeight: Dp,
    showLagMeter: Boolean,
    perfMonitorEnabled: Boolean,
    showRenderStats: Boolean,
    lagMeterExpanded: Boolean,
    perfMonitorExpanded: Boolean,
    stackGap: Dp = 6.dp,
    lagMeterCollapsedHeaderHeight: Dp = DEFAULT_COLLAPSED_HEADER_HEIGHT,
    perfMonitorCollapsedHeaderHeight: Dp = DEFAULT_COLLAPSED_HEADER_HEIGHT,
    perCardTopStripHeight: Dp = 0.dp,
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
    val topStrip = perCardTopStripHeight.coerceAtLeast(0.dp)
    val lagCollapsedHeight = lagMeterCollapsedHeaderHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET) + topStrip
    val perfCollapsedHeight = perfMonitorCollapsedHeaderHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET) + topStrip
    val minLagExpandedCardHeight = lagCollapsedHeight + 36.dp
    val minPerfExpandedCardHeight = perfCollapsedHeight + 36.dp

    if (perfMonitorEnabled) {
        val compactAccordionMode = availableForCards < minLagExpandedCardHeight + minPerfExpandedCardHeight
        val effectivePerfExpanded = if (compactAccordionMode && lagMeterExpanded) false else perfMonitorExpanded
        return when {
            lagMeterExpanded && !effectivePerfExpanded -> {
                val remaining = availableForCards - perfCollapsedHeight
                if (remaining >= minLagExpandedCardHeight) {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = remaining,
                        perfMonitorMaxHeight = perfCollapsedHeight,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = false,
                        compactAccordionMode = compactAccordionMode,
                    )
                } else {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = minOf(effectiveCap, minLagExpandedCardHeight),
                        perfMonitorMaxHeight = perfCollapsedHeight,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = true,
                        compactAccordionMode = true,
                    )
                }
            }

            !lagMeterExpanded && effectivePerfExpanded -> {
                val remaining = availableForCards - lagCollapsedHeight
                if (remaining >= minPerfExpandedCardHeight) {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = lagCollapsedHeight,
                        perfMonitorMaxHeight = remaining,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = false,
                        compactAccordionMode = compactAccordionMode,
                    )
                } else {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = lagCollapsedHeight,
                        perfMonitorMaxHeight = minOf(effectiveCap, minPerfExpandedCardHeight),
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = true,
                        compactAccordionMode = true,
                    )
                }
            }

            !lagMeterExpanded && !effectivePerfExpanded -> {
                val bothCollapsedMinHeight = lagCollapsedHeight + perfCollapsedHeight
                if (availableForCards < bothCollapsedMinHeight) {
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = lagCollapsedHeight,
                        perfMonitorMaxHeight = perfCollapsedHeight,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = true,
                        compactAccordionMode = compactAccordionMode,
                    )
                } else {
                    val extraPerCard = (availableForCards - bothCollapsedMinHeight) / 2f
                    StackedTelemetryHeightBudget(
                        lagMeterMaxHeight = lagCollapsedHeight + extraPerCard,
                        perfMonitorMaxHeight = perfCollapsedHeight + extraPerCard,
                        renderStatsMaxHeight = effectiveCap,
                        useCompactScrollHost = false,
                        compactAccordionMode = compactAccordionMode,
                    )
                }
            }

            else -> {
                val minBothExpanded = minLagExpandedCardHeight + minPerfExpandedCardHeight
                val extraPerCard = ((availableForCards - minBothExpanded) / 2f).coerceAtLeast(0.dp)
                StackedTelemetryHeightBudget(
                    lagMeterMaxHeight = minLagExpandedCardHeight + extraPerCard,
                    perfMonitorMaxHeight = minPerfExpandedCardHeight + extraPerCard,
                    renderStatsMaxHeight = effectiveCap,
                    useCompactScrollHost = false,
                    compactAccordionMode = false,
                )
            }
        }
    }

    // Stacked showLagMeter + showRenderStats (renderStats uses showTopStrip = false)
    val renderStatsCompactHeight = DEFAULT_COLLAPSED_HEADER_HEIGHT
    return if (lagMeterExpanded) {
        val renderStatsShare = minOf(renderStatsCompactHeight, (availableForCards * 0.35f).coerceAtLeast(36.dp))
        val remainingForLag = availableForCards - renderStatsShare
        if (remainingForLag >= minLagExpandedCardHeight) {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = remainingForLag,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = renderStatsShare,
                useCompactScrollHost = false,
                compactAccordionMode = false,
            )
        } else {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = minOf(effectiveCap, minLagExpandedCardHeight),
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = minOf(effectiveCap, renderStatsCompactHeight),
                useCompactScrollHost = true,
                compactAccordionMode = false,
            )
        }
    } else {
        val remainingForRenderStats = availableForCards - lagCollapsedHeight
        if (remainingForRenderStats >= 36.dp) {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = lagCollapsedHeight,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = remainingForRenderStats,
                useCompactScrollHost = false,
                compactAccordionMode = false,
            )
        } else {
            StackedTelemetryHeightBudget(
                lagMeterMaxHeight = lagCollapsedHeight,
                perfMonitorMaxHeight = effectiveCap,
                renderStatsMaxHeight = minOf(effectiveCap, renderStatsCompactHeight),
                useCompactScrollHost = true,
                compactAccordionMode = false,
            )
        }
    }
}

/**
 * Stacked HUD telemetry host combining the Lag Meter, Performance Monitor, and Render Stats panels.
 *
 * @param circuitPacketLossRatioProvider Supplies the recent sliding-window UDP circuit packet loss
 * ratio in `[0f, 1f]`, or `null` when unavailable or when no recent UDP packets were sent so
 * [app.linkpoint.core.diagnostics.LagMeterEvaluator] falls back to simulator telemetry.
 */
@Composable
fun WorldStatsAndPerformanceOverlay(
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
    mobileHealthState: MobileHealthOverlayState? = null,
    onSelectDataSaverPreset: ((CellularDataSaverPreset) -> Unit)? = null,
    onToggleThermalCoordination: ((Boolean) -> Unit)? = null,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val stackGap = look.densityTokens.listSpacing
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
    val topStripHeight = look.toolPanelChrome.topStripHeight
    val lagCollapsedHeaderHeight = lagMeterCollapsedHeaderContentHeight(
        navChrome = layout.navChrome,
        clampedScale = clampedScale,
        compactBudget = true,
    )
    val perfCollapsedHeaderHeight = perfMonitorCollapsedHeaderContentHeight(
        navChrome = layout.navChrome,
        clampedScale = clampedScale,
        compactBudget = true,
    )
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
        lagMeterCollapsedHeaderHeight = lagCollapsedHeaderHeight,
        perfMonitorCollapsedHeaderHeight = perfCollapsedHeaderHeight,
        perCardTopStripHeight = topStripHeight,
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

    if (!perfMonitorEnabled && !showRenderStats && showLagMeter) {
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
                mobileHealthState = mobileHealthState,
                onSelectDataSaverPreset = onSelectDataSaverPreset,
                onToggleThermalCoordination = onToggleThermalCoordination,
            )
        } else if (showRenderStats) {
            val cs = MaterialTheme.colorScheme
            val layout = LocalLinkpointLayout.current
            val look = LocalLinkpointLook.current
            val isPipBoy = layout.navChrome == NavChrome.PIP_BOY
            val isStargate = layout.navChrome == NavChrome.STARGATE_COMMAND
            val isCyberpunk = layout.navChrome == NavChrome.CYBERPUNK
            val isArtDeco = layout.navChrome == NavChrome.LEFT_RAIL
            val isTacticalPack = isPipBoy || isStargate || isCyberpunk || isArtDeco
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
            val verticalPadding = (5f * clampedScale).dp
            val baseHorizontalPadding = (8f * clampedScale).dp
            val horizontalPadding = if (isTacticalPack) {
                baseHorizontalPadding
            } else {
                maxOf(
                    baseHorizontalPadding,
                    LookResolver.resolveCapsuleEndcapHorizontalInset(
                        barHeight = layout.cornerMedium * 2,
                        verticalPadding = verticalPadding,
                    ),
                )
            }
            val statsContent: @Composable () -> Unit = {
                val innerCs = MaterialTheme.colorScheme
                Column(
                    statsScrollModifier.padding(
                        horizontal = horizontalPadding,
                        vertical = verticalPadding,
                    ),
                ) {
                    if (telemetryVerbosity == TelemetryVerbosity.SIMPLE) {
                        val fpsSummary = if (stats.fps > 0) {
                            val healthLabel = when {
                                stats.fps >= 30 -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_smooth)
                                stats.fps >= 15 -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_moderate)
                                else -> stringResource(FeatureWorldToolsR.string.world_telemetry_health_heavy)
                            }
                            val saverSuffix = if (stats.batterySaverActive) {
                                stringResource(FeatureWorldToolsR.string.world_stats_simple_battery_saver_suffix)
                            } else {
                                ""
                            }
                            stringResource(
                                FeatureWorldToolsR.string.world_stats_simple_fps_summary,
                                healthLabel,
                                stats.fps,
                                saverSuffix,
                            )
                        } else {
                            stringResource(FeatureWorldToolsR.string.world_stats_simple_fps_measuring)
                        }
                        Text(
                            text = fpsSummary,
                            style = scaledStatsStyle,
                        )
                        val shadowSuffix = if (stats.sunShadowsActive) {
                            stringResource(FeatureWorldToolsR.string.world_stats_simple_shadows_suffix)
                        } else {
                            ""
                        }
                        Text(
                            text = pluralStringResource(
                                FeatureWorldToolsR.plurals.world_stats_simple_avatars,
                                stats.avatars,
                                stats.avatars,
                                shadowSuffix,
                            ),
                            style = scaledStatsStyle,
                        )
                        if (stats.meshesPending > 0 || stats.texturesPending > 0) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_stats_simple_loading),
                                style = scaledStatsStyle,
                                color = innerCs.onSurfaceVariant,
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
                                ViewerResourceBridge.stringResByName("world_world_objs_fps_mb", "[%1\$s] %2\$s/%3\$s objs%4\$s · %5\$s fps%6\$s · %7\$sMB"),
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
                        val jellySuffix = if (stats.jellyDolls > 0) stringResource(FeatureWorldToolsR.string.world_hud_stats_jelly_dolls_suffix, stats.jellyDolls) else ""
                        val attachSuffix = if (stats.attachments > 0) stringResource(FeatureWorldToolsR.string.world_hud_stats_attachments_suffix, stats.attachments) else ""
                        val gpuSuffix = if (stats.gpuSkinned > 0) stringResource(FeatureWorldToolsR.string.world_hud_stats_gpu_skin_suffix, stats.gpuSkinned) else ""
                        val particlesLabel = pluralStringResource(ViewerResourceBridge.pluralResByName("world_hud_stats_particles", "%1\$d particle", "%1\$d particles"), stats.particles, stats.particles)
                        val shadowSuffix = if (stats.sunShadowsActive) stringResource(ViewerResourceBridge.stringResByName("world_hud_stats_shadows_suffix", "· shadows")) else ""
                        Text(
                            stringResource(
                                FeatureWorldToolsR.string.world_world_avatars_particles,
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
                                    FeatureWorldToolsR.string.world_world_loading_meshes_textures,
                                    stats.meshesPending,
                                    stats.texturesPending,
                                ),
                                style = scaledStatsStyle,
                                color = innerCs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            // Compact telemetry strip (toggled via World Tools -> Stats)
            if (isTacticalPack) {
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
                ThemedViewportOverlay(
                    shape = look.cardShape,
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
    val compactScrollState = rememberScrollState()
    val hostModifier = if (budget.useCompactScrollHost) {
        Modifier
            .heightIn(max = maxOverlayHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET))
            .verticalScroll(compactScrollState)
            .testTag("world_telemetry_compact_scroll_host")
    } else {
        Modifier
    }
    Column(
        modifier = hostModifier,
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
    mobileHealthState: MobileHealthOverlayState? = null,
    onSelectDataSaverPreset: ((CellularDataSaverPreset) -> Unit)? = null,
    onToggleThermalCoordination: ((Boolean) -> Unit)? = null,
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
        mobileHealthState = mobileHealthState,
        onSelectDataSaverPreset = onSelectDataSaverPreset,
        onToggleThermalCoordination = onToggleThermalCoordination,
    )
}

/**
 * Scoped wrapper that collects world and simulator telemetry flows before rendering
 * [WorldLagMeterOverlay].
 *
 * @param circuitPacketLossRatioProvider Supplies the recent sliding-window UDP circuit packet loss
 * ratio in `[0f, 1f]`, or `null` when unavailable or when no recent UDP packets were sent so
 * [app.linkpoint.core.diagnostics.LagMeterEvaluator] falls back to simulator telemetry.
 */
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
