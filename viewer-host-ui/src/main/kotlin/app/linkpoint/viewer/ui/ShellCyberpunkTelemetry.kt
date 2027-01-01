package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.resolveCyberpunkFpsRatio
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Resolves whether [rememberShellTelemetrySummary] should observe live session and render
 * telemetry for the active shell chrome and viewport policy.
 *
 * Telemetry collection is enabled only when a rendered chrome strip reads
 * [ShellChromeState.telemetry]:
 * - [DesktopMenuTelemetryStrip] when desktop floaters mode is active ([desktopModeEnabled]
 *   and `!keypadActive`).
 * - [CyberpunkShell] when the effective shell is [NavChrome.CYBERPUNK] across all non-keypad
 *   viewports (driving [CyberpunkRailTelemetryStrip] on rail viewports,
 *   [CyberpunkCompactTopBarTelemetryTicker] on non-rail normal-height viewports, and
 *   [app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule] on all top-bar viewports).
 * - [LiveWinampEqVisualizer] when the effective shell is [NavChrome.WINAMP_CLASSIC].
 *
 * When [keypadActive] is true, [resolveEffectiveNavChrome] forces [NavChrome.COMPACT_DOCK],
 * start-rail switching is suppressed, and desktop mode is inactive, keeping telemetry
 * collection disabled.
 */
fun shouldCollectShellTelemetry(
    navChrome: NavChrome,
    @Suppress("UNUSED_PARAMETER") compactPolicy: ShellCompactHeightPolicy,
    desktopModeEnabled: Boolean = false,
    keypadActive: Boolean = false,
): Boolean {
    if (desktopModeEnabled && !keypadActive) return true
    val effectiveNavChrome = resolveEffectiveNavChrome(
        requested = navChrome,
        keypadActive = keypadActive,
    )
    return when (effectiveNavChrome) {
        NavChrome.CYBERPUNK -> true

        NavChrome.WINAMP_CLASSIC -> true

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> false
    }
}

/**
 * Lightweight HUD telemetry snapshot passed through [ShellChromeState] for shells that display
 * compact live status readouts (such as the Cyberpunk wide navigation rail).
 */
data class ShellTelemetrySummary(
    val fps: Int? = null,
    val simStatus: String? = null,
    val regionName: String? = null,
    val regionMaturity: String? = null,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
)

/**
 * Formatted monospace telemetry strings for [CyberpunkShell]'s wide HUD rail.
 */
data class CyberpunkRailTelemetryDisplay(
    val fpsLabel: String,
    val statusLabel: String,
    val regionLabel: String,
    val isHealthy: Boolean,
    val isDegraded: Boolean,
)

/**
 * Maps connection state and live [SimTelemetry] into a compact, single-line HUD status token.
 */
fun resolveShellSimStatus(
    connectionState: ConnectionState,
    simTelemetry: SimTelemetry,
): String = when (connectionState) {
    ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"

    ConnectionState.CONNECTING -> "SYNC"

    ConnectionState.RECONNECTING -> "RETRY"

    ConnectionState.CONNECTED -> {
        if (!simTelemetry.hasLiveSample) {
            "ONLINE"
        } else {
            val simFps = simTelemetry.simFps
            val dilation = simTelemetry.timeDilation
            when {
                (simFps != null && simFps < 20f) || (dilation != null && dilation < 0.50f) -> "SIM LAG"
                (simFps != null && simFps >= 35f) && (dilation == null || dilation >= 0.85f) -> "SIM OK"
                simFps != null || dilation != null -> "SIM WARN"
                else -> "ONLINE"
            }
        }
    }
}

private const val CYBERPUNK_HEADER_RULE_TARGET_FPS = 60

/**
 * Resolves the normalized `[0f, 1f]` fill fraction for [app.linkpoint.viewer.ui.components.CyberpunkTelemetryHeaderRule]
 * when connected, or `null` when offline/disconnected so the sweep rule falls back to the active
 * navigation destination index.
 */
fun resolveCyberpunkHeaderRuleFillFraction(
    telemetry: ShellTelemetrySummary?,
): Float? {
    if (telemetry == null || telemetry.connectionState != ConnectionState.CONNECTED) {
        return null
    }
    val fps = telemetry.fps?.takeIf { it > 0 }
    if (fps != null) {
        return resolveCyberpunkFpsRatio(fps = fps, targetFps = CYBERPUNK_HEADER_RULE_TARGET_FPS)
    }
    return when (resolveCyberpunkRailTelemetryStatusToken(telemetry)) {
        "SIM OK" -> 1.0f
        "ONLINE" -> 0.75f
        "SIM WARN" -> 0.5f
        "SIM LAG" -> 0.25f
        else -> 0.5f
    }
}

