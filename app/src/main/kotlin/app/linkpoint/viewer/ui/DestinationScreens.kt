package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.login.SlurlParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.net.TelemetryEntry
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Pure helper computing clamped `[0f, 1f]` prim usage ratio for [ParcelAdminScreen].
 */
internal fun computePrimUsageFraction(totalPrims: Int?, maxPrims: Int?): Float {
    if (totalPrims == null || maxPrims == null || maxPrims <= 0) return 0f
    return (totalPrims.toFloat() / maxPrims.toFloat()).coerceIn(0f, 1f)
}

internal fun filterTransactionNotices(
    notices: List<PaymentNotice>,
    subViewId: String,
): List<PaymentNotice> = when (subViewId) {
    "payments" -> notices.filter {
        it.direction == PaymentDirection.OUTGOING || it.direction == PaymentDirection.INCOMING
    }

    else -> notices
}

/**
 * Dedicated resident-facing L$ Transactions screen showing live L$ balance and session
 * transfer notices (`MoneyBalanceRequest` + `session.paymentNotices`).
 */
@Composable
fun TransactionsScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val sessionState by session.state.collectAsState()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val balance by session.balance.collectAsState()
    val notices by session.paymentNotices.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_TRANSACTIONS] ?: "all"
    val displayedNotices = remember(notices, activeSubView) {
        filterTransactionNotices(notices, activeSubView)
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(session) {
                session.refreshBalance()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
            .testTag("transactions_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        ThemedToolPanel(
            title = stringResource(R.string.dest_transactions_title),
            subtitle = stringResource(R.string.dest_transactions_subtitle),
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "transactions_reconnecting_banner")
            }
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.commerce_linden_payment_modal_current_balance),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            text = balance?.let { "L$ $it" } ?: "L$ —",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary,
                            modifier = Modifier.testTag("transactions_balance_amount"),
                        )
                    }
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            val _ = runConnectedSessionAction(session) {
                                session.refreshBalance()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("transactions_refresh_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.commerce_linden_payment_modal_refresh))
                    }
                }
            }

            if (displayedNotices.isEmpty()) {
                Text(
                    text = if (activeSubView == "payments" && notices.isNotEmpty()) {
                        "No outgoing or incoming L$ payments in this session."
                    } else {
                        stringResource(R.string.payment_notices_empty)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .testTag("transactions_empty_notices"),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("transactions_notices_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(displayedNotices, key = { it.id }) { notice ->
                        PaymentNoticeRow(
                            notice = notice,
                            okColor = lp.ok,
                            errColor = cs.error,
                            infoColor = lp.info,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Unified resident-facing Teleport screen combining SLURL/coordinate input, recent teleport
 * history (`host.recentTeleportLocations`), teleport back/forward, and inventory landmarks.
 */
@Composable
fun TeleportScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val sessionState by host.session.state.collectAsState()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val recentLocations by host.recentTeleportLocations.collectAsState()
    val teleportHistory by host.session.teleportHistory.collectAsState()
    val inv by host.session.inventory.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_TELEPORT] ?: "landmark"
    val scope = rememberCoroutineScope()
    var slurlInput by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isConnected) {
        if (isConnected && statusText == disconnectedMsg) {
            statusText = null
        }
    }

    val landmarks = remember(inv.items) {
        inv.items.values
            .asSequence()
            .flatten()
            .filter { it.assetType == InventoryActionLogic.ASSET_LANDMARK && it.assetId != null }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
            .testTag("teleport_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        ThemedToolPanel(
            title = stringResource(R.string.dest_teleport_title),
            subtitle = stringResource(R.string.dest_teleport_subtitle),
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "teleport_reconnecting_banner")
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "slurl_input") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedTextField(
                            value = slurlInput,
                            onValueChange = {
                                slurlInput = it
                                statusText = null
                            },
                            label = { Text(stringResource(R.string.dest_teleport_slurl_label)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("teleport_slurl_input"),
                        )
                        ThemedButton(
                            enabled = isConnected && slurlInput.isNotBlank(),
                            onClick = {
                                val raw = slurlInput.trim()
                                val parsed = SlurlParser.parseUrl(raw)
                                if (parsed != null) {
                                    scope.launch {
                                        if (runConnectedSessionAction(
                                                host.session,
                                                disconnectedMsg,
                                                { statusText = it },
                                            ) {
                                                host.session.teleport(
                                                    parsed.region,
                                                    parsed.x.toFloat(),
                                                    parsed.y.toFloat(),
                                                    parsed.z.toFloat(),
                                                )
                                            }
                                        ) {
                                            statusText = parsed.toDisplayLabel()
                                        }
                                    }
                                } else {
                                    val parts = raw.split('/').map { it.trim() }.filter { it.isNotEmpty() }
                                    val region = parts.firstOrNull().orEmpty()
                                    if (region.isNotEmpty()) {
                                        val x = parts.getOrNull(1)?.toFloatOrNull() ?: 128f
                                        val y = parts.getOrNull(2)?.toFloatOrNull() ?: 128f
                                        val z = parts.getOrNull(3)?.toFloatOrNull() ?: 25f
                                        scope.launch {
                                            if (runConnectedSessionAction(
                                                    host.session,
                                                    disconnectedMsg,
                                                    { statusText = it },
                                                ) {
                                                    host.session.teleport(region, x, y, z)
                                                }
                                            ) {
                                                statusText = "$region (${x.roundToInt()}, ${y.roundToInt()}, ${z.roundToInt()})"
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("teleport_go_button"),
                        ) {
                            Icon(Icons.Filled.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.dest_teleport_go))
                        }
                    }
                    statusText?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .linkpointPoliteStatus(),
                        )
                    }
                }

                if (teleportHistory.canGoBack || teleportHistory.canGoForward) {
                    item(key = "tp_back_forward") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedButton(
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        host.session,
                                        disconnectedMsg,
                                        { statusText = it },
                                    ) {
                                        host.session.teleportBack()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoBack,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.shell_root_tp_back))
                            }
                            ThemedButton(
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        host.session,
                                        disconnectedMsg,
                                        { statusText = it },
                                    ) {
                                        host.session.teleportForward()
                                    }
                                },
                                enabled = isConnected && teleportHistory.canGoForward,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.shell_root_tp_forward))
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                if (activeSubView == "history") {
                    item(key = "recent_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().testTag("teleport_history_section"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedSectionTitle(stringResource(R.string.dest_teleport_recent_heading, recentLocations.size))
                            if (recentLocations.isNotEmpty()) {
                                ThemedButton(
                                    onClick = { host.clearRecentTeleportLocations() },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("teleport_clear_recent_button"),
                                    variant = ThemedButtonVariant.TEXT,
                                ) {
                                    Text(stringResource(R.string.dest_teleport_clear_history))
                                }
                            }
                        }
                    }

                    if (recentLocations.isEmpty()) {
                        item(key = "recent_empty") {
                            Text(
                                text = stringResource(R.string.dest_teleport_recent_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(recentLocations, key = { "recent_${it.regionName}_${it.x}_${it.y}_${it.z}_${it.timestampMs}" }) { entry ->
                            SafeListItem(
                                leadingContent = {
                                    Icon(Icons.Filled.History, contentDescription = null, tint = cs.primary)
                                },
                                headlineContent = {
                                    Text(entry.regionName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(
                                        "${entry.x.roundToInt()}, ${entry.y.roundToInt()}, ${entry.z.roundToInt()}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(enabled = isConnected, role = Role.Button) {
                                        host.teleportToHistoryLocation(entry)
                                        statusText = entry.regionName
                                    }
                                    .testTag("teleport_recent_item"),
                            )
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                } else {
                    item(key = "landmarks_header") {
                        ThemedSectionTitle(
                            title = stringResource(R.string.dest_teleport_landmarks_heading, landmarks.size),
                            modifier = Modifier.testTag("teleport_landmarks_section"),
                        )
                    }

                    if (landmarks.isEmpty()) {
                        item(key = "landmarks_empty") {
                            Text(
                                text = stringResource(R.string.dest_teleport_landmarks_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(landmarks, key = { "lm_${it.id}" }) { lm ->
                            SafeListItem(
                                leadingContent = {
                                    Icon(Icons.Filled.Place, contentDescription = null, tint = cs.secondary)
                                },
                                headlineContent = {
                                    Text(lm.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    if (lm.description.isNotBlank()) {
                                        Text(lm.description, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(enabled = isConnected, role = Role.Button) {
                                        lm.assetId?.let { assetId ->
                                            if (runConnectedSessionAction(
                                                    host.session,
                                                    disconnectedMsg,
                                                    { statusText = it },
                                                ) {
                                                    host.session.teleportToLandmark(assetId, lm.name)
                                                }
                                            ) {
                                                statusText = lm.name
                                            }
                                        }
                                    }
                                    .testTag("teleport_landmark_item"),
                            )
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dedicated developer screen for hosting the local single-region sandbox backed by
 * [app.linkpoint.viewer.LocalGridRuntime] and [app.linkpoint.viewer.LocalGridService],
 * organized into the five canonical `OFFLINE_GRID` sub-views (`STATUS`, `ACCOUNT`, `OAR`, `ASSETS`, `CACHE`).
 */
@Composable
fun OfflineGridScreen(
    modifier: Modifier = Modifier,
    host: ViewerHost? = null,
) {
    val cs = MaterialTheme.colorScheme
    val subViewSelections = host?.subViews?.activeSubViews?.collectAsState()?.value.orEmpty()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OFFLINE_GRID] ?: "status"
    val localStatus by LocalGridRuntime.status.collectAsState()
    val activeGridCacheKey = host?.activeGridCacheKey?.collectAsState()?.value ?: "—"
    val statusLabel = when (val st = localStatus) {
        is LocalGridStatus.Hosting -> "Running (${st.loginUrl})"
        is LocalGridStatus.Starting -> "Starting"
        is LocalGridStatus.Failed -> "Failed (${st.message})"
        is LocalGridStatus.Stopped -> "Stopped"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
            .testTag("offline_grid_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .testTag("offline_grid_tab_$activeSubView"),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (activeSubView) {
                "account" -> {
                    item(key = "offline_grid_account") {
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_account_title),
                            subtitle = stringResource(R.string.dest_offline_grid_account_subtitle),
                            accentColor = cs.primary,
                        ) {
                            Text(
                                text = stringResource(R.string.dest_offline_grid_account_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(
                                    R.string.dest_offline_grid_account_grid_label,
                                    host?.prefs?.gridKey ?: "local",
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            val hosting = localStatus as? LocalGridStatus.Hosting
                            Text(
                                text = if (hosting != null) {
                                    stringResource(R.string.dest_offline_grid_account_login_url, hosting.loginUrl)
                                } else {
                                    stringResource(R.string.dest_offline_grid_account_not_running)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hosting != null) cs.primary else cs.onSurfaceVariant,
                            )
                        }
                    }
                }

                "oar" -> {
                    item(key = "offline_grid_oar") {
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_oar_title),
                            subtitle = stringResource(R.string.dest_offline_grid_oar_subtitle),
                            accentColor = cs.primary,
                        ) {
                            Text(
                                text = stringResource(R.string.dest_offline_grid_oar_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.dest_offline_grid_oar_runtime_status, statusLabel),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }

                "assets" -> {
                    item(key = "offline_grid_assets") {
                        val sceneCount = host?.session?.scene?.snapshot()?.size ?: 0
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_assets_title),
                            subtitle = stringResource(R.string.dest_offline_grid_assets_subtitle),
                            accentColor = cs.primary,
                        ) {
                            Text(
                                text = stringResource(R.string.dest_offline_grid_assets_scene_count, sceneCount),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.dest_offline_grid_assets_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }

                "cache" -> {
                    item(key = "offline_grid_cache") {
                        val useExternal = host?.hasExternalCacheDir == true && host.prefs.cacheLocationExternal
                        val storageLabel = stringResource(
                            if (useExternal) {
                                R.string.dest_offline_grid_cache_external
                            } else {
                                R.string.dest_offline_grid_cache_internal
                            },
                        )
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_cache_title),
                            subtitle = stringResource(R.string.dest_offline_grid_cache_subtitle),
                            accentColor = cs.primary,
                        ) {
                            Text(
                                text = stringResource(R.string.dest_offline_grid_cache_location, storageLabel),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.dest_offline_grid_cache_key, activeGridCacheKey),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }

                else -> {
                    item(key = "offline_grid_panel") {
                        LocalRegionSettingsPanel(accentColor = cs.primary)
                    }
                }
            }
        }
    }
}

internal enum class GridConsoleSeverity {
    INFO,
    WARN,
    ERROR,
}

internal data class GridConsoleCounts(
    val entries: Int,
    val warnings: Int,
    val errors: Int,
)

internal object GridConsoleLogic {
    fun classifySeverity(entry: TelemetryEntry): GridConsoleSeverity {
        val codeUpper = entry.code.uppercase()
        val catUpper = entry.category.uppercase()
        val msgUpper = entry.message.uppercase()
        return when {
            codeUpper.contains("ERROR") ||
                codeUpper.contains("FATAL") ||
                codeUpper.contains("FAIL") ||
                codeUpper.contains("EXHAUSTED") ||
                codeUpper.contains("CRASH") ||
                catUpper.contains("ERROR") -> GridConsoleSeverity.ERROR

            codeUpper.contains("WARN") ||
                codeUpper.contains("RETRY") ||
                codeUpper.contains("TIMEOUT") ||
                codeUpper.contains("OFFLINE") ||
                msgUpper.contains("WARN") -> GridConsoleSeverity.WARN

            else -> GridConsoleSeverity.INFO
        }
    }

    fun summarize(logs: List<TelemetryEntry>): GridConsoleCounts {
        var warnings = 0
        var errors = 0
        for (entry in logs) {
            when (classifySeverity(entry)) {
                GridConsoleSeverity.WARN -> warnings++
                GridConsoleSeverity.ERROR -> errors++
                GridConsoleSeverity.INFO -> Unit
            }
        }
        return GridConsoleCounts(
            entries = logs.size,
            warnings = warnings,
            errors = errors,
        )
    }

    fun filterLogs(
        logs: List<TelemetryEntry>,
        activeSubView: String,
        query: String,
    ): List<TelemetryEntry> {
        val errorsOnly = activeSubView.equals("errors", ignoreCase = true)
        val q = query.trim()
        return logs.filter { log ->
            if (errorsOnly && classifySeverity(log) != GridConsoleSeverity.ERROR) {
                return@filter false
            }
            if (q.isEmpty()) {
                true
            } else {
                log.code.contains(q, ignoreCase = true) ||
                    log.category.contains(q, ignoreCase = true) ||
                    log.message.contains(q, ignoreCase = true) ||
                    (log.details?.entries?.any { (k, v) -> k.contains(q, ignoreCase = true) || v.contains(q, ignoreCase = true) } == true)
            }
        }
    }

    fun formatLogsForExport(logs: List<TelemetryEntry>): String = logs.joinToString("\n") { log ->
        val level = classifySeverity(log).name
        "[${log.timestamp}] [$level] [${log.code}] ${log.message}${log.details?.let { " $it" } ?: ""}"
    }
}

/**
 * Dedicated developer Grid Console screen displaying live telemetry logs from
 * `host.errorRecoveryManager.telemetryLogs` with `ALL`/`ERRORS` sub-view filtering,
 * severity counters (`ENTRIES`, `WARN`, `ERRORS`), and `COPY`, `DOWNLOAD`, and `CLEAR` actions.
 */
@Composable
fun GridConsoleScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val telemetryLogs by host.errorRecoveryManager.telemetryLogs.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GRID_CONSOLE] ?: "all"
    var filterQuery by remember { mutableStateOf("") }
    var actionNotice by remember { mutableStateOf<String?>(null) }

    val counts = remember(telemetryLogs) { GridConsoleLogic.summarize(telemetryLogs) }
    val filtered = remember(telemetryLogs, activeSubView, filterQuery) {
        GridConsoleLogic.filterLogs(telemetryLogs, activeSubView, filterQuery)
    }

    val warnBadgeFg = ColorContrast.bestOnColor(
        container = lp.warn,
        preferred = cs.onPrimaryContainer,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val errorBadgeBg = if (counts.errors > 0) cs.error else cs.surfaceContainerHigh
    val errorBadgeFg = if (counts.errors > 0) {
        ColorContrast.bestOnColor(
            container = cs.error,
            preferred = cs.onError,
            alternate = cs.scrim,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else {
        cs.onSurfaceVariant
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(12.dp)
            .testTag("grid_console_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        ThemedToolPanel(
            title = stringResource(R.string.dest_grid_console_title),
            subtitle = pluralStringResource(R.plurals.dest_grid_console_subtitle, filtered.size, filtered.size),
            accentColor = cs.primary,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier.testTag("grid_console_entries_counter"),
                ) {
                    Text(
                        text = stringResource(R.string.dest_grid_console_entries_count, counts.entries),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = cs.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = lp.warn,
                    modifier = Modifier.testTag("grid_console_warn_counter"),
                ) {
                    Text(
                        text = stringResource(R.string.dest_grid_console_warn_count, counts.warnings),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = warnBadgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = errorBadgeBg,
                    modifier = Modifier.testTag("grid_console_errors_counter"),
                ) {
                    Text(
                        text = stringResource(R.string.dest_grid_console_errors_count, counts.errors),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = errorBadgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            ThemedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                label = { Text(stringResource(R.string.dest_grid_console_filter_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("grid_console_filter_input"),
            )

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                val copiedNoticeTemplate = pluralStringResource(R.plurals.dest_grid_console_copied_notice, filtered.size, filtered.size)
                val clearedNoticeText = stringResource(R.string.dest_grid_console_cleared_notice)
                ThemedButton(
                    enabled = filtered.isNotEmpty(),
                    onClick = {
                        val text = GridConsoleLogic.formatLogsForExport(filtered)
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("Grid Console Logs", text).toClipEntry(),
                            )
                            actionNotice = copiedNoticeTemplate
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_console_copy_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.dest_grid_console_copy))
                }
                ThemedButton(
                    enabled = filtered.isNotEmpty(),
                    onClick = {
                        val text = GridConsoleLogic.formatLogsForExport(filtered)
                        scope.launch {
                            val exportFile = withContext(Dispatchers.IO) {
                                val dir = context.getExternalFilesDir(null) ?: context.cacheDir
                                val outFile = File(dir, "grid-console-${System.currentTimeMillis()}.log")
                                outFile.writeText(text)
                                outFile
                            }
                            actionNotice = context.getString(R.string.dest_grid_console_downloaded_notice, exportFile.name)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_console_download_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.dest_grid_console_download))
                }
                ThemedButton(
                    enabled = telemetryLogs.isNotEmpty(),
                    onClick = {
                        host.errorRecoveryManager.clearTelemetry()
                        actionNotice = clearedNoticeText
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_console_clear_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.dest_grid_console_clear))
                }
            }

            actionNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("grid_console_action_notice"),
                )
            }

            Surface(
                color = cs.background,
                contentColor = lp.ok,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(
                                if (activeSubView == "errors") {
                                    R.string.dest_grid_console_errors_empty
                                } else {
                                    R.string.dest_grid_console_empty
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("grid_console_empty"),
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp)
                            .testTag("grid_console_log_list"),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(filtered, key = { it.id }) { log ->
                            val severity = GridConsoleLogic.classifySeverity(log)
                            val rowColor = when (severity) {
                                GridConsoleSeverity.ERROR -> cs.error
                                GridConsoleSeverity.WARN -> lp.warn
                                GridConsoleSeverity.INFO -> lp.ok
                            }
                            Text(
                                text = "[${severity.name}] [${log.code}] ${log.message}${log.details?.let { " $it" } ?: ""}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = rowColor,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}
