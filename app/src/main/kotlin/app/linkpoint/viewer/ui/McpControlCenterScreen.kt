package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.McpUrlValidation
import app.linkpoint.core.tools.McpTransport
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.McpBridgeService
import app.linkpoint.viewer.McpConnectionBlock
import app.linkpoint.viewer.McpConnectionReadinessProblem
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.security.SensitiveClipboard
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityFilterChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow

/**
 * Full **MCP Agent Control Center** (accessible pre-login & in-world):
 * - Start/Stop Linkpoint's Streamable HTTP (`2025-03-26`) & Internet WSS Relay MCP bridge
 * - Select access scope: Device Only (`127.0.0.1`), Private Wi-Fi/LAN, Public Tunnel (`https://`),
 *   or Encrypted Internet WSS Relay (`wss://`) for NAT/carrier bypass
 * - One-tap Permission Governance Presets (`Safe Default`, `Guided`, `Full App & Test Mode`)
 * - Emergency Kill Switch, per-tool `Off` / `Ask` / `Allow` governance matrix, and Live Audit Trail
 */
@Composable
fun McpControlCenterScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val context = LocalContext.current
    val status by host.mcpStatus.collectAsStateWithLifecycle()
    val accessScope by host.mcpAccessScope.collectAsStateWithLifecycle()
    val relayState by host.mcpRelayState.collectAsStateWithLifecycle()
    val publicUrlStored by host.mcpPublicEndpointUrl.collectAsStateWithLifecycle()
    val relayUrlStored by host.mcpRelayUrl.collectAsStateWithLifecycle()
    val port by host.mcpPort.collectAsStateWithLifecycle()
    val token by host.mcpBearerToken.collectAsStateWithLifecycle()
    val relayToken by host.mcpRelayToken.collectAsStateWithLifecycle()
    val permissions by host.mcpPermissions.collectAsStateWithLifecycle()
    val pending by host.mcpPendingApprovals.collectAsStateWithLifecycle()
    val auditLog by host.mcpAuditLog.collectAsStateWithLifecycle()
    val killEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val approvalTimeoutMs by host.mcpApprovalTimeoutMs.collectAsStateWithLifecycle()
    val appFunctionsSync by host.appFunctionsSyncState.collectAsStateWithLifecycle()

    var showToken by remember { mutableStateOf(false) }
    var showRotateTokenConfirm by remember { mutableStateOf(false) }
    var showClearAuditConfirm by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }
    var presetNotice by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf<McpToolCategory?>(null) }
    var publicUrlInput by remember(publicUrlStored) { mutableStateOf(publicUrlStored) }
    var relayUrlInput by remember(relayUrlStored) { mutableStateOf(relayUrlStored) }

    LaunchedEffect(Unit) {
        host.ensureMcpTokensLoadedAsync()
    }
    LaunchedEffect(publicUrlStored) {
        if (publicUrlInput != publicUrlStored) publicUrlInput = publicUrlStored
    }
    LaunchedEffect(relayUrlStored) {
        if (relayUrlInput != relayUrlStored) relayUrlInput = relayUrlStored
    }
    // Text-only status confirmations without a manual close button: when Android accessibility
    // returns Long.MAX_VALUE (WCAG 2.2 G198), AccessibleAutoDismissEffect skips auto-dismiss and
    // the notice clears on the next user action or when leaving McpControlCenterScreen.
    AccessibleAutoDismissEffect(
        key = copiedNotice,
        baseTimeoutMs = 4_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { copiedNotice = null },
    )
    AccessibleAutoDismissEffect(
        key = presetNotice,
        baseTimeoutMs = 4_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { presetNotice = null },
    )

    val isRunning = status is McpRuntimeStatus.Running || status is McpRuntimeStatus.Starting
    val running = status as? McpRuntimeStatus.Running
    val primaryDisplayUrl = when (accessScope) {
        McpAccessScope.INTERNET_RELAY -> relayUrlStored.ifBlank { "wss://your-relay.example.com/mcp-relay" }

        McpAccessScope.REMOTE_PUBLIC -> running?.publicEndpointUrl?.takeIf { it.isNotBlank() }
            ?: publicUrlStored.ifBlank { "https://your-tunnel.example.com/mcp" }

        McpAccessScope.LAN -> running?.endpointUrl ?: "https://<wifi-ip>:$port/mcp"

        McpAccessScope.LOOPBACK -> running?.endpointUrl ?: "http://127.0.0.1:$port/mcp"
    }

    fun copyText(
        label: String,
        text: String,
        isSensitive: Boolean = false,
    ) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(SensitiveClipboard.newPlainText(label, text, isSensitive = isSensitive))
        copiedNotice = context.getString(R.string.settings_mcp_control_center_copied_notice, label)
    }

    ResponsiveLazyColumn(
        modifier = modifier.fillMaxSize(),
        listModifier = Modifier.testTag("mcp_control_center_list"),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.sectionSpacing),
        applyShellOverlayBottomPadding = true,
    ) {
        item { Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing)) }

        // ---- Emergency Kill Switch Banner / Panic Control ----
        item {
            McpKillSwitchCard(
                killEngaged = killEngaged,
                onResetKillSwitch = { host.resetMcpKillSwitch() },
                onTriggerKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.CONTROL_CENTER) },
            )
        }

        // ---- Live Pending Approvals (if any) ----
        if (pending.isNotEmpty()) {
            item {
                McpApprovalOverlayCard(
                    pending = pending.first(),
                    queueCount = pending.size,
                    onDecision = { id, choice -> host.resolveMcpApproval(id, choice) },
                    onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.APPROVAL_CARD) },
                    onExtend = { id -> host.extendMcpApproval(id) },
                )
            }
        }

        // ---- Curated On-Device Quick Routines ----
        item {
            QuickRoutinesMcpCard(host = host)
        }

        // ---- On-Device AI Agents (Android 17 Platform AppFunctions) ----
        item {
            AppFunctionsControlCard(
                syncState = appFunctionsSync,
                killEngaged = killEngaged,
                onToggleEnabled = { host.setAppFunctionsEnabled(it) },
            )
        }

        // ---- Opt-In External Routine Intent Bridge (API 29-35) ----
        item {
            ExternalRoutineIntentSection(host = host, onCopyToken = { label, value -> copyText(label, value, isSensitive = true) })
        }

        // ---- Server Endpoint, Internet Access & Security Card ----
        item {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(LinkpointIcons.System.AutomationBot, contentDescription = null, tint = contentCs.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_mcp_control_center_mcp_server_internet_bridge),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.semantics { heading() },
                            )
                            val statusSummary =
                                when (val st = status) {
                                    is McpRuntimeStatus.Running -> {
                                        if (st.scope == McpAccessScope.INTERNET_RELAY) {
                                            stringResource(
                                                R.string.settings_mcp_control_center_status_running_relay,
                                                stringResource(st.scope.labelRes()),
                                                McpBridgeService.localizedRelayStatusText(context, relayState),
                                            )
                                        } else {
                                            stringResource(
                                                R.string.settings_mcp_control_center_status_running,
                                                stringResource(st.scope.labelRes()),
                                            )
                                        }
                                    }

                                    McpRuntimeStatus.Starting -> {
                                        stringResource(R.string.settings_mcp_control_center_status_starting)
                                    }

                                    is McpRuntimeStatus.Failed -> {
                                        stringResource(
                                            R.string.settings_mcp_control_center_status_failed,
                                            McpBridgeService.localizedFailureReason(context, st.reason),
                                        )
                                    }

                                    McpRuntimeStatus.Stopped -> {
                                        stringResource(R.string.settings_mcp_control_center_status_stopped)
                                    }
                                }
                            Text(
                                text = statusSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status is McpRuntimeStatus.Failed) contentCs.error else contentCs.onSurfaceVariant,
                                modifier = (
                                    if (status is McpRuntimeStatus.Failed) {
                                        Modifier.linkpointAssertiveAlert()
                                    } else {
                                        Modifier.linkpointPoliteStatus()
                                    }
                                    ).testTag("mcp_server_status_text"),
                            )
                        }
                    }

                    ThemedSwitchRow(
                        title = stringResource(R.string.shell_mcp_enable_server),
                        summary = stringResource(R.string.shell_mcp_enable_server_summary),
                        checked = isRunning,
                        onCheckedChange = { host.setMcpServerEnabled(it) },
                        modifier = Modifier.testTag("mcp_enable_switch"),
                    )

                    Text(
                        text = stringResource(R.string.settings_mcp_control_center_network_access_scope),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        for (scopeMode in McpAccessScope.entries) {
                            val icon =
                                when (scopeMode) {
                                    McpAccessScope.LOOPBACK -> LinkpointIcons.System.PermissionsShield
                                    McpAccessScope.LAN -> LinkpointIcons.System.Wifi
                                    McpAccessScope.REMOTE_PUBLIC -> LinkpointIcons.World.PublicGlobe
                                    McpAccessScope.INTERNET_RELAY -> LinkpointIcons.System.Cloud
                                }
                            ThemedChip(
                                selected = accessScope == scopeMode,
                                onClick = { host.setMcpAccessScope(scopeMode) },
                                leadingIcon = {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(stringResource(scopeMode.labelRes())) },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_scope_${scopeMode.name.lowercase()}"),
                            )
                        }
                    }
                    Text(
                        text = stringResource(accessScope.summaryRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )

                    if (accessScope == McpAccessScope.LAN ||
                        accessScope == McpAccessScope.REMOTE_PUBLIC ||
                        accessScope == McpAccessScope.INTERNET_RELAY
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = contentCs.opaqueContainerColors(ContainerTone.TERTIARY).container,
                            contentColor = contentCs.opaqueContainerColors(ContainerTone.TERTIARY).content,
                            shape = look.cardShape,
                            useDefaultBorder = false,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text =
                                stringResource(
                                    R.string.settings_mcp_control_center_internet_security_active_tls_https,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.opaqueContainerColors(ContainerTone.TERTIARY).content,
                                modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                            )
                        }
                    }

                    if (accessScope == McpAccessScope.REMOTE_PUBLIC) {
                        val validation = McpRelayProtocol.validatePublicEndpointUrl(publicUrlInput)
                        val isError = publicUrlInput.isNotBlank() && validation is McpUrlValidation.Invalid
                        ThemedTextField(
                            value = publicUrlInput,
                            onValueChange = { publicUrlInput = it },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.settings_mcp_control_center_public_https_url_tunnel_reverse,
                                    ),
                                )
                            },
                            placeholder = {
                                Text(
                                    stringResource(
                                        R.string.settings_mcp_control_center_https_linkpoint_mcp_example_com,
                                    ),
                                )
                            },
                            singleLine = true,
                            isError = isError,
                            errorMessage = (validation as? McpUrlValidation.Invalid)
                                ?.let { McpBridgeService.localizedUrlValidationReason(context, it) }
                                ?.takeIf { isError },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            supportingText = {
                                Text(
                                    when {
                                        publicUrlInput.isBlank() -> {
                                            stringResource(R.string.shell_mcp_public_url_hint, port)
                                        }

                                        validation is McpUrlValidation.Invalid -> {
                                            McpBridgeService.localizedUrlValidationReason(context, validation)
                                        }

                                        validation is McpUrlValidation.Valid -> {
                                            stringResource(R.string.shell_mcp_allowlisted_host_active, validation.normalizedUrl)
                                        }

                                        else -> {
                                            ""
                                        }
                                    },
                                )
                            },
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("mcp_public_url_input"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                            ThemedButton(
                                onClick = {
                                    host.setMcpPublicEndpointUrl(publicUrlInput)
                                    copiedNotice = context.getString(R.string.settings_mcp_control_center_public_https_endpoint_updated_notice)
                                },
                                enabled = validation is McpUrlValidation.Valid,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_apply_public_url_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.settings_mcp_control_center_apply_public_url))
                            }
                        }
                    }

                    if (accessScope == McpAccessScope.INTERNET_RELAY) {
                        val validation = McpRelayProtocol.validateRelayUrl(relayUrlInput)
                        val isError = relayUrlInput.isNotBlank() && validation is McpUrlValidation.Invalid
                        ThemedTextField(
                            value = relayUrlInput,
                            onValueChange = { relayUrlInput = it },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.settings_mcp_control_center_encrypted_relay_websocket_url_wss,
                                    ),
                                )
                            },
                            placeholder = {
                                Text(
                                    stringResource(R.string.settings_mcp_control_center_wss_relay_example_com_mcp),
                                )
                            },
                            singleLine = true,
                            isError = isError,
                            errorMessage = (validation as? McpUrlValidation.Invalid)
                                ?.let { McpBridgeService.localizedUrlValidationReason(context, it) }
                                ?.takeIf { isError },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            supportingText = {
                                Text(
                                    when {
                                        relayUrlInput.isBlank() -> {
                                            stringResource(R.string.shell_mcp_relay_url_hint)
                                        }

                                        validation is McpUrlValidation.Invalid -> {
                                            McpBridgeService.localizedUrlValidationReason(context, validation)
                                        }

                                        else -> {
                                            stringResource(
                                                R.string.shell_mcp_relay_status_format,
                                                McpBridgeService.localizedRelayStatusText(context, relayState),
                                            )
                                        }
                                    },
                                )
                            },
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("mcp_relay_url_input"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                            ThemedButton(
                                onClick = {
                                    host.setMcpRelayUrl(relayUrlInput)
                                    copiedNotice = context.getString(R.string.settings_mcp_control_center_wss_relay_url_updated_notice)
                                },
                                enabled = validation is McpUrlValidation.Valid,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_apply_relay_url_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.settings_mcp_control_center_apply_relay_url))
                            }
                        }
                    }

                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    Text(
                        text = stringResource(
                            if (accessScope == McpAccessScope.INTERNET_RELAY) {
                                R.string.shell_mcp_relay_endpoint_url
                            } else {
                                R.string.shell_mcp_endpoint_url
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                    McpCodeBlockSurface {
                        Column(modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                            Text(
                                text = primaryDisplayUrl,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                            )
                            if (running != null && running.localLoopbackUrl != primaryDisplayUrl) {
                                Text(
                                    text =
                                    stringResource(
                                        R.string.settings_mcp_control_center_local_loopback,
                                        running.localLoopbackUrl,
                                    ),
                                    style =
                                    MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                    ),
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    val tlsFingerprint = running?.tlsCertFingerprintSha256
                    if (!tlsFingerprint.isNullOrBlank()) {
                        Text(
                            text = stringResource(R.string.settings_mcp_control_center_tls_cert_fingerprint),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        McpCodeBlockSurface {
                            Text(
                                text = tlsFingerprint,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                modifier =
                                Modifier
                                    .padding(LocalLinkpointDensity.current.listSpacing)
                                    .testTag("mcp_tls_fingerprint_text"),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                            ThemedButton(
                                onClick = { copyText(context.getString(R.string.settings_mcp_control_center_clipboard_label_tls_fingerprint), tlsFingerprint) },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_copy_tls_fingerprint_button"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Copy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.settings_mcp_control_center_copy_tls_fingerprint))
                            }
                        }
                    }

                    Text(
                        stringResource(R.string.settings_mcp_control_center_bearer_token_android_keystore),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                    val hiddenBearerTokenLabel = stringResource(R.string.settings_mcp_control_center_bearer_token_hidden_cd)
                    McpCodeBlockSurface {
                        Text(
                            text = if (showToken) token else "••••••••••••••••••••••••••••••••",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                            modifier = Modifier
                                .padding(LocalLinkpointDensity.current.listSpacing)
                                .then(
                                    if (showToken) {
                                        Modifier
                                    } else {
                                        Modifier.semantics { contentDescription = hiddenBearerTokenLabel }
                                    },
                                )
                                .testTag("mcp_bearer_token_value"),
                        )
                    }

                    if (accessScope == McpAccessScope.INTERNET_RELAY) {
                        Text(
                            text = stringResource(R.string.settings_mcp_control_center_relay_registration_token),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        val hiddenRelayTokenLabel = stringResource(R.string.settings_mcp_control_center_relay_token_hidden_cd)
                        McpCodeBlockSurface {
                            Text(
                                text = if (showToken) relayToken else "••••••••••••••••••••••••••••••••",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                modifier = Modifier
                                    .padding(LocalLinkpointDensity.current.listSpacing)
                                    .then(
                                        if (showToken) {
                                            Modifier
                                        } else {
                                            Modifier.semantics { contentDescription = hiddenRelayTokenLabel }
                                        },
                                    )
                                    .testTag("mcp_relay_token_value"),
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_mcp_control_center_relay_token_separation_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        ThemedFlowActionRow {
                            ThemedButton(
                                onClick = { copyText(context.getString(R.string.settings_mcp_control_center_relay_registration_token), relayToken, isSensitive = true) },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_copy_relay_token_button"),
                            ) {
                                Icon(LinkpointIcons.System.AuthKey, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.settings_mcp_control_center_copy_relay_token))
                            }
                            ThemedButton(
                                onClick = {
                                    host.rotateMcpRelayToken()
                                    copiedNotice = context.getString(R.string.settings_mcp_control_center_relay_token_rotated_notice)
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_rotate_relay_token_button"),
                            ) {
                                Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.settings_mcp_control_center_rotate_relay_token))
                            }
                        }
                    }

                    var showMcpQrSheet by remember { mutableStateOf(false) }
                    var includeMcpQrSecrets by remember { mutableStateOf(false) }

                    fun buildClientConfigSnippet(): String = buildMcpClientConfigSnippet(accessScope, primaryDisplayUrl, token, relayToken, tlsFingerprint)

                    McpCopyConnectionBlockButton(
                        accessScope = accessScope,
                        relayUrlStored = relayUrlStored,
                        primaryDisplayUrl = primaryDisplayUrl,
                        token = token,
                        relayToken = relayToken,
                        tlsFingerprint = tlsFingerprint,
                        serverRunning = running != null,
                        onCopy = { label, text, sensitive -> copyText(label, text, isSensitive = sensitive) },
                    )

                    ThemedFlowActionRow {
                        ThemedButton(
                            onClick = {
                                includeMcpQrSecrets = false
                                showMcpQrSheet = true
                            },
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("mcp_show_qr_button"),
                            variant = ThemedButtonVariant.TONAL,
                        ) {
                            Icon(LinkpointIcons.Action.QrCode, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(R.string.qr_action_show))
                        }
                        ThemedButton(
                            onClick = { copyText(context.getString(R.string.settings_mcp_control_center_clipboard_label_mcp_url), primaryDisplayUrl) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_url_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(R.string.settings_mcp_control_center_copy_url))
                        }
                        ThemedButton(
                            onClick = { copyText(context.getString(R.string.settings_mcp_control_center_clipboard_label_bearer_token), token, isSensitive = true) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_token_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.System.AuthKey, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(R.string.settings_mcp_control_center_copy_token))
                        }
                        ThemedButton(
                            onClick = { copyText(context.getString(R.string.settings_mcp_control_center_clipboard_label_client_json), buildClientConfigSnippet(), isSensitive = true) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_snippet_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(R.string.settings_mcp_control_center_copy_client_config))
                        }
                    }

                    if (showMcpQrSheet) {
                        val mcpTransport =
                            if (accessScope == McpAccessScope.INTERNET_RELAY) {
                                McpTransport.WEBSOCKET_RELAY
                            } else {
                                McpTransport.STREAMABLE_HTTP
                            }
                        val mcpQrPayload =
                            remember(
                                primaryDisplayUrl,
                                mcpTransport,
                                tlsFingerprint,
                                token,
                                relayToken,
                                includeMcpQrSecrets,
                            ) {
                                PairingPayloadCodec.encodeMcp(
                                    endpointUrl = primaryDisplayUrl,
                                    transport = mcpTransport,
                                    tlsFingerprintSha256 = tlsFingerprint,
                                    bearerToken = token,
                                    relayToken = if (accessScope == McpAccessScope.INTERNET_RELAY) relayToken else null,
                                    includeSecrets = includeMcpQrSecrets,
                                )
                            }
                        val mcpSummaryRows =
                            buildList {
                                add(QrSummaryRow(stringResource(R.string.qr_summary_endpoint), primaryDisplayUrl))
                                if (!tlsFingerprint.isNullOrBlank()) {
                                    add(QrSummaryRow(stringResource(R.string.qr_summary_tls), "SHA256: $tlsFingerprint"))
                                }
                            }
                        QrPairingSheet(
                            title = stringResource(R.string.qr_sheet_title_mcp),
                            qrPayload = mcpQrPayload,
                            summaryRows = mcpSummaryRows,
                            isSensitive = includeMcpQrSecrets,
                            copyActionLabel = stringResource(R.string.qr_copy_client_config),
                            onCopyClick = { copyText(context.getString(R.string.settings_mcp_control_center_clipboard_label_client_json), buildClientConfigSnippet(), isSensitive = true) },
                            onDismiss = {
                                includeMcpQrSecrets = false
                                showMcpQrSheet = false
                            },
                            showSecretsToggle = true,
                            includeSecretsChecked = includeMcpQrSecrets,
                            onIncludeSecretsChange = { includeMcpQrSecrets = it },
                        )
                    }

                    AdaptiveCompactActionRow(
                        spacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        primaryAction = { buttonModifier ->
                            ThemedButton(
                                onClick = { showToken = !showToken },
                                modifier = buttonModifier.testTag("mcp_reveal_token_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(
                                    if (showToken) LinkpointIcons.Action.VisibilityOff else LinkpointIcons.Action.VisibilityOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(if (showToken) R.string.shell_mcp_hide_token else R.string.shell_mcp_reveal_token))
                            }
                        },
                        secondaryAction = { buttonModifier ->
                            ThemedButton(
                                onClick = { showRotateTokenConfirm = true },
                                modifier = buttonModifier.testTag("mcp_rotate_token_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(R.string.settings_mcp_control_center_rotate_token))
                            }
                        },
                    )

                    copiedNotice?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                            modifier =
                            Modifier
                                .linkpointPoliteStatus(msg)
                                .testTag("mcp_server_copied_notice"),
                        )
                    }
                }
            }
        }

        // ---- Approval Prompt Timeout Presets (WCAG 2.2 SC 2.2.1 G180) ----
        item {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.settings_mcp_control_center_approval_timeout_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.settings_mcp_control_center_approval_timeout_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                    ) {
                        for (presetMs in McpPolicyController.APPROVAL_TIMEOUT_PRESETS_MS) {
                            val seconds = presetMs / 1000L
                            ThemedChip(
                                selected = approvalTimeoutMs == presetMs,
                                onClick = { host.setMcpApprovalTimeoutMs(presetMs) },
                                label = { Text("${seconds}s") },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_approval_timeout_${seconds}s"),
                            )
                        }
                    }
                }
            }
        }

        // ---- Quick Permission Governance Presets ----
        item {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val innerCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.settings_mcp_control_center_quick_permission_profiles),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(R.string.settings_mcp_control_center_switch_quickly_between_locked_down),
                        style = MaterialTheme.typography.bodySmall,
                        color = innerCs.onSurfaceVariant,
                    )
                    ThemedFlowActionRow {
                        for (profile in McpPermissionProfile.entries) {
                            ThemedButton(
                                onClick = {
                                    host.applyMcpPermissionProfile(profile)
                                    presetNotice =
                                        context.getString(
                                            R.string.settings_mcp_control_center_applied_preset,
                                            context.getString(profile.labelRes()),
                                        )
                                },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_profile_${profile.name.lowercase()}"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(profile.labelRes()))
                            }
                        }
                    }
                    presetNotice?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = innerCs.primary,
                            modifier =
                            Modifier
                                .linkpointPoliteStatus(msg)
                                .testTag("mcp_preset_confirmation_notice"),
                        )
                    }
                }
            }
        }

        // ---- Per-Tool Permission Matrix ----
        item {
            ThemedSectionTitle(pluralStringResource(R.plurals.shell_mcp_per_tool_permissions, McpCatalog.TOOLS.size, McpCatalog.TOOLS.size))
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text(stringResource(R.string.settings_controller_mapping_dia_all)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                for (cat in McpToolCategory.entries) {
                    ThemedChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(stringResource(cat.labelRes())) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
            }
        }

        val filteredTools =
            if (selectedCategory == null) {
                McpCatalog.TOOLS
            } else {
                McpCatalog.TOOLS.filter { it.category == selectedCategory }
            }
        items(filteredTools, key = { it.name }) { tool ->
            val currentPerm = permissions[tool.name] ?: tool.defaultPermission
            val localizedToolTitle = LocalizedCommandPalette.localizedToolTitle(
                context = context,
                toolName = tool.name,
                fallbackTitle = tool.title,
            )
            val localizedToolDescription = LocalizedCommandPalette.localizedToolDescription(
                context = context,
                toolName = tool.name,
                fallbackDescription = tool.description,
            )
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val surfaceCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    AdaptiveCompactEntityHeader(
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                        title = {
                            Text(
                                text = localizedToolTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        trailing = {
                            Text(
                                text = stringResource(tool.category.labelRes()),
                                style = MaterialTheme.typography.labelSmall,
                                color = surfaceCs.primary,
                            )
                        },
                    )
                    Text(
                        text = localizedToolDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = surfaceCs.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        for (perm in McpToolPermission.entries) {
                            val disabledAllow = tool.requireConfirmationFloor && perm == McpToolPermission.ALLOW
                            ThemedEntityFilterChip(
                                label = stringResource(perm.labelRes()),
                                entityName = localizedToolTitle,
                                selected = currentPerm == perm,
                                enabled = !disabledAllow,
                                onClick = { host.setMcpToolPermission(tool.name, perm) },
                                modifier = Modifier.testTag("mcp_perm_${tool.name}_${perm.name.lowercase()}"),
                            )
                        }
                    }
                    if (tool.requireConfirmationFloor) {
                        Text(
                            text =
                            stringResource(
                                R.string.settings_mcp_control_center_safety_floor_world_building_tools,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = surfaceCs.tertiary,
                        )
                    }
                }
            }
        }

        // ---- Live Audit Trail ----
        item {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                title = {
                    ThemedSectionTitle(stringResource(R.string.shell_mcp_live_audit_trail, auditLog.size))
                },
                trailing = if (auditLog.isNotEmpty()) {
                    {
                        ThemedButton(
                            onClick = { showClearAuditConfirm = true },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_clear_audit_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.ClearList, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(R.string.settings_cache_settings_clear))
                        }
                    }
                } else {
                    null
                },
            )
        }

        if (auditLog.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.settings_mcp_control_center_no_agent_tool_calls_recorded),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        } else {
            items(auditLog.take(30), key = { it.id }) { entry ->
                val toneColor =
                    when (entry.decision) {
                        McpAuditDecision.KILLED,
                        McpAuditDecision.DENIED_BY_USER,
                        McpAuditDecision.DENIED_BY_POLICY,
                        -> cs.error

                        McpAuditDecision.TIMED_OUT, McpAuditDecision.ERROR -> cs.tertiary

                        else -> cs.primary
                    }
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLowest,
                    shape = look.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val sheetCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        AdaptiveCompactEntityHeader(
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                            verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                            title = {
                                val auditTime = LocaleFormatters.formatLocalizedTime(entry.timestampMs)
                                Text(
                                    text = "$auditTime · ${entry.event.localizedActionLabel()}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            },
                            trailing = {
                                Text(
                                    text = stringResource(entry.decision.labelRes()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = toneColor,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            },
                        )
                        Text(
                            text = "${entry.actor.localizedLabel()} — ${entry.event.localizedSummary()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = sheetCs.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing)) }
    }

    if (showRotateTokenConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_mcp_confirm_rotate_token_title),
            message = stringResource(R.string.settings_mcp_confirm_rotate_token_message),
            confirmLabel = stringResource(R.string.settings_mcp_control_center_rotate_token),
            onConfirm = {
                showRotateTokenConfirm = false
                host.rotateMcpBearerToken()
                copiedNotice = context.getString(R.string.settings_mcp_control_center_bearer_token_rotated_notice)
            },
            onDismiss = { showRotateTokenConfirm = false },
            confirmTestTag = "mcp_rotate_token_confirm",
        )
    }

    if (showClearAuditConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_mcp_confirm_clear_audit_title),
            message =
            pluralStringResource(
                R.plurals.settings_mcp_confirm_clear_audit_message,
                auditLog.size,
                auditLog.size,
            ),
            confirmLabel = stringResource(R.string.settings_cache_settings_clear),
            onConfirm = {
                showClearAuditConfirm = false
                host.clearMcpAuditLog()
            },
            onDismiss = { showClearAuditConfirm = false },
            confirmTestTag = "mcp_clear_audit_confirm",
        )
    }
}

@Composable
private fun QuickRoutinesMcpCard(host: ViewerHost) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mcp_quick_routines_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.quick_routines_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.quick_routines_mcp_card_summary),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            QuickRoutinesSection(
                host = host,
                showSectionTitle = false,
            )
        }
    }
}