/**
 * Renders the Cyberpunk segmented neon telemetry bar for Desktop Mode chrome bars
 * ([DesktopMenuBar] bottom edge and [DesktopTaskbar] top edge), fed by live FPS telemetry
 * when connected or falling back to [ShellChromeState.selectedDestination] when offline.
 */
@Composable
fun DesktopCyberpunkBarRule(
    state: ShellChromeState,
    surfaceBackground: Color,
    testTag: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    CyberpunkTelemetryHeaderRule(
        activeIndex = state.selectedDestination.ordinal,
        fillFraction = resolveCyberpunkHeaderRuleFillFraction(state.telemetry),
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .testTag(testTag),
    )
}

/**
 * Formats an optional [ShellTelemetrySummary] for the narrow Cyberpunk HUD rail with graceful
 * `"—"` / `"OFFLINE"` fallbacks when disconnected or when render stats are unavailable.
 */
fun formatCyberpunkRailTelemetry(
    telemetry: ShellTelemetrySummary?,
): CyberpunkRailTelemetryDisplay {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val fpsLabel = if (fpsValue != null) "FPS $fpsValue" else "FPS —"
    val explicitStatus = telemetry?.simStatus?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
    val statusLabel = explicitStatus ?: when (connectionState) {
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"
        ConnectionState.CONNECTING -> "SYNC"
        ConnectionState.RECONNECTING -> "RETRY"
        ConnectionState.CONNECTED -> "ONLINE"
    }
    val regionLabel = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && isConnected }
        ?.uppercase()
        ?: "—"
    val isHealthy = isConnected && (statusLabel == "SIM OK" || statusLabel == "ONLINE")
    val isDegraded = !isConnected || statusLabel == "SIM LAG" || statusLabel == "OFFLINE" || statusLabel == "RETRY"
    return CyberpunkRailTelemetryDisplay(
        fpsLabel = fpsLabel,
        statusLabel = statusLabel,
        regionLabel = regionLabel,
        isHealthy = isHealthy,
        isDegraded = isDegraded,
    )
}

@StringRes
private fun resolveCyberpunkRailTelemetryStatusRes(statusToken: String): Int? = when (statusToken) {
    "SIM OK" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_sim_ok
    "SIM WARN" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_sim_warn
    "SIM LAG" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_sim_lag
    "ONLINE" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_online
    "SYNC" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_sync
    "RETRY" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_retry
    "OFFLINE" -> UiComponentsR.string.shell_cyberpunk_telemetry_status_offline
    else -> null
}

private fun resolveCyberpunkRailTelemetryStatusToken(
    telemetry: ShellTelemetrySummary?,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val explicitStatus = telemetry?.simStatus
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" }
        ?.uppercase()
    return explicitStatus ?: when (connectionState) {
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> "OFFLINE"
        ConnectionState.CONNECTING -> "SYNC"
        ConnectionState.RECONNECTING -> "RETRY"
        ConnectionState.CONNECTED -> "ONLINE"
    }
}

/**
 * Formats an optional [ShellTelemetrySummary] into a localized plain-language accessibility summary
 * for [CyberpunkRailTelemetryStrip] without raw em-dash placeholders or bare status tokens.
 */
fun formatCyberpunkRailTelemetryAccessibility(
    resources: Resources,
    telemetry: ShellTelemetrySummary?,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val unavailable = resources.getString(UiComponentsR.string.shell_cyberpunk_telemetry_unavailable)
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val spokenFps = if (fpsValue != null) {
        resources.getString(UiComponentsR.string.shell_cyberpunk_telemetry_fps_value, fpsValue)
    } else {
        unavailable
    }
    val statusToken = resolveCyberpunkRailTelemetryStatusToken(telemetry)
    val spokenStatus = resolveCyberpunkRailTelemetryStatusRes(statusToken)
        ?.let(resources::getString)
        ?: statusToken
    val spokenRegion = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" && isConnected }
        ?: unavailable
    return resources.getString(
        UiComponentsR.string.shell_cyberpunk_telemetry_summary_cd,
        spokenFps,
        spokenStatus,
        spokenRegion,
    )
}

/**
 * Composable wrapper around [formatCyberpunkRailTelemetryAccessibility] using localized string
 * resources so [CyberpunkRailTelemetryStrip] recomposes automatically on locale changes.
 */
