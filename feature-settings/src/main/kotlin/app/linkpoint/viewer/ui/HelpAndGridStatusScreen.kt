package app.linkpoint.viewer.ui

import android.content.ClipData
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.LoginClient
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import java.net.URI
import app.linkpoint.feature.settings.R as FeatureSettingsR

/** Sanitized, non-PII session & viewer summary suitable for support tickets and bug reports. */
data class SystemInfoSnapshot(
    val viewerChannel: String,
    val versionName: String,
    val versionCode: Int,
    val gridLabel: String,
    val connectionState: String,
    val regionName: String?,
    val regionHandle: Long?,
    val circuitRemote: String?,
    val capabilityCount: Int,
    val androidRelease: String,
    val androidSdkInt: Int,
)

/**
 * Formats a plain-text system info summary matching Firestorm's Help -> About copy pattern.
 * Unknown fields render as `"—"` (never invented), and no credentials, session tokens,
 * agent passwords, or raw device IDs are ever included.
 */
object SystemInfoFormatter {
    private const val UNKNOWN = "—"

    fun format(snapshot: SystemInfoSnapshot): String {
        val channel = snapshot.viewerChannel.trim().ifEmpty { UNKNOWN }
        val versionName = snapshot.versionName.trim().ifEmpty { UNKNOWN }
        val gridLabel = snapshot.gridLabel.trim().ifEmpty { UNKNOWN }
        val connState = snapshot.connectionState.trim().ifEmpty { UNKNOWN }
        val regionName = snapshot.regionName?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN
        val regionHandle = snapshot.regionHandle?.toString() ?: UNKNOWN
        val circuit = snapshot.circuitRemote?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN
        val androidRelease = snapshot.androidRelease.trim().ifEmpty { UNKNOWN }
        val capCount = snapshot.capabilityCount.coerceAtLeast(0)

        return buildString {
            appendLine("Viewer: $channel $versionName (${snapshot.versionCode})")
            appendLine("Grid: $gridLabel")
            appendLine("Connection: $connState")
            appendLine("Region: $regionName ($regionHandle)")
            appendLine("Circuit: $circuit")
            appendLine("Capabilities: $capCount")
            append("Android: $androidRelease (API ${snapshot.androidSdkInt})")
        }
    }
}

/**
 * Derives a sanitized human-readable `https://` grid status page origin from a Statuspage API URL
 * (e.g. `https://status.secondlifegrid.net/api/v2/summary.json` -> `https://status.secondlifegrid.net`).
 * Returns an empty string when the input is blank, non-HTTPS, or invalid.
 */
fun resolveGridStatusPageUrl(statusApiUrl: String): String {
    val safeApiUrl = LoginClient.sanitizeOptionalHttpsUrl(statusApiUrl)
    if (safeApiUrl.isEmpty()) return ""
    val uri = runCatching { URI(safeApiUrl) }.getOrNull() ?: return ""
    val host = uri.host?.takeIf { it.isNotBlank() } ?: return ""
    val portSuffix = if (uri.port != -1 && uri.port != 443) ":${uri.port}" else ""
    return LoginClient.sanitizeOptionalHttpsUrl("https://$host$portSuffix")
}

data class HelpAndGridStatusLinks(
    val helpUrl: String,
    val statusPageUrl: String,
    val termsUrl: String,
    val splashUrl: String,
    val destinationsUrl: String,
    val registerUrl: String,
    val passwordUrl: String,
)

fun resolveHelpAndGridStatusLinks(
    grid: Grid,
    liveInfo: GridLiveInfo? = null,
): HelpAndGridStatusLinks {
    val allowCleartext = grid.allowCleartextCaps
    return HelpAndGridStatusLinks(
        helpUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(liveInfo?.helpUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.helpUrl, allowCleartext = allowCleartext) },
        statusPageUrl = resolveGridStatusPageUrl(grid.statusApiUrl),
        termsUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.termsUrl, allowCleartext = allowCleartext),
        splashUrl = LoginClient.sanitizeOptionalHttpUrl(liveInfo?.welcomeUrl.orEmpty())
            .ifBlank { LoginClient.sanitizeOptionalHttpUrl(grid.splashUrl) },
        destinationsUrl = LoginClient.sanitizeOptionalHttpUrl(grid.destinationsUrl),
        registerUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(liveInfo?.registerUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.registerUrl, allowCleartext = allowCleartext) },
        passwordUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(liveInfo?.passwordUrl.orEmpty(), allowCleartext = allowCleartext)
            .ifBlank { LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(grid.passwordUrl, allowCleartext = allowCleartext) },
    )
}

private data class HelpSupportLink(
    val label: String,
    val url: String,
    val testTag: String,
)

/**
 * In-session Help & Grid Status screen under More -> Viewer & System.
 * Displays live grid status and active incidents via shared [GridInfoDetails],
 * sanitized external support/grid links, and one-tap system info copy.
 */