@Composable
private fun AppFunctionsControlCard(
    syncState: app.linkpoint.viewer.appfunctions.AppFunctionsSyncSnapshot,
    killEngaged: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val look = LocalLinkpointLook.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mcp_app_functions_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
                leading = {
                    Icon(LinkpointIcons.System.AutomationBot, contentDescription = null, tint = contentCs.primary)
                },
                title = {
                    Text(
                        text = stringResource(R.string.settings_mcp_appfunctions_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    val syncSummary = when {
                        killEngaged -> pluralStringResource(
                            R.plurals.settings_mcp_appfunctions_kill_switch_summary,
                            syncState.totalFunctionCount,
                            syncState.totalFunctionCount,
                        )

                        syncState.masterEnabled -> pluralStringResource(
                            R.plurals.settings_mcp_appfunctions_enabled_summary,
                            syncState.totalFunctionCount,
                            syncState.enabledFunctionCount,
                            syncState.totalFunctionCount,
                        )

                        else -> pluralStringResource(
                            R.plurals.settings_mcp_appfunctions_disabled_summary,
                            syncState.totalFunctionCount,
                            syncState.totalFunctionCount,
                        )
                    }
                    Text(
                        text = syncSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (killEngaged) contentCs.error else contentCs.onSurfaceVariant,
                        modifier = (
                            if (killEngaged) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            }
                            ).testTag("mcp_app_functions_status_text"),
                    )
                },
                trailing = {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = if (syncState.enabledFunctionCount > 0) {
                            contentCs.primaryContainer
                        } else {
                            contentCs.surfaceVariant
                        },
                        shape = look.cardShape,
                        useDefaultBorder = false,
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.settings_mcp_appfunctions_synced_badge,
                                syncState.totalFunctionCount,
                                syncState.enabledFunctionCount,
                                syncState.totalFunctionCount,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (syncState.enabledFunctionCount > 0) {
                                contentCs.onPrimaryContainer
                            } else {
                                contentCs.onSurfaceVariant
                            },
                            modifier = Modifier
                                .padding(
                                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    vertical = LocalLinkpointDensity.current.microSpacing,
                                )
                                .testTag("mcp_app_functions_synced_count"),
                        )
                    }
                },
            )

            ThemedSwitchRow(
                title = stringResource(R.string.settings_mcp_appfunctions_master_switch_title),
                summary = stringResource(R.string.settings_mcp_appfunctions_master_switch_summary),
                checked = syncState.masterEnabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("mcp_app_functions_switch"),
            )

            if (!syncState.isPlatformSupported) {
                Text(
                    text = stringResource(R.string.settings_mcp_appfunctions_requires_api36),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ExternalRoutineIntentSection(
    host: ViewerHost,
    onCopyToken: (label: String, token: String) -> Unit,
) {
    val context = LocalContext.current
    val enabled by host.externalRoutineIntentEnabled.collectAsStateWithLifecycle()
    val triggerToken by host.externalRoutineTriggerToken.collectAsStateWithLifecycle()
    ExternalRoutineIntentCard(
        enabled = enabled,
        triggerToken = triggerToken,
        onToggleEnabled = { host.setExternalRoutineIntentEnabled(it) },
        onCopyToken = {
            if (triggerToken.isNotEmpty()) {
                onCopyToken(context.getString(R.string.external_routine_intent_token_label), triggerToken)
            }
        },
        onRotateToken = { host.rotateExternalRoutineTriggerToken() },
    )
}

@Composable
private fun ExternalRoutineIntentCard(
    enabled: Boolean,
    triggerToken: String,
    onToggleEnabled: (Boolean) -> Unit,
    onCopyToken: () -> Unit,
    onRotateToken: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mcp_external_routine_intent_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.external_routine_intent_card_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.external_routine_intent_card_summary),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            ThemedSwitchRow(
                title = stringResource(R.string.external_routine_intent_toggle_label),
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("mcp_external_routine_intent_switch"),
            )
            if (enabled) {
                Text(
                    text = stringResource(R.string.external_routine_intent_token_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
                val maskedToken = if (triggerToken.length >= 8) {
                    "${triggerToken.take(4)}••••••••${triggerToken.takeLast(4)}"
                } else {
                    "••••••••"
                }
                Text(
                    text = maskedToken,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    modifier = Modifier.testTag("mcp_external_routine_intent_token"),
                )
                AdaptiveCompactActionRow(
                    spacing = density.listSpacing,
                    primaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = onCopyToken,
                            enabled = triggerToken.isNotEmpty(),
                            variant = ThemedButtonVariant.TONAL,
                            modifier = buttonModifier.testTag("mcp_external_routine_intent_copy"),
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.external_routine_intent_copy_token))
                        }
                    },
                    secondaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = onRotateToken,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = buttonModifier.testTag("mcp_external_routine_intent_rotate"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.external_routine_intent_rotate_token))
                        }
                    },
                )
            }
        }
    }
}

