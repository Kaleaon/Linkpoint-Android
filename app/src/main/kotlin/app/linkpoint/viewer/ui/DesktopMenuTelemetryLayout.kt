package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH = 96.dp
private val DESKTOP_MENU_STARGATE_READOUT_BREAKPOINT = 960.dp
private val DESKTOP_MENU_STARGATE_MEDIUM_BREAKPOINT = 700.dp
private val DESKTOP_MENU_STARGATE_STRIP_MIN_BREAKPOINT = 560.dp
private val DESKTOP_MENU_STARGATE_STRIP_MEDIUM_WIDTH = 76.dp
private val DESKTOP_MENU_STARGATE_STRIP_COMPACT_WIDTH = 64.dp
internal val DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH = 224.dp
private val DESKTOP_MENU_TELEMETRY_WIDE_BREAKPOINT = 960.dp
private val DESKTOP_MENU_TELEMETRY_MEDIUM_BREAKPOINT = 760.dp
private val DESKTOP_MENU_TELEMETRY_COMPACT_BREAKPOINT = 640.dp
private val DESKTOP_MENU_TELEMETRY_TIGHT_BREAKPOINT = 560.dp
internal val DESKTOP_MENU_REGION_WIDE_MAX_WIDTH = 180.dp
private val DESKTOP_MENU_REGION_MEDIUM_MAX_WIDTH = 128.dp
private val DESKTOP_MENU_REGION_COMPACT_MAX_WIDTH = 96.dp
private val DESKTOP_MENU_REGION_TIGHT_MAX_WIDTH = 88.dp
private val DESKTOP_MENU_UNREAD_TRIGGER_WIDTH_RESERVE = 72.dp

internal data class DesktopMenuStargateTelemetryLayout(
    val showChevronStrip: Boolean,
    val showReadout: Boolean,
    val stripWidth: Dp,
    val readoutMaxWidth: Dp,
)

internal data class DesktopMenuTelemetryLayout(
    val regionMaxWidth: Dp,
    val showRegion: Boolean,
    val showFps: Boolean,
    val showClock: Boolean,
    val stargate: DesktopMenuStargateTelemetryLayout,
    val showUnreadTrigger: Boolean = false,
)

/**
 * Computes responsive Stargate chevron telemetry visibility and widths inside [DesktopMenuBar]
 * so `stargate_chevron_readout` collapses first on constrained widths or elevated font scales
 * and the chevron strip collapses on tight widths before trailing desktop menus clip.
 */
internal fun resolveDesktopMenuStargateTelemetryLayout(
    menuBarWidth: Dp,
    fontScale: Float = 1f,
    reservedWidth: Dp = 0.dp,
): DesktopMenuStargateTelemetryLayout {
    val effectiveWidth = ((menuBarWidth.value / fontScale.coerceAtLeast(1f)) - reservedWidth.value)
        .coerceAtLeast(0f)
        .dp
    return when {
        effectiveWidth >= DESKTOP_MENU_STARGATE_READOUT_BREAKPOINT -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = true,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH,
            readoutMaxWidth = DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH,
        )

        effectiveWidth >= DESKTOP_MENU_STARGATE_MEDIUM_BREAKPOINT -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_MEDIUM_WIDTH,
            readoutMaxWidth = 0.dp,
        )

        effectiveWidth >= DESKTOP_MENU_STARGATE_STRIP_MIN_BREAKPOINT -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = DESKTOP_MENU_STARGATE_STRIP_COMPACT_WIDTH,
            readoutMaxWidth = 0.dp,
        )

        else -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = false,
            showReadout = false,
            stripWidth = 0.dp,
            readoutMaxWidth = 0.dp,
        )
    }
}

/**
 * Computes progressive width-aware compaction for [DesktopMenuTelemetryStrip] based on available
 * menu bar width and effective [fontScale]. Narrows `desktop_status_region` first, hides
 * `desktop_status_fps` and `desktop_status_clock` next, collapses Stargate telemetry and region
 * on tight widths, and always retains interactive Balance, Unread hub (when active), and Theme
 * Studio triggers.
 */
internal fun resolveDesktopMenuTelemetryLayout(
    menuBarWidth: Dp,
    fontScale: Float = 1f,
    hasUnreadTrigger: Boolean = false,
): DesktopMenuTelemetryLayout {
    val reservedWidth = if (hasUnreadTrigger) DESKTOP_MENU_UNREAD_TRIGGER_WIDTH_RESERVE else 0.dp
    val effectiveWidth = ((menuBarWidth.value / fontScale.coerceAtLeast(1f)) - reservedWidth.value)
        .coerceAtLeast(0f)
        .dp
    val stargate = resolveDesktopMenuStargateTelemetryLayout(
        menuBarWidth = menuBarWidth,
        fontScale = fontScale,
        reservedWidth = reservedWidth,
    )
    return when {
        effectiveWidth >= DESKTOP_MENU_TELEMETRY_WIDE_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_WIDE_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
            showUnreadTrigger = hasUnreadTrigger,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_MEDIUM_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_MEDIUM_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
            showUnreadTrigger = hasUnreadTrigger,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_COMPACT_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_COMPACT_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
            showUnreadTrigger = hasUnreadTrigger,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_TIGHT_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_TIGHT_MAX_WIDTH,
            showRegion = true,
            showFps = false,
            showClock = false,
            stargate = stargate,
            showUnreadTrigger = hasUnreadTrigger,
        )

        else -> DesktopMenuTelemetryLayout(
            regionMaxWidth = 0.dp,
            showRegion = false,
            showFps = false,
            showClock = false,
            stargate = stargate,
            showUnreadTrigger = hasUnreadTrigger,
        )
    }
}
