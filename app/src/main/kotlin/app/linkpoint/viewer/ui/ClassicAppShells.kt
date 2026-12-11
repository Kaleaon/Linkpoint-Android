package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.BadgedTabIcon
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.WinampEqVisualizer
import app.linkpoint.viewer.ui.components.XmbSilkWaveBackdrop
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.themedLiquidGlass

/**
 * 13. Winamp Classic: brushed gunmetal 3D beveled chassis, miniature grooved titlebar,
 * sunken LED digital readout with live 8-band spectrum EQ visualizer, and beveled transport dock.
 */
@Composable
internal fun WinampClassicShell(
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
    val lp = LocalLinkpoint.current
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
            .background(cs.surface)
            .testTag("shell_winamp_root"),
    ) {
        if (isWide) {
            Column(
                modifier = Modifier
                    .width(90.dp)
                    .fillMaxHeight()
                    .background(cs.surfaceContainerHigh)
                    .bevel3DFrame(sunken = false, doubleBevel = false)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup()
                    .testTag("shell_winamp_rail"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.shell_classic_app_playlist),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
                NavDestination.ALL_ITEMS.forEach { d ->
                    val active = selectedDestination == d
                    WinampTransportTabButton(
                        destination = d,
                        label = stringResource(d.railLabelRes),
                        active = active,
                        onClick = { onSelectDestination(d) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surfaceContainerHigh)
                        .bevel3DFrame(sunken = false, doubleBevel = false)
                        .statusBarsPadding(),
                ) {
                    ErrorRecoveryBanner(host)
                    // Miniature grooved Winamp titlebar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WinampGripLines(
                            color = cs.primary.copy(alpha = 0.55f),
                            modifier = Modifier.weight(1f).height(8.dp),
                        )
                        Text(
                            text = stringResource(R.string.shell_classic_app_linkpoint_winamp),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface,
                            maxLines = 1,
                        )
                        WinampGripLines(
                            color = cs.primary.copy(alpha = 0.55f),
                            modifier = Modifier.weight(1f).height(8.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("-", "^", "x").forEach { glyph ->
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .background(cs.surface)
                                        .bevel3DFrame(sunken = false, doubleBevel = false),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = glyph,
                                        fontSize = 8.sp,
                                        color = cs.onSurface,
                                        lineHeight = 9.sp,
                                    )
                                }
                            }
                        }
                    }

                    // Sunken LED digital readout strip with live 8-band EQ visualizer
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .background(cs.background)
                            .bevel3DFrame(sunken = true, doubleBevel = false)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WinampEqVisualizer(
                            modifier = Modifier
                                .width(52.dp)
                                .height(26.dp),
                            active = true,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            Text(
                                text = if (subtitle.isNotBlank()) "128KBPS · ${subtitle.uppercase()}" else "44KHZ · STEREO · ONLINE",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = lp.ok,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HeaderActionIcons(state)
                    }
                }
            },
            bottomBar = {
                if (!isWide) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerHigh)
                            .bevel3DFrame(sunken = false, doubleBevel = false)
                            .navigationBarsPadding()
                            .testTag("shell_winamp_dock"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            NavDestination.COMPACT_ITEMS.forEach { d ->
                                WinampTransportTabButton(
                                    destination = d,
                                    label = stringResource(d.labelRes),
                                    active = selectedDestination.compactSelection() == d,
                                    onClick = { onSelectDestination(d) },
                                    modifier = Modifier.weight(1f),
                                )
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
private fun WinampGripLines(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val y1 = size.height * 0.25f
        val y2 = size.height * 0.75f
        drawLine(color, Offset(0f, y1), Offset(size.width, y1), strokeWidth = 1.dp.toPx())
        drawLine(color.copy(alpha = color.alpha * 0.65f), Offset(0f, y2), Offset(size.width, y2), strokeWidth = 1.dp.toPx())
    }
}

@Composable
private fun WinampTransportTabButton(
    destination: NavDestination,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .background(if (active) cs.background else cs.surfaceContainer)
            .bevel3DFrame(sunken = active, doubleBevel = false)
            .selectable(selected = active, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 5.dp)
            .testTag("nav_tab_${destination.testTagKey}"),
        contentAlignment = Alignment.Center,
    ) {
        // Miniature Winamp LED power pip at top-left
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 3.dp, top = 2.dp)
                .size(width = 7.dp, height = 3.dp)
                .background(if (active) lp.ok else cs.outlineVariant.copy(alpha = 0.35f)),
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BadgedTabIcon(
                badgeCount = destination.badgeCount(LocalTabBadges.current),
                tag = "nav_badge_${destination.testTagKey}",
            ) {
                Icon(
                    imageVector = destination.icon,
                    contentDescription = null,
                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) cs.primary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 14. Windows 95 / 98 Classic: authentic chiseled 3D beveled desktop window frame,
 * vibrant royal titlebar, and iconic bottom Start taskbar with sunken active window tabs.
 */
@Composable
internal fun Win95ClassicShell(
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
            .background(cs.surface)
            .testTag("shell_win95_root"),
    ) {
        if (isWide) {
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .background(cs.surface)
                    .bevel3DFrame(sunken = false)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(6.dp)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup()
                    .testTag("shell_win95_rail"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                NavDestination.ALL_ITEMS.forEach { d ->
                    val active = selectedDestination == d
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .background(if (active) cs.surfaceContainerHigh else cs.surface)
                            .bevel3DFrame(sunken = active)
                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                            .padding(horizontal = 6.dp, vertical = 6.dp)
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
                                tint = if (active) cs.primary else cs.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = stringResource(d.railLabelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.surface)
                        .bevel3DFrame(sunken = false, doubleBevel = false)
                        .statusBarsPadding(),
                ) {
                    ErrorRecoveryBanner(host)
                    // Iconic Win95 vibrant titlebar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(cs.primary, cs.primary.copy(alpha = 0.85f)),
                                ),
                            )
                            .padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .background(cs.surface)
                                .bevel3DFrame(sunken = false, doubleBevel = false),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = selectedDestination.icon,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.shell_classic_app_linkpoint, title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onPrimary.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    // Classic beveled tool/action bar strip directly beneath titlebar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.shell_classic_app_file_view_world_help),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        HeaderActionIcons(state)
                    }
                }
            },
            bottomBar = {
                if (!isWide) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .bevel3DFrame(sunken = false, doubleBevel = false)
                            .navigationBarsPadding()
                            .testTag("shell_win95_taskbar"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .selectableGroup(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            // Classic Start button opening More hub
                            Row(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .background(cs.surface)
                                    .bevel3DFrame(sunken = selectedDestination.compactSelection() == NavDestination.MORE)
                                    .clickable(role = Role.Button) { onSelectDestination(NavDestination.MORE) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .testTag("win95_start_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.GridView,
                                    contentDescription = "Start menu",
                                    tint = cs.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "Start",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                )
                            }
                            NavDestination.COMPACT_ITEMS.forEach { d ->
                                val active = selectedDestination.compactSelection() == d
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .background(if (active) cs.surfaceContainerHigh else cs.surface)
                                        .bevel3DFrame(sunken = active, doubleBevel = false)
                                        .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                        .padding(horizontal = 2.dp, vertical = 4.dp)
                                        .testTag("nav_tab_${d.testTagKey}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    BadgedTabIcon(
                                        badgeCount = d.badgeCount(LocalTabBadges.current),
                                        tag = "nav_badge_${d.testTagKey}",
                                    ) {
                                        Icon(
                                            imageVector = d.icon,
                                            contentDescription = null,
                                            tint = if (active) cs.primary else cs.onSurface,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Text(
                                        text = stringResource(d.labelRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontSize = 9.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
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
 * 15. Frutiger Aero (Vista / 7 Glossy Glass): wet-glass 48% specular horizon reflection,
 * luminous aurora border aura, and glowing Aero Glass bottom taskbar.
 */
@Composable
internal fun FrutigerAeroShell(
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
    val glassEnabled = LocalGlassEffectsEnabled.current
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
            .testTag("shell_frutiger_aero_root"),
    ) {
        if (isWide) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                    .width(86.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(18.dp))
                    .frutigerAeroGloss(
                        base = cs.surfaceContainerHigh.copy(alpha = 0.86f),
                        accent = cs.primary,
                        highlight = Color.White,
                        cornerRadius = 18.dp,
                        glassEnabled = glassEnabled,
                    )
                    .testTag("shell_frutiger_aero_rail"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 10.dp, horizontal = 6.dp)
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    NavDestination.ALL_ITEMS.forEach { d ->
                        val active = selectedDestination == d
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .then(
                                    if (active) {
                                        Modifier.frutigerAeroGloss(
                                            base = cs.primaryContainer.copy(alpha = 0.88f),
                                            accent = cs.primary,
                                            highlight = Color.White,
                                            cornerRadius = 12.dp,
                                            glassEnabled = glassEnabled,
                                        )
                                    } else {
                                        Modifier
                                    },
                                )
                                .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                .padding(vertical = 6.dp, horizontal = 4.dp)
                                .testTag("nav_tab_${d.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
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

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    ErrorRecoveryBanner(host)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .frutigerAeroGloss(
                                base = cs.surfaceContainerHigh.copy(alpha = 0.88f),
                                accent = cs.primary,
                                highlight = Color.White,
                                cornerRadius = 16.dp,
                                glassEnabled = glassEnabled,
                            )
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Iconic glossy Vista/7 orb jewel
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .macAquaGel(base = cs.primary, highlight = Color.White, cornerRadius = 13.dp)
                                .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = selectedDestination.icon,
                                contentDescription = null,
                                tint = cs.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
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
            },
            bottomBar = {
                if (!isWide) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .frutigerAeroGloss(
                                base = cs.surfaceContainerHigh.copy(alpha = 0.88f),
                                accent = cs.primary,
                                highlight = Color.White,
                                cornerRadius = 18.dp,
                                glassEnabled = glassEnabled,
                            )
                            .testTag("shell_frutiger_aero_dock"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            NavDestination.COMPACT_ITEMS.forEach { d ->
                                val active = selectedDestination.compactSelection() == d
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 52.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .then(
                                            if (active) {
                                                Modifier.frutigerAeroGloss(
                                                    base = cs.primaryContainer.copy(alpha = 0.86f),
                                                    accent = cs.primary,
                                                    highlight = Color.White,
                                                    cornerRadius = 12.dp,
                                                    glassEnabled = glassEnabled,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                        .padding(vertical = 5.dp, horizontal = 2.dp)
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
                                            modifier = Modifier.size(18.dp),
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
                                    Box(
                                        modifier = Modifier
                                            .width(if (active) 20.dp else 0.dp)
                                            .height(2.5.dp)
                                            .clip(CircleShape)
                                            .background(if (active) cs.primary else Color.Transparent),
                                    )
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
 * 16. PSP XMB (Cross Media Bar): serene animated silk wave ribbons drifting behind an
 * unboxed floating horizontal category crossbar with glowing active focus halo.
 */
@Composable
internal fun PspXmbShell(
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
    val glassEnabled = LocalGlassEffectsEnabled.current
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
            .testTag("shell_psp_xmb_root"),
    ) {
        // Serene PSP XMB undulating silk wave ribbon atmosphere
        XmbSilkWaveBackdrop(animate = glassEnabled)

        Row(modifier = Modifier.fillMaxSize()) {
            if (isWide) {
                Column(
                    modifier = Modifier
                        .width(86.dp)
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(vertical = 16.dp, horizontal = 6.dp)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup()
                        .testTag("shell_psp_xmb_rail"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NavDestination.ALL_ITEMS.forEach { d ->
                        val active = selectedDestination == d
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                .padding(vertical = 4.dp)
                                .testTag("nav_tab_${d.testTagKey}"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            BadgedTabIcon(
                                badgeCount = d.badgeCount(LocalTabBadges.current),
                                tag = "nav_badge_${d.testTagKey}",
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (active) 36.dp else 28.dp)
                                        .clip(CircleShape)
                                        .background(if (active) cs.primary.copy(alpha = 0.24f) else Color.Transparent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = d.icon,
                                        contentDescription = null,
                                        tint = if (active) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.72f),
                                        modifier = Modifier.size(if (active) 24.dp else 19.dp),
                                    )
                                }
                            }
                            if (active) {
                                Text(
                                    text = stringResource(d.railLabelRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            ShellScaffoldFrame(
                state = state,
                modifier = Modifier.weight(1f),
                containerColor = Color.Transparent,
                topBar = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        ErrorRecoveryBanner(host)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Light,
                                    color = cs.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.semantics { heading() },
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HeaderActionIcons(state)
                        }
                        Spacer(Modifier.height(4.dp))
                        HorizontalDivider(thickness = 0.75.dp, color = cs.onBackground.copy(alpha = 0.16f))
                    }
                },
                bottomBar = {
                    if (!isWide) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(cs.background.copy(alpha = 0.68f))
                                .navigationBarsPadding()
                                .testTag("shell_psp_xmb_crossbar"),
                        ) {
                            HorizontalDivider(thickness = 0.75.dp, color = cs.primary.copy(alpha = 0.30f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 6.dp)
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                NavDestination.COMPACT_ITEMS.forEach { d ->
                                    val active = selectedDestination.compactSelection() == d
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 52.dp)
                                            .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                            .padding(vertical = 3.dp)
                                            .testTag("nav_tab_${d.testTagKey}"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        BadgedTabIcon(
                                            badgeCount = d.badgeCount(LocalTabBadges.current),
                                            tag = "nav_badge_${d.testTagKey}",
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(if (active) 32.dp else 24.dp)
                                                    .clip(CircleShape)
                                                    .background(if (active) cs.primary.copy(alpha = 0.24f) else Color.Transparent),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = d.icon,
                                                    contentDescription = null,
                                                    tint = if (active) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.72f),
                                                    modifier = Modifier.size(if (active) 22.dp else 18.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = stringResource(d.labelRes),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                                            color = if (active) cs.onBackground else cs.onSurfaceVariant.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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
}

/**
 * 17. Mac OS X Aqua: Jaguar/Panther brushed horizontal pinstripe header, left-aligned
 * translucent traffic-light gel controls, and floating refractive glass Dock with active dot.
 */
@Composable
internal fun MacAquaShell(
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
            .testTag("shell_mac_aqua_root"),
    ) {
        if (isWide) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                    .width(84.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .themedLiquidGlass(cornerRadius = 22.dp, alpha = 0.84f, refractionStrength = 0.85f)
                    .testTag("shell_mac_aqua_rail"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 10.dp, horizontal = 6.dp)
                        .selectableGroup(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NavDestination.ALL_ITEMS.forEach { d ->
                        val active = selectedDestination == d
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .then(
                                    if (active) {
                                        Modifier.macAquaGel(base = cs.primaryContainer, highlight = Color.White, cornerRadius = 14.dp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                .padding(vertical = 5.dp, horizontal = 4.dp)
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
                                color = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier = Modifier
                                    .size(if (active) 5.dp else 0.dp)
                                    .clip(CircleShape)
                                    .background(if (active) cs.primary else Color.Transparent),
                            )
                        }
                    }
                }
            }
        }

        ShellScaffoldFrame(
            state = state,
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .macAquaPinstripe(base = cs.surfaceContainerHigh, stripeColor = cs.onSurface)
                        .statusBarsPadding(),
                ) {
                    ErrorRecoveryBanner(host)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MacAquaTrafficLights()
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() },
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
                    HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant.copy(alpha = 0.7f))
                }
            },
            bottomBar = {
                if (!isWide) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .themedLiquidGlass(cornerRadius = 24.dp, alpha = 0.86f, refractionStrength = 0.90f)
                            .testTag("shell_mac_aqua_dock"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            NavDestination.COMPACT_ITEMS.forEach { d ->
                                val active = selectedDestination.compactSelection() == d
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 52.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .then(
                                            if (active) {
                                                Modifier.macAquaGel(
                                                    base = cs.primaryContainer.copy(alpha = 0.92f),
                                                    highlight = Color.White,
                                                    cornerRadius = 14.dp,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .selectable(selected = active, role = Role.Tab, onClick = { onSelectDestination(d) })
                                        .padding(vertical = 4.dp, horizontal = 2.dp)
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
                                    // Iconic OS X Dock active indicator dot
                                    Box(
                                        modifier = Modifier
                                            .size(if (active) 4.dp else 0.dp)
                                            .clip(CircleShape)
                                            .background(if (active) cs.primary else Color.Transparent),
                                    )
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