@Composable
fun formatCyberpunkRailTelemetryContentDescription(
    telemetry: ShellTelemetrySummary?,
    paused: Boolean = false,
): String {
    val connectionState = telemetry?.connectionState ?: ConnectionState.DISCONNECTED
    val isConnected = connectionState == ConnectionState.CONNECTED
    val unavailable = stringResource(UiComponentsR.string.shell_cyberpunk_telemetry_unavailable)
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val spokenFps = if (fpsValue != null) {
        stringResource(UiComponentsR.string.shell_cyberpunk_telemetry_fps_value, fpsValue)
    } else {
        unavailable
    }
    val statusToken = resolveCyberpunkRailTelemetryStatusToken(telemetry)
    val statusRes = resolveCyberpunkRailTelemetryStatusRes(statusToken)
    val spokenStatus = if (statusRes != null) stringResource(statusRes) else statusToken
    val spokenRegion = telemetry?.regionName
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "—" && isConnected }
        ?: unavailable
    return if (paused) {
        stringResource(
            UiComponentsR.string.shell_cyberpunk_telemetry_summary_paused_cd,
            spokenFps,
            spokenStatus,
            spokenRegion,
        )
    } else {
        stringResource(
            UiComponentsR.string.shell_cyberpunk_telemetry_summary_cd,
            spokenFps,
            spokenStatus,
            spokenRegion,
        )
    }
}

private fun snapshotShellTelemetrySummary(
    host: ViewerHost,
    session: ViewerSession,
    hideLocation: Boolean,
): ShellTelemetrySummary {
    val currentState = session.state.value
    val currentRegion = session.region.value
    val initialMaturity = if (hideLocation) {
        null
    } else {
        when (MapTiles.ratingKind(currentRegion?.access)) {
            RegionRatingKind.GENERAL -> "G"
            RegionRatingKind.MODERATE -> "M"
            RegionRatingKind.ADULT -> "A"
            else -> null
        }
    }
    return ShellTelemetrySummary(
        fps = host.latestWorldStats.value.fps.takeIf { it > 0 },
        simStatus = resolveShellSimStatus(currentState, session.simTelemetry.value),
        regionName = if (hideLocation) null else currentRegion?.name?.takeIf(String::isNotBlank),
        regionMaturity = initialMaturity,
        connectionState = currentState,
    )
}

/**
 * Observes lightweight, distinct-filtered HUD telemetry (integer FPS, coarse sim/connection
 * status, and region name) only when [enabled] is true and [paused] is false so high-frequency
 * render stats never trigger unnecessary recompositions on non-Cyberpunk shells, narrow viewports,
 * or while telemetry updates are paused (WCAG 2.2 SC 2.2.2).
 */
@Composable
fun rememberShellTelemetrySummary(
    host: ViewerHost,
    session: ViewerSession,
    hideLocation: Boolean,
    enabled: Boolean,
    paused: Boolean = LocalTelemetryPauseController.current.isPaused,
): ShellTelemetrySummary? {
    if (!enabled) return null
    val telemetryFlow = remember(host, session, hideLocation) {
        combine(
            host.latestWorldStats
                .map { stats -> stats.fps.takeIf { it > 0 } }
                .distinctUntilChanged(),
            session.state,
            session.simTelemetry
                .map { sim ->
                    Triple(
                        sim.hasLiveSample,
                        sim.simFps?.roundToInt(),
                        sim.timeDilation?.let { (it * 20f).roundToInt() },
                    )
                }
                .distinctUntilChanged(),
            session.region
                .map { region ->
                    if (hideLocation) {
                        null to null
                    } else {
                        val name = region?.name?.takeIf(String::isNotBlank)
                        val maturity = when (MapTiles.ratingKind(region?.access)) {
                            RegionRatingKind.GENERAL -> "G"
                            RegionRatingKind.MODERATE -> "M"
                            RegionRatingKind.ADULT -> "A"
                            else -> null
                        }
                        name to maturity
                    }
                }
                .distinctUntilChanged(),
        ) { fps, connectionState, _, regionPair ->
            val simStatus = resolveShellSimStatus(
                connectionState = connectionState,
                simTelemetry = session.simTelemetry.value,
            )
            ShellTelemetrySummary(
                fps = fps,
                simStatus = simStatus,
                regionName = regionPair.first,
                regionMaturity = regionPair.second,
                connectionState = connectionState,
            )
        }.distinctUntilChanged()
    }
    var frozenSummary by remember(host, session, hideLocation) {
        mutableStateOf(snapshotShellTelemetrySummary(host, session, hideLocation))
    }
    val activeFlow = remember(telemetryFlow, paused) {
        if (paused) emptyFlow() else telemetryFlow
    }
    val initialSnapshot = remember(host, session, hideLocation, paused) {
        if (paused) {
            frozenSummary
        } else {
            snapshotShellTelemetrySummary(host, session, hideLocation)
        }
    }
    val summary by activeFlow.collectAsStateWithLifecycle(initialValue = initialSnapshot)
    if (!paused && summary != frozenSummary) {
        frozenSummary = summary
    }
    return if (paused) frozenSummary else summary
}
