package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.DesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.TelemetryPausedBadge
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun shouldShowDesktopMenuUnreadTrigger(
    navChrome: NavChrome,
    moreBadgeCount: Int,
): Boolean = moreBadgeCount > 0 &&
    navChrome != NavChrome.WIN95_CLASSIC &&
    navChrome != NavChrome.FRUTIGER_AERO

fun shouldShowDesktopMenuClock(navChrome: NavChrome): Boolean = navChrome != NavChrome.WIN95_CLASSIC

@Composable
fun DesktopMenuTelemetryStrip(
    state: ShellChromeState,
    barColors: DesktopBarForegroundColors? = null,
    surfaceBackground: Color = MaterialTheme.colorScheme.surfaceContainer,
    menuBarWidth: Dp? = null,
    stargateTelemetryLayout: DesktopMenuStargateTelemetryLayout? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val isStargateCommand = state.layout.navChrome == NavChrome.STARGATE_COMMAND
    val moreBadgeCount = state.badgeCount(NavDestination.MORE)
    val showUnreadTrigger = shouldShowDesktopMenuUnreadTrigger(
        navChrome = state.layout.navChrome,
        moreBadgeCount = moreBadgeCount,
    )
    val telemetryLayout = menuBarWidth?.let { width ->
        resolveDesktopMenuTelemetryLayout(
            menuBarWidth = width,
            fontScale = currentEffectiveFontScale(),
            hasUnreadTrigger = showUnreadTrigger,
        )
    }
    val telemetry = state.telemetry
    val telemetryPause = LocalTelemetryPauseController.current
    val isTelemetryPaused = telemetryPause.isPaused
    val isConnected = telemetry?.connectionState == ConnectionState.CONNECTED
    val regionName = telemetry?.regionName?.trim()?.takeIf { it.isNotEmpty() && isConnected } ?: "—"
    val maturity = telemetry?.regionMaturity?.trim()?.takeIf { it.isNotEmpty() && isConnected }
    val regionText = if (maturity != null) "$regionName [$maturity]" else regionName
    val fpsValue = telemetry?.fps?.takeIf { it > 0 && isConnected }
    val fpsText = stringResource(ViewerResourceBridge.stringResByName("world_lag_meter_fps_value", "%1\$s FPS"), fpsValue?.toString() ?: "—")
    val balanceLabel = state.balance.ifBlank { stringResource(ViewerResourceBridge.stringResByName("commerce_linden_placeholder", "L\$ —")) }
    val clockLabel = state.desktopChrome.clockText.ifBlank { "—" }

    val balanceColor = barColors?.accentText ?: cs.primary
    val regionColor = barColors?.primaryText ?: cs.onSurface
    val secondaryTelemetryColor = barColors?.secondaryText ?: cs.onSurfaceVariant

    val isSharpBevel = LookResolver.isSharpBevel(look)
    val controlShape = LookResolver.resolveDesktopMenuBarChrome(
        desktopAdaptation = look.desktopAdaptation,
        isSharpBevel = isSharpBevel,
        isChamfer = look.look.card == CardStyle.CHAMFER,
        flatOverlayChrome = look.flatOverlayChrome,
        chamferMode = look.chamferMode,
    ).controlShape
    val showRegion = telemetryLayout?.showRegion ?: true
    val regionMaxWidth = telemetryLayout?.regionMaxWidth ?: DESKTOP_MENU_REGION_WIDE_MAX_WIDTH
    val showFps = telemetryLayout?.showFps ?: true
    val showClock = (telemetryLayout?.showClock ?: true) && shouldShowDesktopMenuClock(state.layout.navChrome)
    val showUnreadButton = telemetryLayout?.showUnreadTrigger ?: showUnreadTrigger
    Row(
        modifier = Modifier
            .testTag("desktop_menu_status_strip"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (isStargateCommand) {
            val resolvedStargateLayout = stargateTelemetryLayout
                ?: telemetryLayout?.stargate
                ?: DesktopMenuStargateTelemetryLayout(
                    showChevronStrip = true,
                    showReadout = true,
                    stripWidth = DESKTOP_MENU_STARGATE_STRIP_WIDE_WIDTH,
                    readoutMaxWidth = DESKTOP_MENU_STARGATE_READOUT_MAX_WIDTH,
                )
            val stargateColors = stargateTacticalColors(
                colorScheme = cs,
                surfaceBackground = surfaceBackground,
                highContrast = look.highContrast,
            )
            val activeSector = StargateChevronSector.forDestination(state.selectedDestination)
            val sectorLabelUpper = stringResource(activeSector.labelRes).uppercase(activeLocale)
            val destinationLabel = localizedTabLabel(
                destination = state.selectedDestination,
                casing = ShellTabLabelCasing.DEFAULT,
                useRailLabel = true,
            )
            if (resolvedStargateLayout.showChevronStrip && resolvedStargateLayout.stripWidth > 0.dp) {
                StargateChevronStrip(
                    activeSector = activeSector,
                    destinationLabel = destinationLabel,
                    surfaceBackground = surfaceBackground,
                    highContrast = look.highContrast,
                    // Canvas is backed by a Spacer: a minimum-only height can
                    // leave its drawing height at zero. Give this graphic concrete
                    // bounds while still scaling its height with Large Type.
                    modifier = Modifier.size(
                        width = resolvedStargateLayout.stripWidth,
                        height = 10.dp * currentEffectiveFontScale().coerceAtLeast(1f),
                    ),
                )
            }
            if (resolvedStargateLayout.showReadout && resolvedStargateLayout.readoutMaxWidth > 0.dp) {
                Text(
                    text = stringResource(
                        ViewerResourceBridge.stringResByName("shell_design_pack_chv_0_locked", "CHV-0%1\$s · %2\$s // LOCKED"),
                        activeSector.chevronNumber,
                        sectorLabelUpper,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = stargateColors.labelColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = resolvedStargateLayout.readoutMaxWidth)
                        .testTag("stargate_chevron_readout"),
                )
            }
        }
        DesktopStatusActionButton(
            onClick = state.onOpenBalance,
            shape = controlShape,
            modifier = Modifier.testTag("desktop_status_balance"),
        ) {
            Text(
                text = balanceLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                fontWeight = FontWeight.SemiBold,
                color = balanceColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showRegion && regionMaxWidth > 0.dp) {
            Text(
                text = regionText,
                style = MaterialTheme.typography.labelSmall,
                color = regionColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = regionMaxWidth)
                    .testTag("desktop_status_region"),
            )
        }
        if (showFps) {
            Text(
                text = fpsText,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                color = secondaryTelemetryColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("desktop_status_fps"),
            )
        }
        if (isTelemetryPaused) {
            TelemetryPausedBadge(
                compact = true,
                modifier = Modifier.testTag("desktop_status_telemetry_paused_badge"),
            )
        }
        val pauseToggleCd = stringResource(
            if (isTelemetryPaused) {
                UiComponentsR.string.telemetry_resume_live_cd
            } else {
                UiComponentsR.string.telemetry_pause_live_cd
            },
        )
        val pauseToggleStateDesc = stringResource(
            if (isTelemetryPaused) {
                UiComponentsR.string.telemetry_state_paused
            } else {
                UiComponentsR.string.telemetry_state_live
            },
        )
        DesktopStatusActionButton(
            onClick = { telemetryPause.toggle() },
            active = isTelemetryPaused,
            shape = controlShape,
            modifier = Modifier
                .testTag("desktop_status_telemetry_pause_toggle")
                .semantics {
                    contentDescription = pauseToggleCd
                    toggleableState = ToggleableState(isTelemetryPaused)
                    stateDescription = pauseToggleStateDesc
                },
        ) {
            Icon(
                imageVector = if (isTelemetryPaused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                contentDescription = null,
                tint = if (isTelemetryPaused) balanceColor else secondaryTelemetryColor,
                modifier = Modifier.size(16.dp),
            )
        }
        if (showClock) {
            Text(
                text = clockLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                color = secondaryTelemetryColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("desktop_status_clock"),
            )
        }
        if (showUnreadButton) {
            val moreLabel = stringResource(NavDestination.MORE.labelRes)
            DesktopStatusActionButton(
                onClick = { state.onSelectDestination(NavDestination.MORE) },
                shape = controlShape,
                modifier = Modifier.testTag("desktop_status_unread_trigger"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.hudChipIconGap),
                ) {
                    Icon(
                        imageVector = NavDestination.MORE.icon,
                        contentDescription = moreLabel,
                        tint = regionColor,
                        modifier = Modifier.size(16.dp),
                    )
                    ShellTabBadge(
                        count = moreBadgeCount,
                        destination = NavDestination.MORE,
                        active = state.isDestinationActive(NavDestination.MORE),
                    )
                }
            }
        }
        DesktopStatusActionButton(
            onClick = state.onOpenAppearance,
            shape = controlShape,
            modifier = Modifier.testTag("desktop_status_theme_trigger"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.ThemeStudio,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("shell_desktop_theme_studio", "Theme Studio")),
                tint = secondaryTelemetryColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