private fun buildMcpClientConfigSnippet(
    accessScope: McpAccessScope,
    primaryDisplayUrl: String,
    token: String,
    relayToken: String,
    tlsFingerprint: String?,
): String = if (accessScope == McpAccessScope.INTERNET_RELAY) {
    """
        {
          "mcpServers": {
            "linkpoint": {
              "type": "websocket-relay",
              "relayUrl": "$primaryDisplayUrl",
              "headers": {
                "Authorization": "Bearer $relayToken"
              },
              "envelope": {
                "bearerToken": "$token"
              }
            }
          }
        }
    """.trimIndent()
} else {
    val tlsLine =
        tlsFingerprint
            ?.let { fp ->
                ",\n          \"tlsFingerprintSha256\": \"$fp\""
            }.orEmpty()
    """
        {
          "mcpServers": {
            "linkpoint": {
              "type": "streamable-http",
              "url": "$primaryDisplayUrl"$tlsLine,
              "headers": {
                "Authorization": "Bearer $token"
              }
            }
          }
        }
    """.trimIndent()
}

@Composable
private fun McpCopyConnectionBlockButton(
    accessScope: McpAccessScope,
    relayUrlStored: String,
    primaryDisplayUrl: String,
    token: String,
    relayToken: String,
    tlsFingerprint: String?,
    serverRunning: Boolean,
    onCopy: (String, String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val connectionBlockLabel =
        stringResource(R.string.settings_mcp_control_center_clipboard_label_connection_block)
    ThemedButton(
        onClick = {
            // Internet first: when a relay URL is configured the block carries the relay's
            // client address — reachable from anywhere, device dials out, no PC/bridge —
            // even before the relay scope is selected, with the scope step named as the
            // NOT READY reason until it is.
            val relayConfigured = relayUrlStored.isNotBlank() &&
                !McpConnectionBlock.isPlaceholderEndpoint(relayUrlStored)
            onCopy(
                connectionBlockLabel,
                McpConnectionBlock.build(
                    transport = if (relayConfigured) {
                        McpConnectionBlock.TRANSPORT_RELAY
                    } else {
                        McpConnectionBlock.TRANSPORT_HTTP
                    },
                    endpointUrl = if (relayConfigured) {
                        McpConnectionBlock.clientRelayEndpoint(relayUrlStored)
                    } else {
                        primaryDisplayUrl
                    },
                    bearerToken = token,
                    relayToken = if (relayConfigured) relayToken else null,
                    tlsFingerprintSha256 = tlsFingerprint,
                    serverRunning = serverRunning &&
                        (!relayConfigured || accessScope == McpAccessScope.INTERNET_RELAY),
                    extraProblems = if (
                        relayConfigured && accessScope != McpAccessScope.INTERNET_RELAY
                    ) {
                        setOf(McpConnectionReadinessProblem.RELAY_SCOPE_NOT_SELECTED)
                    } else {
                        emptySet()
                    },
                    strings = localizedMcpConnectionBlockStrings(context),
                ),
                true,
            )
        },
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("mcp_copy_connection_block_button"),
        variant = ThemedButtonVariant.TONAL,
    ) {
        Icon(
            LinkpointIcons.Action.Copy,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
        Text(
            stringResource(
                R.string.settings_mcp_control_center_copy_connection_block,
            ),
        )
    }
}

@Composable
private fun McpKillSwitchCard(
    killEngaged: Boolean,
    onResetKillSwitch: () -> Unit,
    onTriggerKillSwitch: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
    ThemedCard(
        containerColor = if (killEngaged) errorColors.container else null,
        contentColor = if (killEngaged) errorColors.content else null,
        border = if (killEngaged) look.borderStroke(color = cs.error, width = look.emphasisBorderWidth()) else null,
        accentBarColor = if (killEngaged) cs.error else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = if (killEngaged) LinkpointIcons.Status.Dangerous else LinkpointIcons.System.PermissionsShield,
                    contentDescription = stringResource(
                        if (killEngaged) R.string.shell_mcp_kill_switch_engaged_cd else R.string.shell_mcp_safety_active_cd,
                    ),
                    tint = if (killEngaged) errorColors.content else contentCs.primary,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (killEngaged) {
                                R.string.shell_mcp_emergency_kill_switch_engaged
                            } else {
                                R.string.shell_mcp_agent_safety_kill_switch
                            },
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (killEngaged) contentCs.onErrorContainer else contentCs.onSurface,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = stringResource(
                            if (killEngaged) {
                                R.string.shell_mcp_kill_switch_halted_desc
                            } else {
                                R.string.shell_mcp_kill_switch_ready_desc
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (killEngaged) contentCs.onErrorContainer else contentCs.onSurfaceVariant,
                        modifier = (
                            if (killEngaged) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            }
                            ).testTag("mcp_kill_switch_status_text"),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                if (killEngaged) {
                    ThemedButton(
                        onClick = onResetKillSwitch,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_rearm_kill_switch_button"),
                    ) {
                        Text(stringResource(R.string.settings_mcp_control_center_re_arm_mcp_server))
                    }
                } else {
                    ThemedButton(
                        onClick = onTriggerKillSwitch,
                        colors =
                        ButtonDefaults.buttonColors(
                            containerColor = contentCs.error,
                            contentColor = contentCs.onError,
                        ),
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_kill_switch_button"),
                    ) {
                        Icon(LinkpointIcons.Status.Dangerous, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.settings_mcp_control_center_emergency_kill_switch))
                    }
                }
            }
        }
    }
}

@Composable
private fun McpCodeBlockSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = LocalLinkpointLook.current.inputShape,
        useDefaultBorder = false,
        modifier = modifier.fillMaxWidth(),
        content = content,
    )
}
