package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Pure, JVM-testable resolution for the effective telemetry pause state (WCAG 2.2 SC 2.2.2).
 *
 * When the user has saved an explicit [override], that value always wins. Otherwise telemetry
 * defaults to paused whenever [reducedMotionEnabled] is active.
 */
fun resolveEffectiveTelemetryPaused(
    override: Boolean?,
    reducedMotionEnabled: Boolean,
): Boolean = override ?: reducedMotionEnabled

/**
 * Shared telemetry pause controller propagated through [LocalTelemetryPauseController] so
 * Diagnostics, shell telemetry strips, and Settings stay synchronized.
 */
@Immutable
data class TelemetryPauseController(
    val isPaused: Boolean = false,
    val isPausedByReducedMotionDefault: Boolean = false,
    private val onSetPaused: (Boolean) -> Unit = {},
) {
    fun setPaused(paused: Boolean) {
        onSetPaused(paused)
    }

    fun toggle() {
        onSetPaused(!isPaused)
    }
}

/**
 * CompositionLocal carrying the synchronized [TelemetryPauseController] across all telemetry
 * surfaces.
 */
val LocalTelemetryPauseController = compositionLocalOf { TelemetryPauseController() }

/**
 * Compact high-contrast `PAUSED` badge shared by Diagnostics, Cyberpunk shell chrome, and
 * Desktop menu telemetry strips.
 */
@Composable
fun TelemetryPausedBadge(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") compact: Boolean = false,
) {
    ThemedStatusBadge(
        label = stringResource(UiComponentsR.string.telemetry_paused_badge),
        tone = StatusBadgeTone.WARNING,
        modifier = modifier,
    )
}
