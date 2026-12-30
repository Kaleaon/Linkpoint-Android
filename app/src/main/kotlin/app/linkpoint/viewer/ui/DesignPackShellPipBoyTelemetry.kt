package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import kotlin.math.roundToInt

/**
 * PipBoy telemetry formatting/gauge helpers, extracted verbatim from
 * DesignPackShells.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
internal const val PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD: Float = 1.35f
internal val PIPBOY_TELEMETRY_TWO_ROW_WIDTH_THRESHOLD: Dp = 360.dp
internal const val PIPBOY_TELEMETRY_STACKED_COMPACT_FONT_SCALE_THRESHOLD: Float = 1.5f
internal const val PIPBOY_TELEMETRY_STACKED_FONT_SCALE_THRESHOLD: Float = 1.75f

internal fun shouldUsePipBoyTwoRowTelemetryGrid(
    maxWidth: Dp,
    effectiveFontScale: Float,
): Boolean = effectiveFontScale >= PIPBOY_TELEMETRY_TWO_ROW_FONT_SCALE_THRESHOLD ||
    maxWidth <= PIPBOY_TELEMETRY_TWO_ROW_WIDTH_THRESHOLD

internal fun shouldStackPipBoyTelemetryCells(
    maxWidth: Dp,
    effectiveFontScale: Float,
): Boolean = effectiveFontScale >= PIPBOY_TELEMETRY_STACKED_FONT_SCALE_THRESHOLD ||
    (maxWidth <= PIPBOY_TELEMETRY_TWO_ROW_WIDTH_THRESHOLD && effectiveFontScale >= PIPBOY_TELEMETRY_STACKED_COMPACT_FONT_SCALE_THRESHOLD)

internal fun formatPipBoyBalanceLabel(
    isRtlLayout: Boolean = false,
    locale: Locale = Locale.getDefault(),
): String = if (isRtlLayout || LocaleFormatters.isRtlLocale(locale)) {
    "${LocaleFormatters.LRI}L$${LocaleFormatters.PDI}"
} else {
    "L$"
}

internal fun formatPipBoyBalanceValue(balance: String): String = balance
    .filterNot(LocaleFormatters::isDirectionalMark)
    .trim()
    .removePrefix("L$")
    .trim()
    .ifBlank { "—" }

internal fun formatPipBoyCoordinates(position: Vec3?): String {
    if (position == null) return "—"
    if (!position.x.isFinite() || !position.y.isFinite() || !position.z.isFinite()) return "—"
    return "${position.x.roundToInt()},${position.y.roundToInt()},${position.z.roundToInt()}"
}

internal fun resolvePipBoyLinkGaugeBars(
    status: PresenceStatus,
    simTelemetry: SimTelemetry,
): Int {
    val baseBars = when (status) {
        PresenceStatus.ONLINE -> 8
        PresenceStatus.AWAY, PresenceStatus.BUSY -> 5
    }
    if (!simTelemetry.hasLiveSample) return baseBars
    val lossPenalty = when {
        simTelemetry.packetLossRatio >= 0.15f -> 4
        simTelemetry.packetLossRatio >= 0.05f -> 2
        simTelemetry.packetLossRatio > 0.02f -> 1
        else -> 0
    }
    val fps = simTelemetry.simFps
    val fpsPenalty = when {
        fps == null -> 0
        fps < 20f -> 3
        fps < 35f -> 1
        else -> 0
    }
    return (baseBars - lossPenalty - fpsPenalty).coerceIn(1, 8)
}
