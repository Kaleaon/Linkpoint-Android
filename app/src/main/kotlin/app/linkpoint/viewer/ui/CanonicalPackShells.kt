package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.ChamferedCornerShape

/**
 * International Typographic Style shell: persistent left rail, strict 0dp corners,
 * hairline 1dp rules, and grotesque typography.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwissGridShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedTab: Tab,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectTab: (Tab) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val railWidth = if (isWide) 84.dp else 64.dp

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_swiss_root"),
    ) {
        Column(
            modifier = Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(cs.surfaceContainerLow)
                .statusBarsPadding()
                .navigationBarsPadding()
                .selectableGroup()
                .testTag("shell_swiss_rail"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(cs.primary),
            )
            Spacer(Modifier.height(12.dp))
            Tab.entries.forEach { t ->
                val active = selectedTab == t
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .background(if (active) cs.surfaceContainerHigh else cs.surfaceContainerLow)
                        .selectable(
                            selected = active,
                            onClick = { onSelectTab(t) },
                            role = Role.Tab,
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                        .testTag("nav_tab_${t.name.lowercase()}"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = t.icon,
                        contentDescription = null,
                        tint = if (active) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = t.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant.copy(alpha = 0.55f))
            }
        }
        VerticalDivider(thickness = 1.dp, color = cs.outlineVariant)
        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            snackbarHost = { SnackbarHost(snack) },
            topBar = {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = cs.surface,
                            titleContentColor = cs.onSurface,
                        ),
                        title = {
                            Column {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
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
                        },
                        actions = {
                            HeaderActionIcons(balance, onOpenBalance, onOpenMyProfile, onOpenAppearance, onLogout, host)
                        },
                    )
                    HorizontalDivider(thickness = 1.dp, color = cs.outlineVariant)
                }
            },
        ) { pad ->
            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                ErrorRecoveryBanner(host)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }
}

/**
 * Raw web brutalism shell: 0dp sharp corners, 1dp hard-bordered boxes,
 * exposed structure, and monospace display headers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrutalistShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedTab: Tab,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectTab: (Tab) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val imeVisible = rememberImeVisible()

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_brutalist_root"),
    ) {
        if (isWide) {
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .fillMaxHeight()
                    .background(cs.surface)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .selectableGroup()
                    .testTag("shell_brutalist_rail"),
            ) {
                Tab.entries.forEach { t ->
                    val active = selectedTab == t
                    Surface(
                        shape = RectangleShape,
                        color = if (active) cs.primary else cs.surface,
                        contentColor = if (active) cs.onPrimary else cs.onSurface,
                        border = BorderStroke(1.dp, cs.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .selectable(
                                selected = active,
                                onClick = { onSelectTab(t) },
                                role = Role.Tab,
                            )
                            .testTag("nav_tab_${t.name.lowercase()}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(t.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                text = t.label.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            VerticalDivider(thickness = 1.dp, color = cs.outline)
        }

        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            snackbarHost = { SnackbarHost(snack) },
            topBar = {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = cs.surface,
                            titleContentColor = cs.onSurface,
                        ),
                        title = {
                            Column {
                                Text(
                                    text = title.uppercase(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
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
                        },
                        actions = {
                            HeaderActionIcons(balance, onOpenBalance, onOpenMyProfile, onOpenAppearance, onLogout, host)
                        },
                    )
                    HorizontalDivider(thickness = 1.dp, color = cs.outline)
                }
            },
            bottomBar = {
                if (!isWide && !imeVisible) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surface)
                            .border(BorderStroke(1.dp, cs.outline), RectangleShape)
                            .navigationBarsPadding()
                            .selectableGroup()
                            .testTag("shell_brutalist_bar"),
                    ) {
                        Tab.entries.forEach { t ->
                            val active = selectedTab == t
                            Surface(
                                shape = RectangleShape,
                                color = if (active) cs.primary else cs.surface,
                                contentColor = if (active) cs.onPrimary else cs.onSurface,
                                border = BorderStroke(1.dp, cs.outline),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 52.dp)
                                    .selectable(
                                        selected = active,
                                        onClick = { onSelectTab(t) },
                                        role = Role.Tab,
                                    )
                                    .semantics { selected = active }
                                    .testTag("nav_tab_${t.name.lowercase()}"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Icon(t.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = t.label.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { pad ->
            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                ErrorRecoveryBanner(host)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }
}

/**
 * Tactile Skeuomorph shell: deep rounded corners, filled segmented bottom bar,
 * and soft physical surface hierarchy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SkeuomorphShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedTab: Tab,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectTab: (Tab) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val imeVisible = rememberImeVisible()

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_skeuomorph_root"),
    ) {
        if (isWide) {
            Surface(
                shape = RoundedCornerShape(topEnd = pack.cornerLarge, bottomEnd = pack.cornerLarge),
                color = cs.surfaceContainerHigh,
                border = BorderStroke(1.dp, cs.outlineVariant),
                tonalElevation = 3.dp,
                modifier = Modifier
                    .width(88.dp)
                    .fillMaxHeight()
                    .testTag("shell_skeuomorph_rail"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(8.dp)
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Tab.entries.forEach { t ->
                        val active = selectedTab == t
                        val tabShape = MaterialTheme.shapes.small
                        Surface(
                            shape = tabShape,
                            color = if (active) cs.primary else cs.surfaceContainer,
                            contentColor = if (active) cs.onPrimary else cs.onSurface,
                            border = BorderStroke(1.dp, if (active) cs.primary else cs.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clip(tabShape)
                                .selectable(
                                    selected = active,
                                    onClick = { onSelectTab(t) },
                                    role = Role.Tab,
                                )
                                .testTag("nav_tab_${t.name.lowercase()}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Icon(t.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(
                                    text = t.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            snackbarHost = { SnackbarHost(snack) },
            topBar = {
                Surface(
                    color = cs.surfaceContainerHigh,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
                ) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = cs.surfaceContainerHigh,
                            titleContentColor = cs.onSurface,
                        ),
                        title = {
                            Column {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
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
                        },
                        actions = {
                            HeaderActionIcons(balance, onOpenBalance, onOpenMyProfile, onOpenAppearance, onLogout, host)
                        },
                    )
                }
            },
            bottomBar = {
                if (!isWide && !imeVisible) {
                    Surface(
                        color = cs.surfaceContainerHigh,
                        tonalElevation = 4.dp,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        shape = RoundedCornerShape(topStart = pack.cornerLarge, topEnd = pack.cornerLarge),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shell_skeuomorph_dock"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Tab.entries.forEach { t ->
                                val active = selectedTab == t
                                val tabShape = MaterialTheme.shapes.small
                                Surface(
                                    shape = tabShape,
                                    color = if (active) cs.primary else cs.surfaceContainer,
                                    contentColor = if (active) cs.onPrimary else cs.onSurfaceVariant,
                                    border = BorderStroke(1.dp, if (active) cs.primary else cs.outlineVariant),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(tabShape)
                                        .selectable(
                                            selected = active,
                                            onClick = { onSelectTab(t) },
                                            role = Role.Tab,
                                        )
                                        .semantics { selected = active }
                                        .testTag("nav_tab_${t.name.lowercase()}"),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(t.icon, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = t.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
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
        ) { pad ->
            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                ErrorRecoveryBanner(host)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }
}

/**
 * Cyberpunk HUD shell: chamfered cuts, wireframe borders, monospace telemetry headers,
 * and persistent left HUD rail.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CyberpunkShell(
    title: String,
    subtitle: String,
    balance: String,
    selectedTab: Tab,
    isWide: Boolean,
    snack: SnackbarHostState,
    host: ViewerHost,
    onSelectTab: (Tab) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenMyProfile: () -> Unit,
    onOpenAppearance: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val railWidth = if (isWide) 88.dp else 68.dp
    val chamfer = ChamferedCornerShape(6.dp)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .testTag("shell_cyberpunk_root"),
    ) {
        Column(
            modifier = Modifier
                .width(railWidth)
                .fillMaxHeight()
                .background(cs.surfaceContainerLowest)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 4.dp, vertical = 8.dp)
                .selectableGroup()
                .testTag("shell_cyberpunk_rail"),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(cs.primary),
            )
            Tab.entries.forEach { t ->
                val active = selectedTab == t
                Surface(
                    shape = chamfer,
                    color = if (active) cs.primaryContainer else cs.surfaceContainer,
                    contentColor = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    border = BorderStroke(
                        width = if (active) 1.5.dp else 1.dp,
                        color = if (active) cs.primary else cs.outlineVariant.copy(alpha = 0.7f),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clip(chamfer)
                        .selectable(
                            selected = active,
                            onClick = { onSelectTab(t) },
                            role = Role.Tab,
                        )
                        .testTag("nav_tab_${t.name.lowercase()}"),
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = t.icon,
                            contentDescription = null,
                            tint = if (active) cs.onPrimaryContainer else cs.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = t.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        VerticalDivider(thickness = 1.dp, color = cs.primary.copy(alpha = 0.55f))
        Scaffold(
            modifier = Modifier.weight(1f),
            containerColor = cs.background,
            snackbarHost = { SnackbarHost(snack) },
            topBar = {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = cs.surfaceContainerLow,
                            titleContentColor = cs.primary,
                        ),
                        title = {
                            Column {
                                Text(
                                    text = title.uppercase(),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        actions = {
                            HeaderActionIcons(balance, onOpenBalance, onOpenMyProfile, onOpenAppearance, onLogout, host)
                        },
                    )
                    HorizontalDivider(thickness = 1.dp, color = cs.primary.copy(alpha = 0.65f))
                }
            },
        ) { pad ->
            Column(Modifier.keyboardSafeScaffoldBody(pad)) {
                ErrorRecoveryBanner(host)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    content()
                }
            }
        }
    }
}
