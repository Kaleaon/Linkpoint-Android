package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun rememberErrorRecoveryBannerActive(host: ViewerHost): Boolean {
    val isOnline by host.errorRecoveryManager.isOnline.collectAsStateWithLifecycle()
    val isRetrying by host.errorRecoveryManager.isRetrying.collectAsStateWithLifecycle()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val autoReconnectState by host.autoReconnectState.collectAsStateWithLifecycle()
    val isReconnecting = sessionState == ConnectionState.RECONNECTING || autoReconnectState.isActive
    return !isOnline || isRetrying || isReconnecting
}

@Composable
fun ErrorRecoveryBanner(host: ViewerHost, modifier: Modifier = Modifier) {
    val isOnline by host.errorRecoveryManager.isOnline.collectAsStateWithLifecycle()
    val isRetrying by host.errorRecoveryManager.isRetrying.collectAsStateWithLifecycle()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val autoReconnectState by host.autoReconnectState.collectAsStateWithLifecycle()
    val isReconnecting = sessionState == ConnectionState.RECONNECTING || autoReconnectState.isActive

    if (isOnline && !isRetrying && !isReconnecting) return

    val statusText = when {
        autoReconnectState is AutoReconnectState.WaitingForNetwork ->
            stringResource(ViewerResourceBridge.stringResByName("error_recovery_waiting_network", "Waiting for network to reconnect…"))

        autoReconnectState is AutoReconnectState.Scheduled -> {
            val st = autoReconnectState as AutoReconnectState.Scheduled
            stringResource(ViewerResourceBridge.stringResByName("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…"), st.attempt, st.maxAttempts)
        }

        autoReconnectState is AutoReconnectState.Attempting -> {
            val st = autoReconnectState as AutoReconnectState.Attempting
            stringResource(ViewerResourceBridge.stringResByName("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…"), st.attempt, st.maxAttempts)
        }

        !isOnline -> stringResource(ViewerResourceBridge.stringResByName("error_recovery_reconnecting", "Network disconnected. Reconnecting automatically…"))

        else -> stringResource(FeatureWorldToolsR.string.error_recovery_retrying)
    }

    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val bannerBg = if (!isOnline) cs.errorContainer else extra.warn
    val bannerFg = if (!isOnline) cs.onErrorContainer else extra.onWarn

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("error_recovery_banner"),
        containerColor = bannerBg,
        contentColor = bannerFg,
    ) {
        LinkpointLoadingState(
            modifier = Modifier.fillMaxWidth(),
            layout = LinkpointLoadingLayout.Inline,
            size = 16.dp,
            label = statusText,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            labelColor = bannerFg,
            labelStyle = MaterialTheme.typography.bodySmall.copy(
                color = bannerFg,
                fontWeight = FontWeight.Medium,
            ),
            boundedAnimation = true,
            action = if (isOnline) {
                {
                    ThemedButton(
                        onClick = { host.retryActiveRecovery() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("error_recovery_retry_button"),
                        colors = ButtonDefaults.textButtonColors(contentColor = bannerFg),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            } else {
                null
            },
        )
    }
}

@Composable
fun ErrorRecoveryModal(
    host: ViewerHost,
    onNavigateFallback: (NavDestination) -> Unit,
    safeHomeDestination: NavDestination = resolveHomeDestination(),
) {
    val activeError by host.errorRecoveryManager.activeError.collectAsStateWithLifecycle()
    val telemetryLogs by host.errorRecoveryManager.telemetryLogs.collectAsStateWithLifecycle()
    val endpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    var showTelemetry by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val err = activeError ?: return
    var reportNotice by remember(err.code, err.message) { mutableStateOf<String?>(null) }
    var sendingToEndpoint by remember(err.code, err.message) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val look = LocalLinkpointLook.current

    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_connection_recovery", "Connection Recovery")),
        accentColor = cs.error,
        onDismissRequest = { host.errorRecoveryManager.clearActiveError() },
        maxWidth = 480.dp,
    ) {
        val contentCs = MaterialTheme.colorScheme
        ThemedSurface(
            containerColor = contentCs.surfaceContainerLowest,
            contentColor = contentCs.onSurface,
            shape = look.cardShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding)) {
                Text(
                    text = err.errorCode.formatLocalized(),
                    style = MaterialTheme.typography.bodyMedium.copy(color = contentCs.onSurface),
                )
                Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.microSpacing))
                Text(
                    text = stringResource(FeatureWorldToolsR.string.core_recovery_attempts_progress, err.attempts, err.maxRetries),
                    style = MaterialTheme.typography.labelSmall.copy(color = contentCs.onSurfaceVariant),
                )
            }
        }

        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                onClick = { host.retryActiveRecovery() },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.primary,
                    contentColor = contentCs.onPrimary,
                ),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_retry", "Retry")))
            }

            ThemedButton(
                onClick = {
                    host.errorRecoveryManager.clearActiveError()
                    if (host.session.state.value == ConnectionState.CONNECTED) {
                        val _ = runCatching { host.session.teleportHome() }
                    } else {
                        onNavigateFallback(safeHomeDestination)
                    }
                },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = extra.ok,
                    contentColor = extra.onOk,
                ),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_safe_home", "Safe Home")))
            }
        }

        ThemedButton(
            onClick = {
                host.errorRecoveryManager.clearActiveError()
                host.logout()
            },
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Text(stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_return_to_login", "Return to Login")), color = contentCs.onSurface)
        }

        reportNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall,
                color = extra.ok,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("error_recovery_report_notice"),
            )
        }

        ThemedButton(
            onClick = { showTelemetry = !showTelemetry },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Text(
                text = stringResource(
                    if (showTelemetry) {
                        ViewerResourceBridge.stringResByName("core_recovery_hide_technical_details", "Hide Technical Details")
                    } else {
                        ViewerResourceBridge.stringResByName("core_recovery_show_technical_details", "Show Technical Details")
                    },
                ),
                color = contentCs.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        }

        if (showTelemetry) {
            ThemedSurface(
                containerColor = contentCs.background,
                contentColor = extra.ok,
                shape = look.cardShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_issue", "Issue: %1\$s (%2\$s)"), err.code, err.category),
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = extra.ok,
                            fontWeight = FontWeight.Medium,
                            fontFamily = look.monoFontFamily,
                        ),
                    )
                    for (log in telemetryLogs.takeLast(50)) {
                        Text(
                            text = "[${log.code}] ${log.message}${log.details?.let { " $it" } ?: ""}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = extra.ok,
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            ),
                        )
                    }
                }
            }

            ThemedButton(
                onClick = {
                    host.errorRecoveryManager.clearActiveError()
                    onNavigateFallback(NavDestination.CHAT)
                },
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_view_chat", "View Chat")), color = contentCs.onSurface)
            }

            val ctx = androidx.compose.ui.platform.LocalContext.current
            if (AutoBugReporter.isValidEndpoint(endpoint)) {
                ThemedButton(
                    enabled = !sendingToEndpoint && !uploadingReports,
                    onClick = {
                        sendingToEndpoint = true
                        val captured = host.bugReporter.captureEvent(
                            severity = app.linkpoint.core.diagnostics.BugReportSeverity.NETWORK_ERROR,
                            title = "[${err.code}] ${err.category}",
                            message = err.debugMessage,
                            details = "attempts=${err.attempts}; details=${err.details ?: emptyMap<String, String>()}",
                        )
                        scope.launch {
                            try {
                                reportNotice = if (captured != null) {
                                    host.bugReporter.uploadReportByIdNow(captured.id).message
                                } else {
                                    ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_capture_failed", "Could not capture diagnostic bug report."))
                                }
                            } finally {
                                sendingToEndpoint = false
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = contentCs.secondary,
                        contentColor = contentCs.onSecondary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_error_recovery_send_report_cd", "Send recovery diagnostic report")) }
                        .testTag("error_recovery_send_endpoint_button"),
                ) {
                    Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        stringResource(
                            if (sendingToEndpoint || uploadingReports) {
                                ViewerResourceBridge.stringResByName("shell_bug_report_sending_to_endpoint", "Sending Report…")
                            } else {
                                ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report")
                            },
                        ),
                    )
                }
            }

            ThemedButton(
                onClick = {
                    val captured = host.bugReporter.captureEvent(
                        severity = app.linkpoint.core.diagnostics.BugReportSeverity.NETWORK_ERROR,
                        title = "[${err.code}] ${err.category}",
                        message = err.message,
                        details = "attempts=${err.attempts}; details=${err.details ?: emptyMap<String, String>()}",
                    )
                    if (captured != null) {
                        host.bugReporter.shareReport(ctx, captured)
                    }
                },
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_error_recovery_share_bug_report", "Share Bug Report")), color = contentCs.primary)
            }
        }
    }
}
