package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.BadgedTabIcon
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.themedLiquidGlass

/**
 * Non-blocking, pointer-transparent CRT phosphor scanline and subtle vignette overlay
 * used by [PipBoyConsoleShell] and Appearance Studio live previews when [enabled] is true.
 * Uses strictly low-opacity drawing so text readability and WCAG AA contrast remain crisp.
 */
@Composable
fun CrtScanlineOverlay(
    modifier: Modifier = Modifier,
    enabled: Boolean = LocalCrtEffectsEnabled.current,
) {
    if (!enabled) return
    val cs = MaterialTheme.colorScheme
    val isLight = LocalLinkpoint.current.isLight
    val lineColor = if (isLight) {
        cs.primary.copy(alpha = 0.045f)
    } else {
        Color.Black.copy(alpha = 0.14f)
    }
    val glowColor = cs.primary.copy(alpha = if (isLight) 0.03f else 0.045f)
    val vignetteEdge = if (isLight) cs.onSurface.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.22f)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("pipboy_crt_scanline_overlay"),
    ) {
        val stepPx = 3.dp.toPx().coerceAtLeast(3f)
        val strokePx = 1.dp.toPx().coerceAtLeast(1f)
        var y = 0f
        while (y < size.height) {
            drawLine(
                color = lineColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = strokePx,
            )
            y += stepPx
        }
        // Subtle phosphor glow + soft CRT bezel vignette at corners
        val radius = maxOf(size.width, size.height) * 0.78f
        if (radius > 1f) {
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to glowColor,
                        0.68f to Color.Transparent,
                        1.0f to vignetteEdge,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.45f),
                    radius = radius,
                ),
            )
        }
    }
}

/**
 * 9. Pip-Boy: authentic wrist-console CRT shell with notched top category tabs,
 * monospace bracketed headers, bottom segmented telemetry bar, and optional CRT scanline overlay.
 */
