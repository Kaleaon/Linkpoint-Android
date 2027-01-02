package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.DesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.DesktopStatusActionButton
import app.linkpoint.viewer.ui.components.LocalTelemetryPauseController
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.TelemetryPausedBadge
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun shouldShowDesktopMenuUnreadTrigger(
    navChrome: NavChrome,
    moreBadgeCount: Int,
): Boolean = moreBadgeCount > 0 &&
    navChrome != NavChrome.WIN95_CLASSIC &&
    navChrome != NavChrome.FRUTIGER_AERO

fun shouldShowDesktopMenuClock(navChrome: NavChrome): Boolean = navChrome != NavChrome.WIN95_CLASSIC

fun resolveDesktopPipBoyCrtStatus(
    rawCrtStatus: CrtStatus,
    crtEnabled: Boolean,
    selectedDestination: NavDestination,
): CrtStatus {
    val baseStatus = if (rawCrtStatus == CrtStatus.ON && !crtEnabled) CrtStatus.OFF else rawCrtStatus
    return if (baseStatus == CrtStatus.ON && selectedDestination == NavDestination.WORLD) {
        CrtStatus.SUPPRESSED_VIEWPORT
    } else {
        baseStatus
    }
}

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
    val isPipBoy = state.layout.navChrome == NavChrome.PIP_BOY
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
        layout = state.layout,
    ).controlShape
    val showRegion = telemetryLayout?.showRegion ?: true
    val regionMaxWidth = telemetryLayout?.regionMaxWidth ?: DESKTOP_MENU_REGION_WIDE_MAX_WIDTH
    val showFps = telemetryLayout?.showFps ?: true
    val showPipBoyCrtStatus = isPipBoy && (telemetryLayout?.showPipBoyCrtStatus ?: true)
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
        if (showPipBoyCrtStatus) {
            val pipBoyCrtStatus = resolveDesktopPipBoyCrtStatus(
                rawCrtStatus = LocalCrtStatus.current,
                crtEnabled = LocalCrtEffectsEnabled.current,
                selectedDestination = state.selectedDestination,
            )
            DesktopPipBoyCrtStatusChip(
                crtStatus = pipBoyCrtStatus,
                surfaceBackground = surfaceBackground,
                shape = controlShape,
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

@Composable
private fun DesktopPipBoyCrtStatusChip(
    crtStatus: CrtStatus,
    surfaceBackground: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val crtLabel = stringResource(ViewerResourceBridge.stringResByName("shell_pipboy_telemetry_crt", "CRT"))
    val crtValue = stringResource(
        when (crtStatus) {
            CrtStatus.ON -> ViewerResourceBridge.stringResByName("shell_state_on", "ON")
            CrtStatus.OFF -> ViewerResourceBridge.stringResByName("shell_state_off", "OFF")
            CrtStatus.PAUSED_POWER, CrtStatus.PAUSED_A11Y -> ViewerResourceBridge.stringResByName("shell_state_paused", "PAUSED")
            CrtStatus.SUPPRESSED_VIEWPORT -> ViewerResourceBridge.stringResByName("shell_state_3d_off", "3D OFF")
        },
    )
    val crtDescription = stringResource(
        when (crtStatus) {
            CrtStatus.ON -> ViewerResourceBridge.stringResByName("shell_crt_status_on_cd", "CRT scanlines on")
            CrtStatus.OFF -> ViewerResourceBridge.stringResByName("shell_crt_status_off_cd", "CRT scanlines off")
            CrtStatus.PAUSED_POWER -> ViewerResourceBridge.stringResByName("shell_crt_status_paused_power_cd", "CRT scanlines paused by battery or thermal policy")
            CrtStatus.PAUSED_A11Y -> ViewerResourceBridge.stringResByName("shell_crt_status_paused_a11y_cd", "CRT scanlines paused by High Contrast or reduced motion")
            CrtStatus.SUPPRESSED_VIEWPORT -> ViewerResourceBridge.stringResByName("shell_crt_status_suppressed_viewport_cd", "CRT scanlines off over 3D viewport")
        },
    )
    val opaqueSurface = surfaceBackground.copy(alpha = 1f)
    val chipBackground = ColorContrast.compositeOver(
        foreground = cs.subtleContainerTint(ContainerTone.PRIMARY, highContrast = look.highContrast),
        background = opaqueSurface,
    )
    val chipBorderColor = resolvePipBoyTacticalAccentColor(
        accentColor = if (crtStatus == CrtStatus.ON) cs.primary else cs.outline,
        surfaceBackground = opaqueSurface,
        highContrast = look.highContrast,
    )
    val chipTextColor = ColorContrast.ensureMinContrast(
        fg = if (crtStatus == CrtStatus.ON) cs.primary else cs.onSurfaceVariant,
        bg = chipBackground,
        minRatio = look.textFloor,
    )
    Box(
        modifier = modifier
            .background(color = chipBackground, shape = shape)
            .themedBorder(
                color = chipBorderColor,
                width = look.controlBorderWidth.coerceAtLeast(1.dp),
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = crtDescription
            }
            .padding(horizontal = density.compactSpacing, vertical = 2.dp)
            .testTag("desktop_status_crt"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$crtLabel: $crtValue",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = look.monoFontFamily,
                fontSize = metadataFontSize(10.sp),
                lineHeight = metadataLineHeight(10.sp, 14.sp),
            ),
            fontWeight = FontWeight.SemiBold,
            color = chipTextColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
