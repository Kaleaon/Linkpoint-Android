package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.core.net.ProxyValidationResult
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import kotlinx.coroutines.launch

private sealed class ProxyStatusBanner {
    data class Running(val text: String) : ProxyStatusBanner()
    data class Success(val text: String) : ProxyStatusBanner()
    data class Error(val text: String) : ProxyStatusBanner()
}

/**
 * Formats a concise human-readable routing status summary for [config].
 */
@Composable
internal fun proxyRoutingStatusSummary(config: ProxyConfig): String = when {
    config.socks5Enabled && config.httpEnabled &&
        config.socks5Host.isNotBlank() && config.httpHost.isNotBlank() ->
        stringResource(
            R.string.settings_proxy_status_socks5_and_http,
            config.socks5Host,
            config.socks5Port,
            config.httpHost,
            config.httpPort,
        )

    config.socks5Enabled && config.socks5Host.isNotBlank() ->
        stringResource(R.string.settings_proxy_status_socks5, config.socks5Host, config.socks5Port)

    config.httpEnabled && config.httpHost.isNotBlank() ->
        stringResource(R.string.settings_proxy_status_http, config.httpHost, config.httpPort)

    else -> stringResource(R.string.settings_proxy_status_direct)
}

/**
 * Dedicated Proxy Settings modal sheet matching Official Second Life Viewer and Firestorm
 * proxy parity (SOCKS5 UDP Proxy with Keystore-encrypted auth, HTTP Proxy, Other HTTP Traffic
 * routing, live handshake test, and Save & Apply).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ProxySettingsSheet(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val savedConfig by host.proxyConfig.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val ctx = LocalContext.current
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val coroutineScope = rememberCoroutineScope()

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

    val sheetTitle = stringResource(R.string.settings_proxy_title)
    val testingLabel = stringResource(R.string.settings_proxy_test_running)
    val savedBannerLabel = stringResource(R.string.settings_proxy_saved_banner)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = sheetTitle,
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        val effectiveMaxWidth = effectiveResponsiveMaxWidth(640.dp, LocalLinkpointLook.current.measure)
        Column(
            modifier = Modifier
                .widthIn(max = effectiveMaxWidth)
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .testTag("proxy_settings_sheet"),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.sectionSpacing, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedIconButton(
                    onClick = {
                        emitModalCloseAudio?.invoke()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("proxy_settings_close_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(R.string.settings_proxy_close_cd),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sheetTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.settings_proxy_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // Scrollable cards
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = density.sectionSpacing, vertical = density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                // Card 1: SOCKS5 UDP Proxy
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("proxy_socks5_card"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_proxy_socks5_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                        )
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_proxy_socks5_enable_title),
                            summary = stringResource(R.string.settings_proxy_socks5_enable_summary),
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedTextField(
                                    value = socks5Host,
                                    onValueChange = { socks5Host = it },
                                    label = { Text(stringResource(R.string.settings_proxy_host_label)) },
                                    placeholder = { Text(stringResource(R.string.settings_proxy_socks5_host_placeholder)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(0.7f)
                                        .testTag("proxy_socks5_host_input"),
                                )
                                ThemedTextField(
                                    value = socks5PortText,
                                    onValueChange = { value ->
                                        socks5PortText = value.filter { it.isDigit() }.take(5)
                                    },
                                    label = { Text(stringResource(R.string.settings_proxy_port_label)) },
                                    placeholder = { Text(stringResource(R.string.settings_proxy_socks5_port_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(0.3f)
                                        .testTag("proxy_socks5_port_input"),
                                )
                            }

                            Text(
                                text = stringResource(R.string.settings_proxy_auth_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            ) {
                                ThemedHudChip(
                                    label = stringResource(R.string.settings_proxy_auth_none),
                                    selected = socks5AuthKey == Socks5AuthMode.NONE.storageKey,
                                    accent = cs.primary,
                                    role = Role.RadioButton,
                                    onClick = { socks5AuthKey = Socks5AuthMode.NONE.storageKey },
                                    modifier = Modifier.testTag("proxy_socks5_auth_none"),
                                )
                                ThemedHudChip(
                                    label = stringResource(R.string.settings_proxy_auth_user_pass),
                                    selected = socks5AuthKey == Socks5AuthMode.USERNAME_PASSWORD.storageKey,
                                    accent = cs.primary,
                                    role = Role.RadioButton,
                                    onClick = { socks5AuthKey = Socks5AuthMode.USERNAME_PASSWORD.storageKey },
                                    modifier = Modifier.testTag("proxy_socks5_auth_user_pass"),
                                )
                            }

                            if (socks5AuthKey == Socks5AuthMode.USERNAME_PASSWORD.storageKey) {
                                ThemedTextField(
                                    value = socks5Username,
                                    onValueChange = { socks5Username = it },
                                    label = { Text(stringResource(R.string.settings_proxy_username_label)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("proxy_socks5_username_input"),
                                )
                                ThemedTextField(
                                    value = socks5Password,
                                    onValueChange = { socks5Password = it },
                                    label = { Text(stringResource(R.string.settings_proxy_password_label)) },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    trailingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.System.Locked,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("proxy_socks5_password_input"),
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.testTag("proxy_keystore_note"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.System.PermissionsShield,
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_proxy_keystore_note),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_proxy_http_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                        )
                        ThemedSwitchRow(
                            title = stringResource(R.string.settings_proxy_http_enable_title),
                            summary = stringResource(R.string.settings_proxy_http_enable_summary),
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                ThemedTextField(
                                    value = httpHost,
                                    onValueChange = { httpHost = it },
                                    label = { Text(stringResource(R.string.settings_proxy_host_label)) },
                                    placeholder = { Text(stringResource(R.string.settings_proxy_http_host_placeholder)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(0.7f)
                                        .testTag("proxy_http_host_input"),
                                )
                                ThemedTextField(
                                    value = httpPortText,
                                    onValueChange = { value ->
                                        httpPortText = value.filter { it.isDigit() }.take(5)
                                    },
                                    label = { Text(stringResource(R.string.settings_proxy_port_label)) },
                                    placeholder = { Text(stringResource(R.string.settings_proxy_http_port_placeholder)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(0.3f)
                                        .testTag("proxy_http_port_input"),
                                )
                            }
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_proxy_other_section),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                        )
                        Text(
                            text = stringResource(R.string.settings_proxy_other_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            ThemedHudChip(
                                label = stringResource(R.string.settings_proxy_other_direct),
                                selected = otherHttpKey == OtherHttpProxyMode.DIRECT.storageKey,
                                accent = cs.primary,
                                role = Role.RadioButton,
                                onClick = { otherHttpKey = OtherHttpProxyMode.DIRECT.storageKey },
                                modifier = Modifier.testTag("proxy_other_http_direct"),
                            )
                            ThemedHudChip(
                                label = stringResource(R.string.settings_proxy_other_http),
                                selected = otherHttpKey == OtherHttpProxyMode.USE_HTTP_PROXY.storageKey,
                                accent = cs.primary,
                                role = Role.RadioButton,
                                onClick = { otherHttpKey = OtherHttpProxyMode.USE_HTTP_PROXY.storageKey },
                                modifier = Modifier.testTag("proxy_other_http_http"),
                            )
                            ThemedHudChip(
                                label = stringResource(R.string.settings_proxy_other_socks5),
                                selected = otherHttpKey == OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey,
                                accent = cs.primary,
                                role = Role.RadioButton,
                                onClick = { otherHttpKey = OtherHttpProxyMode.USE_SOCKS5_PROXY.storageKey },
                                modifier = Modifier.testTag("proxy_other_http_socks5"),
                            )
                        }
                    }
                }

                // Inline status / validation banner
                statusBanner?.let { banner ->
                    val (bg, border, fg, icon) = when (banner) {
                        is ProxyStatusBanner.Success -> Quad(
                            lp.ok.copy(alpha = 0.14f),
                            lp.ok.copy(alpha = 0.4f),
                            lp.ok,
                            LinkpointIcons.Nav.CheckCircle,
                        )

                        is ProxyStatusBanner.Error -> Quad(
                            cs.errorContainer.copy(alpha = 0.45f),
                            cs.error.copy(alpha = 0.5f),
                            cs.error,
                            LinkpointIcons.Nav.ErrorOutline,
                        )

                        is ProxyStatusBanner.Running -> Quad(
                            cs.surfaceVariant.copy(alpha = 0.5f),
                            cs.outlineVariant,
                            cs.onSurfaceVariant,
                            LinkpointIcons.System.GridNetwork,
                        )
                    }
                    Surface(
                        color = bg,
                        border = BorderStroke(1.dp, border),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("proxy_status_banner"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = when (banner) {
                                    is ProxyStatusBanner.Success -> banner.text
                                    is ProxyStatusBanner.Error -> banner.text
                                    is ProxyStatusBanner.Running -> banner.text
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = fg,
                            )
                        }
                    }
                }
            }

            // Sticky bottom action bar
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.sectionSpacing, vertical = density.listSpacing),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val draft = buildDraftConfig()
                        when (val validation = draft.validate()) {
                            is ProxyValidationResult.Invalid -> {
                                statusBanner = ProxyStatusBanner.Error(validation.message)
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
                                is ProxyTestResult.Success -> {
                                    val msg = if (result.latencyMs > 0L) {
                                        ctx.getString(
                                            R.string.settings_proxy_test_success_latency,
                                            result.summary,
                                            result.latencyMs,
                                        )
                                    } else {
                                        result.summary
                                    }
                                    ProxyStatusBanner.Success(msg)
                                }

                                is ProxyTestResult.Failure -> ProxyStatusBanner.Error(result.message)
                            }
                        }
                    },
                    enabled = !isTesting,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("proxy_test_button"),
                ) {
                    Text(stringResource(R.string.settings_proxy_test_action))
                }
                ThemedButton(
                    onClick = {
                        val draft = buildDraftConfig()
                        when (val validation = draft.validate()) {
                            is ProxyValidationResult.Invalid -> {
                                statusBanner = ProxyStatusBanner.Error(validation.message)
                                return@ThemedButton
                            }

                            ProxyValidationResult.Valid -> {
                                val _ = host.updateProxyConfig(draft)
                                statusBanner = ProxyStatusBanner.Success(savedBannerLabel)
                            }
                        }
                    },
                    enabled = !isTesting,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("proxy_save_button"),
                ) {
                    Text(stringResource(R.string.settings_proxy_save_apply))
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