@Composable
internal fun PipBoyConsoleShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedDestination: NavDestination,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val crtEnabled = LocalCrtEffectsEnabled.current
    val presence by host.session.presenceConfig.collectAsState()
    val state = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = balance,
        selectedDestination = selectedDestination,
        isWide = isWide,
        snack = snack,
        host = host,
        onSelectDestination = onSelectDestination,
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_pipboy_root"),
    ) {
        Row(Modifier.fillMaxSize()) {
            if (isWide) {
                Column(
                    modifier = Modifier
                        .width(118.dp)
                        .fillMaxHeight()
                        .background(cs.surface)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(vertical = 8.dp, horizontal = 6.dp)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup()
                        .testTag("shell_pipboy_rail"),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.shell_design_pack_pip_os),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    HorizontalDivider(thickness = 1.5.dp, color = cs.primary.copy(alpha = 0.7f))
                    NavDestination.ALL_ITEMS.forEach { d ->
                        val active = selectedDestination == d
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (active) cs.primaryContainer.copy(alpha = 0.65f) else Color.Transparent)
                                .border(
                                    width = if (active) 1.5.dp else 1.dp,
                                    color = if (active) cs.primary else cs.outlineVariant,
                                    shape = RoundedCornerShape(2.dp),
                                )
                                .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .testTag("nav_tab_${d.testTagKey}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            BadgedTabIcon(
                                badgeCount = d.badgeCount(LocalTabBadges.current),
                                tag = "nav_badge_${d.testTagKey}",
                            ) {
                                Icon(
                                    imageVector = d.icon,
                                    contentDescription = null,
                                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Text(
                                text = stringResource(d.railLabelRes).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                VerticalDivider(thickness = 1.5.dp, color = cs.primary.copy(alpha = 0.65f))
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = cs.background,
                showErrorBannerInBody = true,
                topBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .statusBarsPadding(),
                    ) {
                        // Top phosphor bezel hairline + status row
                        HorizontalDivider(thickness = 1.5.dp, color = cs.primary)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "[ $title ]",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HeaderActionIcons(state)
                        }
                        // Signature Pip-Boy notched top category tab bar (mobile)
                        if (!isWide) {
                            val borderColor = cs.primary
                            val tabBg = cs.background
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .selectableGroup()
                                    .drawBehind {
                                        val stroke = 1.5.dp.toPx()
                                        drawLine(
                                            color = borderColor.copy(alpha = 0.75f),
                                            start = Offset(0f, size.height - stroke / 2f),
                                            end = Offset(size.width, size.height - stroke / 2f),
                                            strokeWidth = stroke,
                                        )
                                    }
                                    .padding(horizontal = 6.dp)
                                    .testTag("shell_pipboy_top_tabs"),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                NavDestination.COMPACT_ITEMS.forEach { d ->
                                    val active = selectedDestination.compactSelection() == d
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                                            .drawBehind {
                                                if (active) {
                                                    val s = 1.5.dp.toPx()
                                                    // Fill notched tab opening into console screen
                                                    drawRect(
                                                        color = tabBg,
                                                        topLeft = Offset(0f, 4.dp.toPx()),
                                                        size = Size(size.width, size.height - 4.dp.toPx()),
                                                    )
                                                    // Left, top, and right rising notch borders
                                                    val topY = 4.dp.toPx()
                                                    drawLine(borderColor, Offset(s / 2f, size.height), Offset(s / 2f, topY), s)
                                                    drawLine(borderColor, Offset(0f, topY), Offset(size.width, topY), s)
                                                    drawLine(borderColor, Offset(size.width - s / 2f, topY), Offset(size.width - s / 2f, size.height), s)
                                                }
                                            }
                                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                            .padding(horizontal = 10.dp, vertical = 10.dp)
                                            .testTag("nav_tab_${d.testTagKey}"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(
                                                text = stringResource(d.labelRes).uppercase(),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                letterSpacing = 1.1.sp,
                                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                                maxLines = 1,
                                            )
                                            LinkpointBadge(
                                                count = d.badgeCount(LocalTabBadges.current),
                                                tag = "nav_badge_${d.testTagKey}",
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            HorizontalDivider(thickness = 1.5.dp, color = cs.primary.copy(alpha = 0.7f))
                        }
                    }
                },
                bottomBar = {
                    if (!isWide) {
                        Surface(
                            color = cs.surface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shell_pipboy_telemetry_bar"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding(),
                            ) {
                                HorizontalDivider(thickness = 1.5.dp, color = cs.primary.copy(alpha = 0.8f))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PipBoyTelemetryCell(
                                        label = "MOD",
                                        value = stringResource(selectedDestination.railLabelRes).uppercase(),
                                        modifier = Modifier.weight(1f),
                                    )
                                    PipBoyLinkGaugeCell(
                                        statusLabel = presence.status.label.uppercase(),
                                        modifier = Modifier.weight(1.15f),
                                    )
                                    PipBoyTelemetryCell(
                                        label = "L$",
                                        value = balance.removePrefix("L$").trim().ifBlank { "—" },
                                        modifier = Modifier.weight(0.9f),
                                    )
                                    PipBoyTelemetryCell(
                                        label = "CRT",
                                        value = if (crtEnabled) "ON" else "OFF",
                                        modifier = Modifier.weight(0.75f),
                                    )
                                }
                            }
                        }
                    }
                },
                content = content,
            )
        }
        CrtScanlineOverlay(enabled = crtEnabled)
    }
}

@Composable
private fun PipBoyTelemetryCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .background(cs.primaryContainer.copy(alpha = 0.28f), RoundedCornerShape(2.dp))
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(2.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
            color = cs.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = cs.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PipBoyLinkGaugeCell(
    statusLabel: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val filledBars = if (statusLabel.contains("AWAY") || statusLabel.contains("BUSY")) 5 else 8
    Column(
        modifier = modifier
            .background(cs.primaryContainer.copy(alpha = 0.28f), RoundedCornerShape(2.dp))
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(2.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.shell_design_pack_link),
                style = MaterialTheme.typography.labelSmall,
                fontSize = 8.sp,
                color = cs.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (i in 0 until 8) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(
                            if (i < filledBars) cs.primary else cs.primary.copy(alpha = 0.18f),
                        ),
                )
            }
        }
    }
}

