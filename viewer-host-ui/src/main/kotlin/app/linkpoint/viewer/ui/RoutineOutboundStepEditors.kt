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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.OutboundDeliveryChannel
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundDeliveryStatus
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.launch
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Elevated step-configuration card for [app.linkpoint.core.mcp.AutomationStepKind.LOCAL_WEBHOOK]
 * inside [RoutineBuilderSheet], matching the approved Outbound Event Bridge design.
 */
@Composable
internal fun RoutineLocalWebhookStepEditor(
    availableWebhooks: List<OutboundWebhookEndpoint>,
    selectedEndpointId: String,
    eventName: String,
    includeContext: Boolean,
    signWithHmac: Boolean,
    isTesting: Boolean,
    lastTestResult: OutboundDeliveryResult?,
    onSelectEndpoint: (OutboundWebhookEndpoint) -> Unit,
    onEventNameChange: (String) -> Unit,
    onIncludeContextChange: (Boolean) -> Unit,
    onSignWithHmacChange: (Boolean) -> Unit,
    onSendTestEvent: (() -> Unit)?,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val selectedEndpoint = availableWebhooks.firstOrNull { it.id == selectedEndpointId }
        ?: availableWebhooks.firstOrNull()

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_outbound_webhook_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.automation_outbound_webhook_card_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val scopeLabel = if (selectedEndpoint?.isPrivateHttp == true) {
                    stringResource(UiComponentsR.string.automation_outbound_scope_local_lan)
                } else {
                    stringResource(UiComponentsR.string.automation_outbound_scope_https)
                }
                ThemedStatusBadge(
                    label = scopeLabel,
                    tone = if (selectedEndpoint?.isPrivateHttp == true) StatusBadgeTone.PRIMARY else StatusBadgeTone.POSITIVE,
                )
            }

            if (availableWebhooks.isEmpty()) {
                ThemedInlineStatusBanner(
                    message = stringResource(UiComponentsR.string.automation_outbound_no_webhooks_hint),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("routine_outbound_no_webhooks_hint"),
                )
            } else {
                Text(
                    text = stringResource(UiComponentsR.string.automation_outbound_saved_endpoint_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    for (endpoint in availableWebhooks) {
                        ThemedChip(
                            selected = selectedEndpoint?.id == endpoint.id,
                            onClick = { onSelectEndpoint(endpoint) },
                            label = {
                                Text(
                                    text = endpoint.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("routine_outbound_webhook_pick_${endpoint.id}"),
                        )
                    }
                }
                if (selectedEndpoint != null) {
                    Text(
                        text = selectedEndpoint.url,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("routine_outbound_webhook_selected_url"),
                    )
                }
            }

            ThemedTextField(
                value = eventName,
                onValueChange = { onEventNameChange(it.take(96)) },
                label = { Text(stringResource(UiComponentsR.string.automation_outbound_event_name_label)) },
                placeholder = { Text(stringResource(UiComponentsR.string.automation_outbound_event_name_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_outbound_event_name_input"),
            )

            ThemedSwitchRow(
                title = stringResource(UiComponentsR.string.automation_outbound_include_context_label),
                checked = includeContext,
                onCheckedChange = onIncludeContextChange,
                modifier = Modifier.testTag("routine_outbound_include_context_switch"),
            )

            ThemedSwitchRow(
                title = stringResource(UiComponentsR.string.automation_outbound_sign_hmac_label),
                checked = signWithHmac,
                onCheckedChange = onSignWithHmacChange,
                modifier = Modifier.testTag("routine_outbound_sign_hmac_switch"),
            )

            if (onSendTestEvent != null) {
                ThemedButton(
                    onClick = onSendTestEvent,
                    enabled = !isTesting && selectedEndpoint != null && eventName.isNotBlank(),
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_outbound_send_test_button"),
                ) {
                    Text(
                        text = if (isTesting) {
                            stringResource(UiComponentsR.string.automation_outbound_sending_test)
                        } else {
                            stringResource(UiComponentsR.string.automation_outbound_send_test_button)
                        },
                    )
                }
            }

            if (lastTestResult != null) {
                OutboundTestResultBanner(result = lastTestResult)
            }
        }
    }
}

/**
 * Elevated step-configuration card for [app.linkpoint.core.mcp.AutomationStepKind.EXTERNAL_BROADCAST]
 * inside [RoutineBuilderSheet].
 */
@Composable
internal fun RoutineExternalBroadcastStepEditor(
    availablePackages: List<OutboundPackageTarget>,
    selectedPackageName: String,
    eventName: String,
    includeContext: Boolean,
    signWithHmac: Boolean,
    isTesting: Boolean,
    lastTestResult: OutboundDeliveryResult?,
    onSelectPackageName: (String) -> Unit,
    onEventNameChange: (String) -> Unit,
    onIncludeContextChange: (Boolean) -> Unit,
    onSignWithHmacChange: (Boolean) -> Unit,
    onSendTestEvent: (() -> Unit)?,
) {
    val density = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_outbound_broadcast_card"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.PermissionsShield,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.automation_outbound_broadcast_card_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedStatusBadge(
                    label = stringResource(UiComponentsR.string.automation_outbound_scope_explicit_pkg),
                    tone = StatusBadgeTone.PRIMARY,
                )
            }

            if (availablePackages.isEmpty()) {
                ThemedInlineStatusBanner(
                    message = stringResource(UiComponentsR.string.automation_outbound_no_packages_hint),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("routine_outbound_no_packages_hint"),
                )
            } else {
                Text(
                    text = stringResource(UiComponentsR.string.automation_outbound_saved_package_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                    ThemedChip(
                        selected = selectedPackageName.isBlank(),
                        onClick = { onSelectPackageName("") },
                        label = { Text(stringResource(UiComponentsR.string.automation_outbound_all_allowlisted_packages)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_outbound_package_pick_all"),
                    )
                    for (pkg in availablePackages) {
                        ThemedChip(
                            selected = selectedPackageName == pkg.packageName,
                            onClick = { onSelectPackageName(pkg.packageName) },
                            label = {
                                Text(
                                    text = pkg.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("routine_outbound_package_pick_${pkg.packageName}"),
                        )
                    }
                }
            }

            ThemedTextField(
                value = eventName,
                onValueChange = { onEventNameChange(it.take(96)) },
                label = { Text(stringResource(UiComponentsR.string.automation_outbound_event_name_label)) },
                placeholder = { Text(stringResource(UiComponentsR.string.automation_outbound_event_name_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_outbound_event_name_input"),
            )

            ThemedSwitchRow(
                title = stringResource(UiComponentsR.string.automation_outbound_include_context_label),
                checked = includeContext,
                onCheckedChange = onIncludeContextChange,
                modifier = Modifier.testTag("routine_outbound_include_context_switch"),
            )

            ThemedSwitchRow(
                title = stringResource(UiComponentsR.string.automation_outbound_sign_hmac_label),
                checked = signWithHmac,
                onCheckedChange = onSignWithHmacChange,
                modifier = Modifier.testTag("routine_outbound_sign_hmac_switch"),
            )

            if (onSendTestEvent != null) {
                ThemedButton(
                    onClick = onSendTestEvent,
                    enabled = !isTesting && availablePackages.isNotEmpty() && eventName.isNotBlank(),
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_outbound_send_test_button"),
                ) {
                    Text(
                        text = if (isTesting) {
                            stringResource(UiComponentsR.string.automation_outbound_sending_test)
                        } else {
                            stringResource(UiComponentsR.string.automation_outbound_send_test_button)
                        },
                    )
                }
            }

            if (lastTestResult != null) {
                OutboundTestResultBanner(result = lastTestResult)
            }
        }
    }
}

@Composable
private fun OutboundTestResultBanner(result: OutboundDeliveryResult) {
    val isSuccess = result.status == OutboundDeliveryStatus.DELIVERED
    val latency = result.latencyMs ?: 0L
    val message = when {
        isSuccess && result.channel == OutboundDeliveryChannel.WEBHOOK && result.httpStatusCode != null ->
            stringResource(
                UiComponentsR.string.automation_outbound_test_delivered_http,
                result.httpStatusCode ?: 200,
                latency,
            )

        isSuccess ->
            stringResource(
                UiComponentsR.string.automation_outbound_test_delivered_broadcast,
                latency,
            )

        else ->
            stringResource(
                UiComponentsR.string.automation_outbound_test_failed,
                result.detail.ifBlank { result.status.name },
            )
    }
    ThemedInlineStatusBanner(
        message = message,
        tone = if (isSuccess) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR,
        textStyle = MaterialTheme.typography.bodySmall,
        liveRegionMode = LiveRegionMode.Polite,
        modifier = Modifier.testTag("routine_outbound_test_result_banner"),
    )
}

@Composable
internal fun RoutineOutboundStepEditorHost(
    selectedStepKind: AutomationStepKind,
    availableOutboundPackages: List<OutboundPackageTarget>,
    availableOutboundWebhooks: List<OutboundWebhookEndpoint>,
    outboundTargetId: String,
    effectiveWebhookId: String,
    eventName: String,
    includeContext: Boolean,
    signWithHmac: Boolean,
    isTesting: Boolean,
    lastTestResult: OutboundDeliveryResult?,
    onTargetIdChange: (String) -> Unit,
    onEventNameChange: (String) -> Unit,
    onIncludeContextChange: (Boolean) -> Unit,
    onSignWithHmacChange: (Boolean) -> Unit,
    onTestingChange: (Boolean) -> Unit,
    onLastTestResultChange: (OutboundDeliveryResult?) -> Unit,
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
) {
    val coroutineScope = rememberCoroutineScope()
    when (selectedStepKind) {
        AutomationStepKind.EXTERNAL_BROADCAST -> {
            RoutineExternalBroadcastStepEditor(
                availablePackages = availableOutboundPackages,
                selectedPackageName = outboundTargetId,
                eventName = eventName,
                includeContext = includeContext,
                signWithHmac = signWithHmac,
                isTesting = isTesting,
                lastTestResult = lastTestResult,
                onSelectPackageName = onTargetIdChange,
                onEventNameChange = onEventNameChange,
                onIncludeContextChange = onIncludeContextChange,
                onSignWithHmacChange = onSignWithHmacChange,
                onSendTestEvent = onTestOutboundBroadcast?.let { testFn ->
                    {
                        if (!isTesting) {
                            onTestingChange(true)
                            val pkg = outboundTargetId.ifBlank {
                                availableOutboundPackages.firstOrNull()?.packageName.orEmpty()
                            }
                            val _ = coroutineScope.launch {
                                try {
                                    onLastTestResultChange(
                                        testFn(pkg, eventName.trim(), includeContext, signWithHmac),
                                    )
                                } finally {
                                    onTestingChange(false)
                                }
                            }
                        }
                    }
                },
            )
        }

        AutomationStepKind.LOCAL_WEBHOOK -> {
            RoutineLocalWebhookStepEditor(
                availableWebhooks = availableOutboundWebhooks,
                selectedEndpointId = effectiveWebhookId,
                eventName = eventName,
                includeContext = includeContext,
                signWithHmac = signWithHmac,
                isTesting = isTesting,
                lastTestResult = lastTestResult,
                onSelectEndpoint = { endpoint -> onTargetIdChange(endpoint.id) },
                onEventNameChange = onEventNameChange,
                onIncludeContextChange = onIncludeContextChange,
                onSignWithHmacChange = onSignWithHmacChange,
                onSendTestEvent = onTestOutboundWebhook?.let { testFn ->
                    {
                        if (!isTesting && effectiveWebhookId.isNotBlank()) {
                            onTestingChange(true)
                            val _ = coroutineScope.launch {
                                try {
                                    onLastTestResultChange(
                                        testFn(effectiveWebhookId, eventName.trim(), includeContext, signWithHmac),
                                    )
                                } finally {
                                    onTestingChange(false)
                                }
                            }
                        }
                    }
                },
            )
        }

        else -> Unit
    }
}