@Composable
fun HelpAndGridStatusScreen(
    host: ViewerHost,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val clipboard = LocalClipboard.current
    val session = host.session
    val connState by session.state.collectAsStateWithLifecycle()
    val region by session.region.collectAsStateWithLifecycle()
    val caps by session.capabilities.collectAsStateWithLifecycle()
    val gridCapabilityProfile by session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val gridHealthByKey by host.gridHealthSnapshots.collectAsStateWithLifecycle()
    val gridHealthRefreshing by host.gridHealthRefreshing.collectAsStateWithLifecycle()
    val passportSnapshot by host.hypergridPassportController.state.collectAsStateWithLifecycle()

    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val savedOnlineGrids = remember(customGrids) {
        Grid.ONLINE_PRESETS + customGrids.filter { it.kind == DestinationKind.LINDEN_GRID }
    }
    val showHypergridPassport = remember(activeGrid, gridCapabilityProfile.platform) {
        isHypergridPassportEligible(activeGrid, gridCapabilityProfile.platform)
    }
    LaunchedEffect(savedOnlineGrids) {
        val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
    }
    LaunchedEffect(showHypergridPassport) {
        if (showHypergridPassport) {
            host.hypergridPassportController.ensureHydrated()
        }
    }
    val liveState = rememberGridLiveInfoState(host = host, grid = activeGrid)
    val appVersion = remember(context) { AppVersion.read(context) }

    var copiedNotice by remember { mutableStateOf<String?>(null) }
    var passportCopiedNotice by remember { mutableStateOf<String?>(null) }
    val copiedMessage = stringResource(FeatureSettingsR.string.shell_help_system_info_copied)
    val systemInfoClipLabel =
        stringResource(FeatureSettingsR.string.shell_bug_report_system_info_clipboard_label)
    val passportClipLabel =
        stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_clip_label)

    val resolvedLinks = remember(activeGrid, liveState.info) {
        resolveHelpAndGridStatusLinks(grid = activeGrid, liveInfo = liveState.info)
    }
    val helpUrl = resolvedLinks.helpUrl
    val statusPageUrl = resolvedLinks.statusPageUrl
    val termsUrl = resolvedLinks.termsUrl
    val splashUrl = resolvedLinks.splashUrl
    val destinationsUrl = resolvedLinks.destinationsUrl
    val registerUrl = resolvedLinks.registerUrl
    val passwordUrl = resolvedLinks.passwordUrl

    val supportLinks = buildList {
        if (helpUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_help),
                    url = helpUrl,
                    testTag = "help_grid_link_help",
                ),
            )
        }
        if (statusPageUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_help_link_status_page),
                    url = statusPageUrl,
                    testTag = "help_grid_link_status_page",
                ),
            )
        }
        if (termsUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_help_link_terms),
                    url = termsUrl,
                    testTag = "help_grid_link_terms",
                ),
            )
        }
        if (splashUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_help_link_splash),
                    url = splashUrl,
                    testTag = "help_grid_link_splash",
                ),
            )
        }
        if (destinationsUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_help_link_destinations),
                    url = destinationsUrl,
                    testTag = "help_grid_link_destinations",
                ),
            )
        }
        if (registerUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_sign_up),
                    url = registerUrl,
                    testTag = "help_grid_link_register",
                ),
            )
        }
        if (passwordUrl.isNotEmpty()) {
            add(
                HelpSupportLink(
                    label = stringResource(FeatureSettingsR.string.shell_grid_splash_endpoint_reset_password),
                    url = passwordUrl,
                    testTag = "help_grid_link_password",
                ),
            )
        }
    }

    val noRegionLabel = stringResource(FeatureSettingsR.string.shell_help_no_region)
    val androidRelease = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "—"
    val androidSdkInt = Build.VERSION.SDK_INT
    val density = LocalLinkpointLook.current.densityTokens

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        ResponsiveLazyColumn(
            modifier = Modifier.fillMaxSize(),
            listModifier = Modifier.testTag("help_grid_status_screen"),
            maxWidth = 780.dp,
            applyShellOverlayBottomPadding = true,
        ) {
            item(key = "live_grid_status") {
                ThemedToolPanel(
                    title = stringResource(FeatureSettingsR.string.shell_help_live_grid_status_title),
                    subtitle = activeGrid.label,
                    modifier = Modifier.testTag("help_grid_status_live_panel"),
                    headerActions = {
                        ThemedIconButton(
                            onClick = liveState.onRefresh,
                            modifier = Modifier
                                .testTag("help_grid_status_refresh_icon")
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Refresh,
                                contentDescription = stringResource(FeatureSettingsR.string.shell_grid_splash_refresh_live_grid_info),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                ) {
                    GridInfoDetails(
                        grid = activeGrid,
                        info = liveState.info,
                        error = liveState.error,
                        loading = liveState.loading,
                        onRefresh = liveState.onRefresh,
                        showSectionTitle = false,
                        showEndpoints = false,
                    )
                }
            }

            item(key = "multi_grid_health") {
                MultiGridHealthPanel(
                    grids = savedOnlineGrids,
                    healthByKey = gridHealthByKey,
                    refreshing = gridHealthRefreshing,
                    onRefreshAll = {
                        scope.launch {
                            val _ = host.probeAllSavedOnlineGrids(forceRefresh = true)
                        }
                    },
                )
            }

            if (showHypergridPassport) {
                item(key = "hypergrid_passport") {
                    HypergridPassportPanel(
                        entries = passportSnapshot.entries,
                        onHopBack = { entry -> host.requestHypergridPassportHopBack(entry) },
                        onCopyHopUri = { entry ->
                            val hopUri = entry.toHopUri()
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(passportClipLabel, hopUri).toClipEntry(),
                                )
                                passportCopiedNotice = context.getString(FeatureSettingsR.string.shell_help_hypergrid_passport_copied_notice, hopUri)
                            }
                        },
                        onTogglePin = { id -> host.hypergridPassportController.togglePin(id) },
                        onRemoveEntry = { id ->
                            val removedEntry = host.hypergridPassportController.state.value.entries.firstOrNull { it.id == id }
                            host.hypergridPassportController.removeEntry(id)
                            if (removedEntry != null) {
                                val msg = context.getString(
                                    FeatureSettingsR.string.shell_help_hypergrid_passport_removed_undo,
                                    removedEntry.regionName,
                                )
                                val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                                scope.launch {
                                    val undone = showUndoSnackbar(snack, msg, undoLabel) {}
                                    if (undone) {
                                        host.hypergridPassportController.restoreEntry(removedEntry)
                                    }
                                }
                            }
                        },
                        onClearAll = { host.hypergridPassportController.clearAll() },
                        copiedNotice = passportCopiedNotice,
                    )
                }
            }

            item(key = "support_grid_links") {
                ThemedToolPanel(
                    title = stringResource(FeatureSettingsR.string.shell_help_support_links_title),
                    modifier = Modifier.testTag("help_grid_status_links_panel"),
                ) {
                    if (supportLinks.isEmpty()) {
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            surface = StateBlockSurface.INLINE,
                            icon = LinkpointIcons.Action.LinkSlurl,
                            title = stringResource(FeatureSettingsR.string.shell_help_no_support_links_title),
                            message = stringResource(FeatureSettingsR.string.shell_help_no_support_links),
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("help_grid_links_empty"),
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                            for (link in supportLinks) {
                                InfoLinkRow(
                                    label = link.label,
                                    url = link.url,
                                    modifier = Modifier.testTag(link.testTag),
                                    showExternalIcon = true,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "about_system_info") {
                val circuitRemote = session.currentCircuit?.remote?.toString()
                ThemedToolPanel(
                    title = stringResource(FeatureSettingsR.string.shell_help_about_system_info_title),
                    subtitle = "${stringResource(connState.labelRes())} · ${region?.name ?: noRegionLabel}",
                    modifier = Modifier.testTag("help_grid_status_about_panel"),
                ) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.tileShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("help_system_info_card"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier.padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = density.cardPadding,
                                ),
                                vertical = density.cardPadding,
                            ),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                        ) {
                            Text(
                                text = viewerStringResource(
                                    "shell_bug_report_viewer",
                                    "Viewer: %1\$s %2\$s (%3\$s)",
                                    ViewerIdentity.CHANNEL,
                                    appVersion.versionName,
                                    appVersion.versionCode,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = viewerStringResource("shell_help_grid_label", "Grid: %1\$s", activeGrid.label),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(FeatureSettingsR.string.shell_bug_report_region_handle, region?.name ?: "—", region?.handle?.toString() ?: "—"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = viewerStringResource(
                                    "shell_bug_report_circuit",
                                    "Circuit: %1\$s",
                                    circuitRemote ?: "—",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(FeatureSettingsR.string.shell_help_capabilities_count, caps.size),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = viewerStringResource("shell_help_android_os", "Android: %1\$s (API %2\$d)", androidRelease, androidSdkInt),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                    }

                    copiedNotice?.let { notice ->
                        ThemedInlineStatusBanner(
                            message = notice,
                            tone = StatusBadgeTone.PRIMARY,
                            icon = null,
                            textStyle = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.testTag("help_system_info_copied_notice"),
                        )
                    }

                    ThemedButton(
                        onClick = {
                            val formatted = SystemInfoFormatter.format(
                                SystemInfoSnapshot(
                                    viewerChannel = ViewerIdentity.CHANNEL,
                                    versionName = appVersion.versionName,
                                    versionCode = appVersion.versionCode,
                                    gridLabel = activeGrid.label,
                                    connectionState = connState.name,
                                    regionName = region?.name,
                                    regionHandle = region?.handle,
                                    circuitRemote = circuitRemote,
                                    capabilityCount = caps.size,
                                    androidRelease = androidRelease,
                                    androidSdkInt = androidSdkInt,
                                ),
                            )
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(systemInfoClipLabel, formatted).toClipEntry(),
                                )
                                copiedNotice = copiedMessage
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("help_copy_system_info_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(stringResource(FeatureSettingsR.string.shell_help_copy_system_info))
                    }

                    ThemedButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("help_open_diagnostics_btn"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(FeatureSettingsR.string.shell_help_open_diagnostics))
                    }
                }
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
