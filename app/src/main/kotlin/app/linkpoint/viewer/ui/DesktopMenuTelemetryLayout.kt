package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks

internal val DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH: Dp
    get() = CanonicalLayoutPacks.STARGATE_TELEMETRY.desktopMenuStripWideWidth
internal val DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH: Dp
    get() = CanonicalLayoutPacks.STARGATE_TELEMETRY.desktopMenuReadoutMaxWidth
private val DESKTOP_MENU_TELEMETRY_WIDE_BREAKPOINT = 960.dp
private val DESKTOP_MENU_TELEMETRY_MEDIUM_BREAKPOINT = 760.dp
private val DESKTOP_MENU_TELEMETRY_COMPACT_BREAKPOINT = 640.dp
private val DESKTOP_MENU_TELEMETRY_TIGHT_BREAKPOINT = 560.dp
internal val DESKTOP_MENU_REGION_WIDE_MAX_WIDTH = 180.dp
private val DESKTOP_MENU_REGION_MEDIUM_MAX_WIDTH = 128.dp
private val DESKTOP_MENU_REGION_COMPACT_MAX_WIDTH = 96.dp
private val DESKTOP_MENU_REGION_TIGHT_MAX_WIDTH = 88.dp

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
)

/**
 * Computes responsive Stargate chevron telemetry visibility and widths inside [DesktopMenuBar]
 * so `stargate_chevron_readout` collapses first on constrained widths or elevated font scales
 * and the chevron strip collapses on tight widths before trailing desktop menus clip.
 */
internal fun resolveDesktopMenuStargateTelemetryLayout(
    menuBarWidth: Dp,
    fontScale: Float = 1f,
): DesktopMenuStargateTelemetryLayout {
    val telemetry = CanonicalLayoutPacks.STARGATE_TELEMETRY
    val effectiveWidth = (menuBarWidth.value / fontScale.coerceAtLeast(1f)).dp
    return when {
        effectiveWidth >= telemetry.desktopMenuReadoutBreakpoint -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = true,
            stripWidth = telemetry.desktopMenuStripWideWidth,
            readoutMaxWidth = telemetry.desktopMenuReadoutMaxWidth,
        )

        effectiveWidth >= telemetry.desktopMenuMediumBreakpoint -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = telemetry.desktopMenuStripMediumWidth,
            readoutMaxWidth = 0.dp,
        )

        effectiveWidth >= telemetry.desktopMenuStripMinBreakpoint -> DesktopMenuStargateTelemetryLayout(
            showChevronStrip = true,
            showReadout = false,
            stripWidth = telemetry.desktopMenuStripCompactWidth,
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
 * on tight widths, and always retains interactive Balance and Theme Studio triggers.
 */
internal fun resolveDesktopMenuTelemetryLayout(
    menuBarWidth: Dp,
    fontScale: Float = 1f,
): DesktopMenuTelemetryLayout {
    val effectiveWidth = (menuBarWidth.value / fontScale.coerceAtLeast(1f)).dp
    val stargate = resolveDesktopMenuStargateTelemetryLayout(
        menuBarWidth = menuBarWidth,
        fontScale = fontScale,
    )
    return when {
        effectiveWidth >= DESKTOP_MENU_TELEMETRY_WIDE_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_WIDE_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_MEDIUM_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_MEDIUM_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_COMPACT_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_COMPACT_MAX_WIDTH,
            showRegion = true,
            showFps = true,
            showClock = true,
            stargate = stargate,
        )

        effectiveWidth >= DESKTOP_MENU_TELEMETRY_TIGHT_BREAKPOINT -> DesktopMenuTelemetryLayout(
            regionMaxWidth = DESKTOP_MENU_REGION_TIGHT_MAX_WIDTH,
            showRegion = true,
            showFps = false,
            showClock = false,
            stargate = stargate,
        )

        else -> DesktopMenuTelemetryLayout(
            regionMaxWidth = 0.dp,
            showRegion = false,
            showFps = false,
            showClock = false,
            stargate = stargate,
        )
    }
}
