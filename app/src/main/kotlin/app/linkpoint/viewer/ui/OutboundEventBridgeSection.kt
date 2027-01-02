package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.OutboundDeliveryChannel
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundDeliveryStatus
import app.linkpoint.core.mcp.OutboundEventPayload
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookAuthMode
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.OutboundWebhookUrlValidator
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.launch

/**
 * Outbound Event Bridge management section in [McpControlCenterScreen].
 *
 * Disabled by default. Lets users toggle outbound delivery, manage allowlisted Android packages
 * (e.g. Tasker, MacroDroid), manage saved webhook endpoints (with Keystore-backed secrets),
 * send one-tap synthetic Test Events, and inspect recent delivery outcomes.
 */
@Composable
internal fun OutboundEventBridgeSection(
    host: ViewerHost,
    onCopySecret: (label: String, secret: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by host.outboundEventBridgeEnabled.collectAsStateWithLifecycle()
    val killEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val packages by host.outboundBroadcastPackages.collectAsStateWithLifecycle()
    val webhooks by host.outboundWebhookEndpoints.collectAsStateWithLifecycle()
    val hmacSecret by host.outboundBroadcastHmacSecret.collectAsStateWithLifecycle()
    val recentDeliveries by host.outboundRecentDeliveries.collectAsStateWithLifecycle()

    var lastTestResult by remember { mutableStateOf<OutboundDeliveryResult?>(null) }
    var testingTargetKey by remember { mutableStateOf<String?>(null) }

    OutboundEventBridgeCard(
        enabled = enabled,
        killEngaged = killEngaged,
        packages = packages,
        webhooks = webhooks,
        hmacSecret = hmacSecret,
        recentDeliveries = recentDeliveries,
        testingTargetKey = testingTargetKey,
        lastTestResult = lastTestResult,
        onToggleEnabled = host::setOutboundEventBridgeEnabled,
        onCopyHmacSecret = {
            if (hmacSecret.isNotEmpty()) {
                onCopySecret(context.getString(R.string.outbound_bridge_hmac_secret_label), hmacSecret)
            }
        },
        onRotateHmacSecret = host::rotateOutboundBroadcastHmacSecret,
        onAddPackage = host::addOrUpdateOutboundPackage,
        onRemovePackage = host::removeOutboundPackage,
        onTestPackage = { pkg ->
            if (testingTargetKey == null) {
                testingTargetKey = "pkg:${pkg.packageName}"
                val _ = scope.launch {
                    try {
                        lastTestResult = host.sendTestOutboundBroadcast(
                            packageName = pkg.packageName,
                            eventName = OutboundEventPayload.TEST_EVENT_NAME,
                            includeContext = true,
                            signWithHmac = pkg.signWithHmac,
                        )
                    } finally {
                        testingTargetKey = null
                    }
                }
            }
        },
        onSaveWebhook = host::saveOutboundWebhookEndpoint,
        onRemoveWebhook = host::removeOutboundWebhookEndpoint,
        onTestWebhook = { endpoint ->
            if (testingTargetKey == null) {
                testingTargetKey = "wh:${endpoint.id}"
                val _ = scope.launch {
                    try {
                        lastTestResult = host.sendTestOutboundWebhook(
                            endpointId = endpoint.id,
                            eventName = OutboundEventPayload.TEST_EVENT_NAME,
                            includeContext = true,
                            signWithHmac = endpoint.authMode == OutboundWebhookAuthMode.HMAC_SHA256,
                        )
                    } finally {
                        testingTargetKey = null
                    }
                }
            }
        },
        onClearDeliveries = host::clearOutboundRecentDeliveries,
    )
}

@Composable
internal fun OutboundEventBridgeCard(
    enabled: Boolean,
    killEngaged: Boolean,
    packages: List<OutboundPackageTarget>,
    webhooks: List<OutboundWebhookEndpoint>,
    hmacSecret: String,
    recentDeliveries: List<OutboundDeliveryResult>,
    testingTargetKey: String?,
    lastTestResult: OutboundDeliveryResult?,
    onToggleEnabled: (Boolean) -> Unit,
    onCopyHmacSecret: () -> Unit,
    onRotateHmacSecret: () -> Unit,
    onAddPackage: (OutboundPackageTarget) -> Unit,
    onRemovePackage: (String) -> Unit,
    onTestPackage: (OutboundPackageTarget) -> Unit,
    onSaveWebhook: (OutboundWebhookEndpoint, String?) -> Unit,
    onRemoveWebhook: (String) -> Unit,
    onTestWebhook: (OutboundWebhookEndpoint) -> Unit,
    onClearDeliveries: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var pkgNameInput by remember { mutableStateOf("") }
    var pkgLabelInput by remember { mutableStateOf("") }
    var webhookLabelInput by remember { mutableStateOf("") }
    var webhookUrlInput by remember { mutableStateOf("") }
    var webhookAllowPrivateHttp by remember { mutableStateOf(false) }
    var webhookAuthMode by remember { mutableStateOf(OutboundWebhookAuthMode.HMAC_SHA256) }
    var webhookSecretInput by remember { mutableStateOf("") }

    val urlValidation = remember(webhookUrlInput, webhookAllowPrivateHttp) {
        if (webhookUrlInput.isBlank()) {
            null
        } else {
            OutboundWebhookUrlValidator.validateUrl(webhookUrlInput, webhookAllowPrivateHttp)
        }
    }
    val urlError = (urlValidation as? app.linkpoint.core.mcp.OutboundUrlValidationResult.Invalid)?.reason
    val canSaveWebhook = webhookUrlInput.isNotBlank() && urlError == null

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mcp_outbound_event_bridge_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(title = stringResource(R.string.outbound_bridge_card_title))
            Text(
                text = stringResource(R.string.outbound_bridge_card_summary),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            ThemedSwitchRow(
                title = stringResource(R.string.outbound_bridge_toggle_label),
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("mcp_outbound_bridge_switch"),
            )

            if (killEngaged) {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.outbound_bridge_kill_switch_blocked),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("mcp_outbound_bridge_kill_switch_banner"),
                )
            }

            if (lastTestResult != null) {
                val isOk = lastTestResult.status == OutboundDeliveryStatus.DELIVERED
                val latency = lastTestResult.latencyMs ?: 0L
                val summary = if (isOk) {
                    if (lastTestResult.channel == OutboundDeliveryChannel.WEBHOOK && lastTestResult.httpStatusCode != null) {
                        "${lastTestResult.targetLabel} · HTTP ${lastTestResult.httpStatusCode} ($latency ms)"
                    } else {
                        "${lastTestResult.targetLabel} · $latency ms"
                    }
                } else {
                    "${lastTestResult.targetLabel} · ${lastTestResult.detail.ifBlank { lastTestResult.status.name }}"
                }
                ThemedInlineStatusBanner(
                    message = summary,
                    tone = if (isOk) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("mcp_outbound_bridge_test_result"),
                )
            }

            if (enabled) {
                // ---- Keystore HMAC Signing Secret ----
                Text(
                    text = stringResource(R.string.outbound_bridge_hmac_secret_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                val maskedSecret = if (hmacSecret.length >= 8) {
                    "${hmacSecret.take(4)}••••••••${hmacSecret.takeLast(4)}"
                } else {
                    "••••••••"
                }
                Text(
                    text = maskedSecret,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    modifier = Modifier.testTag("mcp_outbound_bridge_hmac_secret"),
                )
                AdaptiveCompactActionRow(
                    spacing = density.listSpacing,
                    primaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = onCopyHmacSecret,
                            enabled = hmacSecret.isNotEmpty(),
                            variant = ThemedButtonVariant.TONAL,
                            modifier = buttonModifier.testTag("mcp_outbound_bridge_copy_secret"),
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.outbound_bridge_copy_secret))
                        }
                    },
                    secondaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = onRotateHmacSecret,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = buttonModifier.testTag("mcp_outbound_bridge_rotate_secret"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.outbound_bridge_rotate_secret))
                        }
                    },
                )

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                // ---- Allowlisted Android Packages ----
                Text(
                    text = stringResource(R.string.outbound_bridge_packages_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    val hasTasker = packages.any { it.packageName == OutboundPackageTarget.TASKER_PACKAGE }
                    val hasMacroDroid = packages.any { it.packageName == OutboundPackageTarget.MACRODROID_PACKAGE }
                    ThemedChip(
                        selected = hasTasker,
                        onClick = {
                            if (!hasTasker) {
                                onAddPackage(
                                    OutboundPackageTarget(
                                        packageName = OutboundPackageTarget.TASKER_PACKAGE,
                                        label = "Tasker",
                                    ),
                                )
                            }
                        },
                        label = { Text(stringResource(R.string.outbound_bridge_quick_add_tasker)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_outbound_quick_add_tasker"),
                    )
                    ThemedChip(
                        selected = hasMacroDroid,
                        onClick = {
                            if (!hasMacroDroid) {
                                onAddPackage(
                                    OutboundPackageTarget(
                                        packageName = OutboundPackageTarget.MACRODROID_PACKAGE,
                                        label = "MacroDroid",
                                    ),
                                )
                            }
                        },
                        label = { Text(stringResource(R.string.outbound_bridge_quick_add_macrodroid)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_outbound_quick_add_macrodroid"),
                    )
                }

                if (packages.isEmpty()) {
                    Text(
                        text = stringResource(R.string.outbound_bridge_packages_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    for (pkg in packages) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("mcp_outbound_package_row_${pkg.packageName}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pkg.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = pkg.packageName,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                onClick = { onTestPackage(pkg) },
                                enabled = testingTargetKey == null && !killEngaged,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_outbound_package_test_${pkg.packageName}"),
                            ) {
                                Text(stringResource(R.string.outbound_bridge_test_button))
                            }
                            ThemedIconButton(
                                onClick = { onRemovePackage(pkg.packageName) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("mcp_outbound_package_remove_${pkg.packageName}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(R.string.outbound_bridge_remove_cd),
                                    tint = cs.error,
                                )
                            }
                        }
                    }
                }

                ThemedTextField(
                    value = pkgNameInput,
                    onValueChange = { pkgNameInput = it.take(128) },
                    label = { Text(stringResource(R.string.outbound_bridge_package_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_outbound_package_input"),
                )
                ThemedTextField(
                    value = pkgLabelInput,
                    onValueChange = { pkgLabelInput = it.take(64) },
                    label = { Text(stringResource(R.string.outbound_bridge_package_label_input)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_outbound_package_label_input"),
                )
                ThemedButton(
                    onClick = {
                        onAddPackage(
                            OutboundPackageTarget(
                                packageName = pkgNameInput.trim(),
                                label = pkgLabelInput.trim(),
                            ),
                        )
                        pkgNameInput = ""
                        pkgLabelInput = ""
                    },
                    enabled = OutboundPackageTarget.isValidAndroidPackageName(pkgNameInput),
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_outbound_add_package_button"),
                ) {
                    Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.outbound_bridge_add_package_button))
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                // ---- Saved Webhook Endpoints ----
                Text(
                    text = stringResource(R.string.outbound_bridge_webhooks_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )

                if (webhooks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.outbound_bridge_webhooks_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    for (endpoint in webhooks) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("mcp_outbound_webhook_row_${endpoint.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = endpoint.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = endpoint.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                onClick = { onTestWebhook(endpoint) },
                                enabled = testingTargetKey == null && !killEngaged,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_outbound_webhook_test_${endpoint.id}"),
                            ) {
                                Text(stringResource(R.string.outbound_bridge_test_button))
                            }
                            ThemedIconButton(
                                onClick = { onRemoveWebhook(endpoint.id) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("mcp_outbound_webhook_remove_${endpoint.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Trash,
                                    contentDescription = stringResource(R.string.outbound_bridge_remove_cd),
                                    tint = cs.error,
                                )
                            }
                        }
                    }
                }

                ThemedTextField(
                    value = webhookLabelInput,
                    onValueChange = { webhookLabelInput = it.take(64) },
                    label = { Text(stringResource(R.string.outbound_bridge_webhook_label_input)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_outbound_webhook_label_input"),
                )
                ThemedTextField(
                    value = webhookUrlInput,
                    onValueChange = { webhookUrlInput = it.take(512) },
                    label = { Text(stringResource(R.string.outbound_bridge_webhook_url_input)) },
                    isError = urlError != null,
                    errorMessage = urlError,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mcp_outbound_webhook_url_input"),
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.outbound_bridge_webhook_allow_private_http),
                    checked = webhookAllowPrivateHttp,
                    onCheckedChange = { webhookAllowPrivateHttp = it },
                    modifier = Modifier.testTag("mcp_outbound_webhook_private_http_switch"),
                )
                Text(
                    text = stringResource(R.string.outbound_bridge_webhook_auth_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    for (mode in OutboundWebhookAuthMode.entries) {
                        val modeLabel = when (mode) {
                            OutboundWebhookAuthMode.HMAC_SHA256 -> stringResource(R.string.outbound_bridge_webhook_auth_hmac)
                            OutboundWebhookAuthMode.BEARER_TOKEN -> stringResource(R.string.outbound_bridge_webhook_auth_bearer)
                            OutboundWebhookAuthMode.NONE -> stringResource(R.string.outbound_bridge_webhook_auth_none)
                        }
                        ThemedChip(
                            selected = webhookAuthMode == mode,
                            onClick = { webhookAuthMode = mode },
                            label = { Text(modeLabel) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_outbound_webhook_auth_${mode.name.lowercase()}"),
                        )
                    }
                }
                if (webhookAuthMode != OutboundWebhookAuthMode.NONE) {
                    ThemedTextField(
                        value = webhookSecretInput,
                        onValueChange = { webhookSecretInput = it.take(256) },
                        label = { Text(stringResource(R.string.outbound_bridge_webhook_secret_input)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mcp_outbound_webhook_secret_input"),
                    )
                }
                ThemedButton(
                    onClick = {
                        val endpoint = OutboundWebhookEndpoint(
                            id = "",
                            label = webhookLabelInput.trim(),
                            url = webhookUrlInput.trim(),
                            allowPrivateHttp = webhookAllowPrivateHttp,
                            authMode = webhookAuthMode,
                        )
                        val secretToSave = if (webhookAuthMode == OutboundWebhookAuthMode.NONE) {
                            ""
                        } else {
                            webhookSecretInput.trim().takeIf { it.isNotEmpty() }
                        }
                        onSaveWebhook(endpoint, secretToSave)
                        webhookLabelInput = ""
                        webhookUrlInput = ""
                        webhookAllowPrivateHttp = false
                        webhookSecretInput = ""
                    },
                    enabled = canSaveWebhook,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_outbound_add_webhook_button"),
                ) {
                    Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.outbound_bridge_add_webhook_button))
                }

                // ---- Recent Delivery Results ----
                if (recentDeliveries.isNotEmpty()) {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.outbound_bridge_deliveries_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ThemedButton(
                            onClick = onClearDeliveries,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_outbound_deliveries_clear"),
                        ) {
                            Text(stringResource(R.string.outbound_bridge_deliveries_clear))
                        }
                    }
                    for (delivery in recentDeliveries.take(5)) {
                        val tone = when (delivery.status) {
                            OutboundDeliveryStatus.DELIVERED -> StatusBadgeTone.POSITIVE
                            OutboundDeliveryStatus.BLOCKED_DISABLED -> StatusBadgeTone.WARNING
                            else -> StatusBadgeTone.ERROR
                        }
                        val deliveryLatency = delivery.latencyMs ?: 0L
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("mcp_outbound_delivery_${delivery.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${delivery.targetLabel} · ${delivery.eventName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val detail = if (delivery.status == OutboundDeliveryStatus.DELIVERED) {
                                    delivery.httpStatusCode?.let { "HTTP $it · $deliveryLatency ms" }
                                        ?: "$deliveryLatency ms"
                                } else {
                                    delivery.detail.ifBlank { delivery.status.name }
                                }
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedStatusBadge(
                                label = if (delivery.isTest) {
                                    stringResource(R.string.outbound_bridge_delivery_test_tag)
                                } else {
                                    delivery.status.name
                                },
                                tone = tone,
                            )
                        }
                    }
                }
            }
        }
    }
}
