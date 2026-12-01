package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.ui.logo.LinkpointLogoVariant

enum class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    CHAT("Chat", Icons.Filled.Chat),
    PEOPLE("People", Icons.Filled.People),
    RADAR("Radar", Icons.Filled.Radar),
    MAP("Map", Icons.Filled.Map),
    WORLD("World", Icons.Filled.ViewInAr),
    MORE("More", Icons.Filled.MoreHoriz),
}

@Composable
fun LinkpointApp(host: ViewerHost) {
    val paletteKey by host.palette.collectAsState()
    LinkpointTheme(Palettes.byKey(paletteKey)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val state by host.session.state.collectAsState()
            when (state) {
                ConnectionState.DISCONNECTED -> LoginScreen(host)
                ConnectionState.CONNECTING, ConnectionState.LOGGING_OUT -> ConnectingScreen(host, state)
                else -> Main(host, state)
            }
        }
    }
}

/**
 * Full-screen loading state shown while the session is connecting or
 * logging out: the canonical Linkpoint logo (animated, live-themed) with
 * the connection status — the in-app counterpart of the platform splash.
 */
@Composable
private fun ConnectingScreen(host: ViewerHost, state: ConnectionState) {
    val region by host.session.region.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LinkpointLogo(Modifier.fillMaxWidth(0.62f), variant = LinkpointLogoVariant.Full)
        Spacer(Modifier.height(16.dp))
        Text(
            if (state == ConnectionState.LOGGING_OUT) "Logging out…" else "Connecting…",
            style = MaterialTheme.typography.titleMedium,
        )
        val detail = region?.name ?: host.session.selfName
        if (!detail.isNullOrBlank()) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Main(host: ViewerHost, state: ConnectionState) {
    val session = host.session
    var tab by remember { mutableStateOf(Tab.CHAT) }
    val region by session.region.collectAsState()
    val balance by session.balance.collectAsState()
    val snack = remember { SnackbarHostState() }
    val imTarget by host.imTarget.collectAsState()
    LaunchedEffect(imTarget) { if (imTarget != null) tab = Tab.CHAT }
    val debugTab by host.debugTab.collectAsState()
    LaunchedEffect(debugTab) { debugTab?.let { name -> Tab.entries.firstOrNull { it.name == name }?.let { tab = it } } }

    LaunchedEffect(session) {
        session.notices.collect { n ->
            when (n) {
                is ViewerNotice.Teleport -> Unit // Presented in branded TeleportModalSheet
                is ViewerNotice.Disconnected -> snack.showSnackbar("Disconnected: ${n.reason}")
                is ViewerNotice.Error -> {
                    // Suppress error snackbar if teleport modal session is handling it
                    if (session.teleportSession.value == null) {
                        snack.showSnackbar(n.text)
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            Column {
                ErrorRecoveryBanner(host)
                TopAppBar(
                    title = {
                        Column {
                            Text(region?.name ?: if (state == ConnectionState.CONNECTED) "—" else "Connecting…", style = MaterialTheme.typography.titleMedium)
                            Text(session.selfName ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    actions = {
                        Text(balance?.let { "L$ $it" } ?: "L$ —", Modifier.padding(end = 4.dp), style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = host::logout) { Icon(Icons.Filled.Logout, contentDescription = "Log out") }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                for (t in Tab.entries) NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OffersBanner(host)
            ScriptDialogCard(host)
            Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                Tab.CHAT -> ChatScreen(host)
                Tab.PEOPLE -> FriendsScreen(host)
                Tab.RADAR -> RadarScreen(host)
                Tab.MAP -> MapScreen(host)
                Tab.WORLD -> WorldScreen(host)
                Tab.MORE -> MoreScreen(host)
            }
            }
            ErrorRecoveryModal(host, onNavigateFallback = { tab = it })
            TeleportModalSheet(session)
        }
    }
}
