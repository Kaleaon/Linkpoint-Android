package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.core.net.ProxyValidationResult
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnFormRow
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

private sealed class ProxyStatusBanner {
    data class Running(val text: String) : ProxyStatusBanner()
    data class Success(val text: String) : ProxyStatusBanner()
    data class Error(val text: String) : ProxyStatusBanner()
}

/**
 * Formats a concise human-readable routing status summary for [config].
 */
@Composable
fun proxyRoutingStatusSummary(config: ProxyConfig): String = when {
    config.socks5Enabled && config.httpEnabled &&
        config.socks5Host.isNotBlank() && config.httpHost.isNotBlank() ->
        stringResource(FeatureSettingsR.string.settings_proxy_status_socks5_and_http, config.socks5Host, config.socks5Port, config.httpHost, config.httpPort)

    config.socks5Enabled && config.socks5Host.isNotBlank() ->
        stringResource(FeatureSettingsR.string.settings_proxy_status_socks5, config.socks5Host, config.socks5Port)

    config.httpEnabled && config.httpHost.isNotBlank() ->
        stringResource(FeatureSettingsR.string.settings_proxy_status_http, config.httpHost, config.httpPort)

    else -> stringResource(FeatureSettingsR.string.settings_proxy_status_direct)
}

/**
 * Dedicated Proxy Settings modal sheet matching Official Second Life Viewer and Firestorm
 * proxy parity (SOCKS5 UDP Proxy with Keystore-encrypted auth, HTTP Proxy, Other HTTP Traffic
 * routing, live handshake test, and Save & Apply).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxySettingsSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val savedConfig by host.proxyConfig.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val socks5PortFocusRequester = remember { FocusRequester() }
    val socks5UsernameFocusRequester = remember { FocusRequester() }
    val socks5PasswordFocusRequester = remember { FocusRequester() }
    val httpPortFocusRequester = remember { FocusRequester() }

    var socks5Enabled by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.socks5Enabled) }
    var socks5Host by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.socks5Host) }
    var socks5PortText by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.socks5Port.toString()) }
    var socks5AuthKey by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.socks5AuthMode.storageKey) }
    var socks5Username by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.socks5Username) }
    var socks5Password by remember(savedConfig) { mutableStateOf(savedConfig.socks5Password) }

    var httpEnabled by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.httpEnabled) }
    var httpHost by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.httpHost) }
    var httpPortText by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.httpPort.toString()) }

    var otherHttpKey by rememberSaveable(savedConfig) { mutableStateOf(savedConfig.otherHttpMode.storageKey) }

    var statusBanner by remember { mutableStateOf<ProxyStatusBanner?>(null) }
    var isTesting by remember { mutableStateOf(false) }
    var isApplying by remember { mutableStateOf(false) }

    fun buildDraftConfig(): ProxyConfig {
        val parsedSocks5Port = socks5PortText.trim().toIntOrNull() ?: -1
        val parsedHttpPort = httpPortText.trim().toIntOrNull() ?: -1
        return ProxyConfig(
            httpEnabled = httpEnabled,
            httpHost = httpHost.trim(),
            httpPort = parsedHttpPort,
            socks5Enabled = socks5Enabled,
            socks5Host = socks5Host.trim(),
            socks5Port = parsedSocks5Port,
            socks5AuthMode = Socks5AuthMode.fromKey(socks5AuthKey),
            socks5Username = socks5Username,
            socks5Password = socks5Password,
            otherHttpMode = OtherHttpProxyMode.fromKey(otherHttpKey),
        )
    }

    val sheetTitle = stringResource(FeatureSettingsR.string.settings_proxy_title)
    val testingLabel = stringResource(FeatureSettingsR.string.settings_proxy_test_running)
    val applyingLabel = stringResource(FeatureSettingsR.string.settings_proxy_apply_running)
    val savedBannerLabel = stringResource(FeatureSettingsR.string.settings_proxy_saved_banner)
    val rebindFailedBannerLabel = viewerStringResource("settings_proxy_rebind_failed_banner", "Proxy settings saved, but rebinding active simulator connections failed. Live traffic stayed on the previous transport.")

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = sheetTitle,
        subtitle = stringResource(FeatureSettingsR.string.settings_proxy_subtitle),
        onClose = onDismiss,
        canDismiss = !isTesting && !isApplying,
        closeTestTag = "proxy_settings_close_button",
        closeContentDescription = stringResource(FeatureSettingsR.string.settings_proxy_close_cd),
        scrollableBody = true,
        compactHeightScrollAdaptive = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("proxy_settings_sheet"),
        footer = {
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = {
                        val draft = buildDraftConfig()
                        when (val validation = draft.validate()) {
                            is ProxyValidationResult.Invalid -> {
                                statusBanner = ProxyStatusBanner.Error(validation.toLocalizedMessage(ctx))
                                return@ThemedButton
                            }

                            ProxyValidationResult.Valid -> Unit
                        }
                        isTesting = true
                        statusBanner = ProxyStatusBanner.Running(testingLabel)
                        coroutineScope.launch {
                            val result = host.testProxyConfig(draft)
                            isTesting = false
                            statusBanner = when (result) {
                                is ProxyTestResult.Success ->
                                    ProxyStatusBanner.Success(result.toLocalizedMessage(ctx))

                                is ProxyTestResult.Failure ->
                                    ProxyStatusBanner.Error(result.toLocalizedMessage(ctx))
                            }
                        }
                    },
                    enabled = !isTesting && !isApplying,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("proxy_test_button"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_proxy_test_action))
                }
                ThemedButton(
                    onClick = {
                        if (isApplying) return@ThemedButton
                        val draft = buildDraftConfig()
                        when (val validation = draft.validate()) {
                            is ProxyValidationResult.Invalid -> {
                                statusBanner = ProxyStatusBanner.Error(validation.toLocalizedMessage(ctx))
                                return@ThemedButton
                            }

                            ProxyValidationResult.Valid -> Unit
                        }
                        isApplying = true
                        statusBanner = ProxyStatusBanner.Running(applyingLabel)
                        coroutineScope.launch {
                            try {
                                val result = host.applyProxyConfig(draft)
                                statusBanner = if (result.transportRebindSucceeded) {
                                    ProxyStatusBanner.Success(savedBannerLabel)
                                } else {
                                    ProxyStatusBanner.Error(rebindFailedBannerLabel)
                                }
                            } finally {
                                isApplying = false
                            }
                        }
                    },
                    enabled = !isTesting && !isApplying,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("proxy_save_button"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_proxy_save_apply))
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            // Card 1: SOCKS5 UDP Proxy
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_socks5_card"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSectionTitle(
                        title = viewerStringResource("settings_proxy_socks5_section", "SOCKS5 UDP Proxy"),
                        fillMaxWidth = true,
                    )
                    ThemedSwitchRow(
                        title = stringResource(FeatureSettingsR.string.settings_proxy_socks5_enable_title),
                        summary = stringResource(FeatureSettingsR.string.settings_proxy_socks5_enable_summary),
                        checked = socks5Enabled,
                        onCheckedChange = { enabled ->
                            socks5Enabled = enabled
                            if (!enabled && otherHttpKey == OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey) {
                                otherHttpKey = if (httpEnabled) {
                                    OtherHttpProxyMode.USE_HTTP_PROXY.storageKey
                                } else {
                                    OtherHttpProxyMode.DIRECT.storageKey
                                }
                            }
                        },
                        modifier = Modifier.testTag("proxy_socks5_toggle"),
                    )
                    if (socks5Enabled) {
                        val hasSocks5AuthFields = socks5AuthKey == Socks5AuthMode.USERNAME_PASSWORD.storageKey
                        AdaptiveTwoColumnFormRow(
                            firstWeight = 0.7f,
                            secondWeight = 0.3f,
                            horizontalSpacing = density.listSpacing,
                            verticalSpacing = density.listSpacing,
                            first = { fieldModifier ->
                                ThemedTextField(
                                    value = socks5Host,
                                    onValueChange = { socks5Host = it },
                                    label = { Text(viewerStringResource("settings_proxy_host_label", "Host")) },
                                    placeholder = { Text(stringResource(FeatureSettingsR.string.settings_proxy_socks5_host_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Next,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { val _ = socks5PortFocusRequester.requestFocusSafely() },
                                    ),
                                    modifier = fieldModifier.testTag("proxy_socks5_host_input"),
                                )
                            },
                            second = { fieldModifier ->
                                ThemedTextField(
                                    value = socks5PortText,
                                    onValueChange = { value ->
                                        socks5PortText = value.filter { it.isDigit() }.take(5)
                                    },
                                    label = { Text(viewerStringResource("settings_proxy_port_label", "Port")) },
                                    placeholder = { Text(stringResource(FeatureSettingsR.string.settings_proxy_socks5_port_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = if (hasSocks5AuthFields) ImeAction.Next else ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { val _ = socks5UsernameFocusRequester.requestFocusSafely() },
                                        onDone = {
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                        },
                                    ),
                                    modifier = fieldModifier
                                        .focusRequester(socks5PortFocusRequester)
                                        .testTag("proxy_socks5_port_input"),
                                )
                            },
                        )

                        Text(
                            text = stringResource(FeatureSettingsR.string.settings_proxy_auth_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            ThemedChip(
                                label = stringResource(FeatureSettingsR.string.settings_proxy_auth_none),
                                selected = socks5AuthKey == Socks5AuthMode.NONE.storageKey,
                                accent = contentCs.primary,
                                role = Role.RadioButton,
                                onClick = { socks5AuthKey = Socks5AuthMode.NONE.storageKey },
                                modifier = Modifier.testTag("proxy_socks5_auth_none"),
                            )
                            ThemedChip(
                                label = stringResource(FeatureSettingsR.string.settings_proxy_auth_user_pass),
                                selected = socks5AuthKey == Socks5AuthMode.USERNAME_PASSWORD.storageKey,
                                accent = contentCs.primary,
                                role = Role.RadioButton,
                                onClick = { socks5AuthKey = Socks5AuthMode.USERNAME_PASSWORD.storageKey },
                                modifier = Modifier.testTag("proxy_socks5_auth_user_pass"),
                            )
                        }

                        if (socks5AuthKey == Socks5AuthMode.USERNAME_PASSWORD.storageKey) {
                            ThemedTextField(
                                value = socks5Username,
                                onValueChange = { socks5Username = it },
                                label = { Text(stringResource(FeatureSettingsR.string.settings_proxy_username_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Next,
                                ),
                                keyboardActions = KeyboardActions(
                                    onNext = { val _ = socks5PasswordFocusRequester.requestFocusSafely() },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(socks5UsernameFocusRequester)
                                    .testTag("proxy_socks5_username_input"),
                            )
                            ThemedTextField(
                                value = socks5Password,
                                onValueChange = { socks5Password = it },
                                label = { Text(viewerStringResource("settings_proxy_password_label", "Password")) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    },
                                ),
                                trailingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.System.Locked,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(socks5PasswordFocusRequester)
                                    .testTag("proxy_socks5_password_input"),
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                                modifier = Modifier.testTag("proxy_keystore_note"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.PermissionsShield,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(FeatureSettingsR.string.settings_proxy_keystore_note),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Card 2: HTTP Proxy
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_http_card"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSectionTitle(
                        title = viewerStringResource("settings_proxy_http_section", "HTTP Proxy"),
                        fillMaxWidth = true,
                    )
                    ThemedSwitchRow(
                        title = stringResource(FeatureSettingsR.string.settings_proxy_http_enable_title),
                        summary = stringResource(FeatureSettingsR.string.settings_proxy_http_enable_summary),
                        checked = httpEnabled,
                        onCheckedChange = { enabled ->
                            httpEnabled = enabled
                            if (!enabled && otherHttpKey == OtherHttpProxyMode.USE_HTTP_PROXY.storageKey) {
                                otherHttpKey = if (socks5Enabled) {
                                    OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey
                                } else {
                                    OtherHttpProxyMode.DIRECT.storageKey
                                }
                            }
                        },
                        modifier = Modifier.testTag("proxy_http_toggle"),
                    )
                    if (httpEnabled) {
                        AdaptiveTwoColumnFormRow(
                            firstWeight = 0.7f,
                            secondWeight = 0.3f,
                            horizontalSpacing = density.listSpacing,
                            verticalSpacing = density.listSpacing,
                            first = { fieldModifier ->
                                ThemedTextField(
                                    value = httpHost,
                                    onValueChange = { httpHost = it },
                                    label = { Text(viewerStringResource("settings_proxy_host_label", "Host")) },
                                    placeholder = { Text(stringResource(FeatureSettingsR.string.settings_proxy_http_host_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Next,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onNext = { val _ = httpPortFocusRequester.requestFocusSafely() },
                                    ),
                                    modifier = fieldModifier.testTag("proxy_http_host_input"),
                                )
                            },
                            second = { fieldModifier ->
                                ThemedTextField(
                                    value = httpPortText,
                                    onValueChange = { value ->
                                        httpPortText = value.filter { it.isDigit() }.take(5)
                                    },
                                    label = { Text(viewerStringResource("settings_proxy_port_label", "Port")) },
                                    placeholder = { Text(stringResource(FeatureSettingsR.string.settings_proxy_http_port_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                        },
                                    ),
                                    modifier = fieldModifier
                                        .focusRequester(httpPortFocusRequester)
                                        .testTag("proxy_http_port_input"),
                                )
                            },
                        )
                    }
                }
            }

            // Card 3: Other HTTP Traffic
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_other_http_card"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSectionTitle(
                        title = viewerStringResource("settings_proxy_other_section", "Other HTTP Traffic"),
                        fillMaxWidth = true,
                    )
                    Text(
                        text = viewerStringResource("settings_proxy_other_summary", "Choose how login, capabilities, and asset downloads connect"),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedChip(
                            label = viewerStringResource("settings_proxy_other_direct", "Direct"),
                            selected = otherHttpKey == OtherHttpProxyMode.DIRECT.storageKey,
                            accent = contentCs.primary,
                            role = Role.RadioButton,
                            onClick = { otherHttpKey = OtherHttpProxyMode.DIRECT.storageKey },
                            modifier = Modifier.testTag("proxy_other_http_direct"),
                        )
                        ThemedChip(
                            label = stringResource(FeatureSettingsR.string.settings_proxy_other_http),
                            selected = otherHttpKey == OtherHttpProxyMode.USE_HTTP_PROXY.storageKey,
                            accent = contentCs.primary,
                            role = Role.RadioButton,
                            onClick = { otherHttpKey = OtherHttpProxyMode.USE_HTTP_PROXY.storageKey },
                            modifier = Modifier.testTag("proxy_other_http_http"),
                        )
                        ThemedChip(
                            label = stringResource(FeatureSettingsR.string.settings_proxy_other_socks5),
                            selected = otherHttpKey == OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey,
                            accent = contentCs.primary,
                            role = Role.RadioButton,
                            onClick = { otherHttpKey = OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey },
                            modifier = Modifier.testTag("proxy_other_http_socks5"),
                        )
                    }
                }
            }

            // Inline status / validation banner
            statusBanner?.let { banner ->
                val (tone, icon, text) = when (banner) {
                    is ProxyStatusBanner.Success -> Triple(
                        StatusBadgeTone.POSITIVE,
                        LinkpointIcons.Status.CheckCircle,
                        banner.text,
                    )

                    is ProxyStatusBanner.Error -> Triple(
                        StatusBadgeTone.ERROR,
                        LinkpointIcons.Status.ErrorOutline,
                        banner.text,
                    )

                    is ProxyStatusBanner.Running -> Triple(
                        StatusBadgeTone.NEUTRAL,
                        LinkpointIcons.World.GridNetwork,
                        banner.text,
                    )
                }
                ThemedInlineStatusBanner(
                    message = text,
                    tone = tone,
                    icon = icon,
                    textStyle = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("proxy_status_banner"),
                )
            }
        }
    }
}