/**
 * 10. Stargate Command: angular tactical shell crowned by a 7-chevron telemetry strip
 * with active chevron lock indicator and geometric bottom/side navigation.
 */
@Composable
internal fun StargateCommandShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedDestination: NavDestination,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activeChevronIndex = selectedDestination.ordinal % 7
    val state = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = balance,
        selectedDestination = selectedDestination,
        isWide = isWide,
        snack = snack,
        host = host,
        onSelectDestination = onSelectDestination,
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_stargate_root"),
    ) {
        if (isWide) {
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .background(cs.surfaceContainerLow)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(vertical = 8.dp, horizontal = 6.dp)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup()
                    .testTag("shell_stargate_rail"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.shell_design_pack_sgc),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    color = cs.primary,
                )
                HorizontalDivider(color = cs.primary.copy(alpha = 0.55f))
                NavDestination.ALL_ITEMS.forEach { d ->
                    val active = selectedDestination == d
                    val chamferShape = ChamferedCornerShape(6.dp)
                    Surface(
                        shape = chamferShape,
                        color = if (active) cs.primaryContainer.copy(alpha = 0.72f) else cs.surfaceContainer,
                        border = BorderStroke(
                            width = if (active) 1.5.dp else 1.dp,
                            color = if (active) cs.primary else cs.outlineVariant.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clip(chamferShape)
                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                            .testTag("nav_tab_${d.testTagKey}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            BadgedTabIcon(
                                badgeCount = d.badgeCount(LocalTabBadges.current),
                                tag = "nav_badge_${d.testTagKey}",
                            ) {
                                Icon(
                                    imageVector = d.icon,
                                    contentDescription = null,
                                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Text(
                                text = stringResource(d.railLabelRes).uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            VerticalDivider(thickness = 1.25.dp, color = cs.primary.copy(alpha = 0.45f))
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            showErrorBannerInBody = true,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerLow)
                        .statusBarsPadding(),
                ) {
                    // 7-chevron telemetry strip + technical coordinate lock readout
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StargateChevronStrip(
                            activeChevron = activeChevronIndex,
                            modifier = Modifier
                                .weight(1f)
                                .height(10.dp),
                        )
                        Text(
                            text = stringResource(R.string.shell_design_pack_chv_0_locked, activeChevronIndex + 1),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            color = cs.primary,
                            maxLines = 1,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.4.sp,
                                color = cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.shell_design_pack_chevron, activeChevronIndex + 1, subtitle.uppercase()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HeaderActionIcons(state)
                    }
                    HorizontalDivider(thickness = 1.25.dp, color = cs.primary.copy(alpha = 0.55f))
                }
            },
            bottomBar = {
                if (!isWide) {
                    Surface(
                        color = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shell_stargate_dock"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding(),
                        ) {
                            HorizontalDivider(thickness = 1.25.dp, color = cs.primary.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                NavDestination.COMPACT_ITEMS.forEach { d ->
                                    val active = selectedDestination.compactSelection() == d
                                    val tabShape = ChamferedCornerShape(5.dp)
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 52.dp)
                                            .clip(tabShape)
                                            .background(if (active) cs.primaryContainer.copy(alpha = 0.65f) else Color.Transparent)
                                            .border(
                                                width = if (active) 1.25.dp else 0.75.dp,
                                                color = if (active) cs.primary else cs.outlineVariant.copy(alpha = 0.4f),
                                                shape = tabShape,
                                            )
                                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                            .padding(vertical = 6.dp, horizontal = 2.dp)
                                            .testTag("nav_tab_${d.testTagKey}"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(if (active) 18.dp else 8.dp)
                                                    .height(2.5.dp)
                                                    .background(if (active) cs.primary else cs.outlineVariant.copy(alpha = 0.45f)),
                                            )
                                            BadgedTabIcon(
                                                badgeCount = d.badgeCount(LocalTabBadges.current),
                                                tag = "nav_badge_${d.testTagKey}",
                                            ) {
                                                Icon(
                                                    imageVector = d.icon,
                                                    contentDescription = null,
                                                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                            Text(
                                                text = stringResource(d.labelRes).uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 9.sp,
                                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                color = if (active) cs.primary else cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

@Composable
private fun StargateChevronStrip(
    activeChevron: Int,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Canvas(modifier = modifier) {
        val count = 7
        val gap = 6.dp.toPx()
        val segWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(8f)
        for (i in 0 until count) {
            val left = i * (segWidth + gap)
            val isLocked = i == activeChevron
            val isEngaged = i < activeChevron
            val color = when {
                isLocked -> cs.primary
                isEngaged -> cs.secondary.copy(alpha = 0.7f)
                else -> cs.outlineVariant.copy(alpha = 0.45f)
            }
            val tip = 4.dp.toPx().coerceAtMost(segWidth * 0.25f)
            val path = Path().apply {
                moveTo(left + tip, 0f)
                lineTo(left + segWidth - tip, 0f)
                lineTo(left + segWidth, size.height)
                lineTo(left, size.height)
                close()
            }
            drawPath(path = path, color = color)
        }
    }
}

/**
 * 11. Liquid Glass: luminous floating frosted capsule canopy & bottom navigation island
 * backed by AGSL Fresnel refraction shaders on API 33+ (with smooth specular glass fallback
 * on API 26–32 and full support for the user's Glass Effects toggle).
 */
@Composable
internal fun LiquidGlassShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedDestination: NavDestination,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val state = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = balance,
        selectedDestination = selectedDestination,
        isWide = isWide,
        snack = snack,
        host = host,
        onSelectDestination = onSelectDestination,
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_liquid_glass_root"),
    ) {
        if (isWide) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(84.dp)
                        .fillMaxHeight()
                        .themedLiquidGlass(
                            cornerRadius = 28.dp,
                            alpha = 0.78f,
                            refractionStrength = 1.0f,
                        )
                        .border(1.dp, cs.outlineVariant, RoundedCornerShape(28.dp))
                        .testTag("shell_liquid_glass_rail"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp, horizontal = 6.dp)
                            .selectableGroup(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        NavDestination.ALL_ITEMS.forEach { d ->
                            val active = selectedDestination == d
                            val pillShape = RoundedCornerShape(20.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 52.dp)
                                    .then(
                                        if (active) {
                                            Modifier
                                                .clip(pillShape)
                                                .background(cs.primaryContainer.copy(alpha = 0.85f))
                                                .border(
                                                    1.dp,
                                                    cs.outlineVariant,
                                                    pillShape,
                                                )
                                        } else {
                                            Modifier.clip(pillShape)
                                        },
                                    )
                                    .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                    .padding(vertical = 6.dp, horizontal = 4.dp)
                                    .testTag("nav_tab_${d.testTagKey}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                BadgedTabIcon(
                                    badgeCount = d.badgeCount(LocalTabBadges.current),
                                    tag = "nav_badge_${d.testTagKey}",
                                ) {
                                    Icon(
                                        imageVector = d.icon,
                                        contentDescription = null,
                                        tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Text(
                                    text = stringResource(d.railLabelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            showErrorBannerInBody = true,
            topBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .themedLiquidGlass(
                                cornerRadius = 24.dp,
                                alpha = 0.80f,
                                refractionStrength = 1.0f,
                            )
                            .border(1.dp, cs.outlineVariant, RoundedCornerShape(24.dp))
                            .testTag("shell_liquid_glass_topbar"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HeaderActionIcons(state)
                        }
                    }
                }
            },
            bottomBar = {
                if (!isWide) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("shell_liquid_glass_dock"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .themedLiquidGlass(
                                    cornerRadius = 28.dp,
                                    alpha = 0.82f,
                                    refractionStrength = 1.1f,
                                )
                                .border(1.dp, cs.outlineVariant, RoundedCornerShape(28.dp)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 5.dp)
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                NavDestination.COMPACT_ITEMS.forEach { d ->
                                    val active = selectedDestination.compactSelection() == d
                                    val pillShape = RoundedCornerShape(22.dp)
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .then(
                                                if (active) {
                                                    Modifier
                                                        .clip(pillShape)
                                                        .background(cs.primaryContainer.copy(alpha = 0.85f))
                                                        .border(
                                                            1.dp,
                                                            cs.outlineVariant,
                                                            pillShape,
                                                        )
                                                } else {
                                                    Modifier.clip(pillShape)
                                                },
                                            )
                                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                            .padding(vertical = 6.dp, horizontal = 2.dp)
                                            .testTag("nav_tab_${d.testTagKey}"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        BadgedTabIcon(
                                            badgeCount = d.badgeCount(LocalTabBadges.current),
                                            tag = "nav_badge_${d.testTagKey}",
                                        ) {
                                            Icon(
                                                imageVector = d.icon,
                                                contentDescription = null,
                                                tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                                modifier = Modifier.size(19.dp),
                                            )
                                        }
                                        Text(
                                            text = stringResource(d.labelRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            content = content,
        )
    }
}

/**
 * 12. Material 3 Expressive: bold tactile M3 NavigationBar/Rail with oversized pill
 * active indicators, expressive typography, and sculpted tonal surface contrast.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun M3ExpressiveShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedDestination: NavDestination,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectDestination: (NavDestination) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val state = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = balance,
        selectedDestination = selectedDestination,
        isWide = isWide,
        snack = snack,
        host = host,
        onSelectDestination = onSelectDestination,
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = onOpenMyProfile,
        onOpenAppearance = onOpenAppearance,
        onLogout = onLogout,
    )

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.surfaceContainerLow)
            .testTag("shell_m3_expressive_root"),
    ) {
        if (isWide) {
            NavigationRail(
                containerColor = cs.surfaceContainer,
                contentColor = cs.onSurface,
                modifier = Modifier.testTag("shell_m3_expressive_rail"),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(8.dp))
                    NavDestination.ALL_ITEMS.forEach { d ->
                        val active = selectedDestination == d
                        val badgeCount = d.badgeCount(LocalTabBadges.current)
                        NavigationRailItem(
                            selected = active,
                            onClick = { onSelectDestination(d) },
                            icon = {
                                BadgedTabIcon(
                                    badgeCount = badgeCount,
                                    tag = "nav_badge_${d.testTagKey}",
                                ) {
                                    Icon(d.icon, contentDescription = null)
                                }
                            },
                            label = {
                                Text(
                                    text = stringResource(d.railLabelRes),
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = cs.onPrimaryContainer,
                                selectedTextColor = cs.primary,
                                indicatorColor = cs.primaryContainer,
                                unselectedIconColor = cs.onSurfaceVariant,
                                unselectedTextColor = cs.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("nav_tab_${d.testTagKey}"),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.surfaceContainerLow,
            showErrorBannerInBody = true,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = cs.surfaceContainerLow,
                        titleContentColor = cs.onSurface,
                    ),
                    title = {
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    actions = {
                        HeaderActionIcons(state)
                    },
                )
            },
            bottomBar = {
                if (!isWide) {
                    NavigationBar(
                        containerColor = cs.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                        modifier = Modifier.testTag("shell_m3_expressive_dock"),
                    ) {
                        NavDestination.COMPACT_ITEMS.forEach { d ->
                            val active = selectedDestination.compactSelection() == d
                            val badgeCount = d.badgeCount(LocalTabBadges.current)
                            NavigationBarItem(
                                selected = active,
                                onClick = { onSelectDestination(d) },
                                icon = {
                                    BadgedTabIcon(
                                        badgeCount = badgeCount,
                                        tag = "nav_badge_${d.testTagKey}",
                                    ) {
                                        Icon(d.icon, contentDescription = null)
                                    }
                                },
                                label = {
                                    Text(
                                        text = stringResource(d.labelRes),
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = cs.onPrimaryContainer,
                                    selectedTextColor = cs.primary,
                                    indicatorColor = cs.primaryContainer,
                                    unselectedIconColor = cs.onSurfaceVariant,
                                    unselectedTextColor = cs.onSurfaceVariant,
                                ),
                                modifier = Modifier
                                    .semantics { selected = active }
                                    .testTag("nav_tab_${d.testTagKey}"),
                            )
                        }
                    }
                }
            },
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = cs.background,
                modifier = Modifier.fillMaxSize(),
            ) {
                content()
            }
        }
    }
}
