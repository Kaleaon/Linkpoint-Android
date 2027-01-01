package app.linkpoint.viewer.ui

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.ProbedGridInfo
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.viewer.DiscoveredLanGrid
import app.linkpoint.viewer.LanGridDiscoveryClient
import app.linkpoint.viewer.NsdLanGridDiscoveryClient
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun AddCustomGridDialog(
    onDismiss: () -> Unit,
    onAddGrid: suspend (rawUri: String, nickname: String) -> Unit,
    onAddGridWithTransport: (
        suspend (
            rawUri: String,
            nickname: String,
            allowCleartextCaps: Boolean,
            allowInsecureTls: Boolean,
        ) -> Unit
    )? = null,
    onAddGridWithTlsPin: (
        suspend (
            rawUri: String,
            nickname: String,
            allowCleartextCaps: Boolean,
            allowInsecureTls: Boolean,
            tlsFingerprintSha256: String?,
        ) -> Unit
    )? = null,
    initialUri: String = "",
    initialLabel: String = "",
    initialTlsFingerprintSha256: String? = null,
    onApplyScannedInviteCode: (String) -> Unit = {},
    discoveryClientFactory: ((Context) -> LanGridDiscoveryClient)? = null,
    editingGrid: Grid? = null,
    onSaveEditedGrid: (
        suspend (
            existingKey: String,
            rawUri: String,
            nickname: String,
            allowCleartextCaps: Boolean,
            allowInsecureTls: Boolean,
        ) -> Unit
    )? = null,
    onRefreshGridInfo: (
        suspend (
            existingKey: String,
            rawUri: String,
            nickname: String,
            allowCleartextCaps: Boolean,
            allowInsecureTls: Boolean,
        ) -> Grid
    )? = null,
    onProbeGridInfo: (
        suspend (
            rawUri: String,
            allowCleartextCaps: Boolean,
            allowInsecureTls: Boolean,
            tlsFingerprintSha256: String?,
        ) -> ProbedGridInfo
    )? = null,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEditMode = editingGrid != null
    val editingGridKey = editingGrid?.key
    var uriText by rememberSaveable(editingGridKey, initialUri) {
        mutableStateOf(editingGrid?.loginUrl ?: initialUri)
    }
    var nicknameText by rememberSaveable(editingGridKey, initialLabel) {
        mutableStateOf(editingGrid?.label ?: initialLabel)
    }
    var probing by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var refreshStatusMessage by remember(editingGridKey) { mutableStateOf<String?>(null) }
    var allowCleartextCaps by rememberSaveable(editingGridKey) {
        mutableStateOf(editingGrid?.allowCleartextCaps ?: false)
    }
    var allowInsecureTls by rememberSaveable(editingGridKey) {
        mutableStateOf(editingGrid?.allowInsecureTls ?: false)
    }
    var tlsFingerprintSha256 by rememberSaveable(editingGridKey, initialTlsFingerprintSha256) {
        mutableStateOf(editingGrid?.tlsFingerprintSha256 ?: initialTlsFingerprintSha256)
    }
    var resolvedGrid by remember(editingGridKey) { mutableStateOf(editingGrid) }
    var probedGridInfo by remember(editingGridKey) { mutableStateOf<ProbedGridInfo?>(null) }
    var pendingLocalRegionConfirm by remember { mutableStateOf<PairingPayload.LocalRegion?>(null) }
    var discoveredGrids by remember { mutableStateOf<List<DiscoveredLanGrid>>(emptyList()) }
    var scanningNearby by remember { mutableStateOf(false) }

    val endpointChangesCacheNamespace = remember(editingGrid, uriText) {
        val original = editingGrid ?: return@remember false
        val normalized = runCatching { LoginClient.normalizeLoginUri(uriText) }.getOrNull()
            ?: return@remember false
        GridCacheKey.fromIdentity(original.key, normalized) != GridCacheKey.fromGrid(original)
    }

    if (!isEditMode) {
        DisposableEffect(context, discoveryClientFactory) {
            val client = discoveryClientFactory?.invoke(context) ?: NsdLanGridDiscoveryClient(context)
            client.start(
                onGridsChanged = { grids ->
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        discoveredGrids = grids
                    } else {
                        val _ = scope.launch { discoveredGrids = grids }
                    }
                },
                onScanningChanged = { scanning ->
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        scanningNearby = scanning
                    } else {
                        val _ = scope.launch { scanningNearby = scanning }
                    }
                },
            )
            onDispose {
                client.stop()
            }
        }
    }

    val launchGridQrScanner = FeatureSettingsHostBridge.host.rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            when (payload) {
                is PairingPayload.LocalRegion -> {
                    errorMessage = null
                    pendingLocalRegionConfirm = payload
                }

                else -> {
                    errorMessage = context.getString(ViewerResourceBridge.stringResByName("qr_scan_error_unrecognized", "No supported Linkpoint SLurl or pairing code found in that QR code."))
                }
            }
        },
        onScanError = { message ->
            errorMessage = message
        },
    )

    pendingLocalRegionConfirm?.let { scanned ->
        FeatureSettingsHostBridge.host.ScannedLocalRegionConfirmDialog(
            payload = scanned,
            onConfirm = {
                uriText = scanned.loginUrl
                nicknameText = scanned.label ?: context.getString(ViewerResourceBridge.stringResByName("shell_local_region_default_name", "Local Region"))
                tlsFingerprintSha256 = scanned.tlsFingerprintSha256
                probedGridInfo = null
                onApplyScannedInviteCode(scanned.inviteCode)
                errorMessage = null
                refreshStatusMessage = null
                pendingLocalRegionConfirm = null
            },
            onDismiss = { pendingLocalRegionConfirm = null },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            probeJob?.cancel()
            probeJob = null
        }
    }

    val cancelAndDismiss: () -> Unit = {
        probeJob?.cancel()
        probeJob = null
        probing = false
        onDismiss()
    }

    val validateCurrentUri: () -> Throwable? = {
        runCatching {
            val normalized = LoginClient.normalizeLoginUri(uriText)
            val _ = EndpointPolicy.requireHttpsOrLoopback(
                normalized,
                allowCleartext = allowCleartextCaps,
            )
        }.exceptionOrNull()
    }
    val labelFocusRequester = remember { FocusRequester() }
    val submitGrid: () -> Unit = submitGrid@{
        if (probing || uriText.isBlank()) return@submitGrid
        val validationError = validateCurrentUri()
        if (validationError != null) {
            errorMessage = validationError.toUserFacingError(
                context = context,
                fallbackResId = FeatureSettingsR.string.shell_login_invalid_uri_error,
                logTag = "AddCustomGridDialog",
            )
            return@submitGrid
        }
        probeJob?.cancel()
        probing = true
        errorMessage = null
        refreshStatusMessage = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val targetEdit = editingGrid
                val saveEdit = onSaveEditedGrid
                if (targetEdit != null && saveEdit != null) {
                    saveEdit(
                        targetEdit.key,
                        uriText,
                        nicknameText,
                        allowCleartextCaps,
                        allowInsecureTls,
                    )
                } else {
                    val tlsPinAdd = onAddGridWithTlsPin
                    val transportAdd = onAddGridWithTransport
                    when {
                        tlsPinAdd != null -> tlsPinAdd(
                            uriText,
                            nicknameText,
                            allowCleartextCaps,
                            allowInsecureTls,
                            tlsFingerprintSha256,
                        )

                        transportAdd != null -> transportAdd(
                            uriText,
                            nicknameText,
                            allowCleartextCaps,
                            allowInsecureTls,
                        )

                        else -> onAddGrid(uriText, nicknameText)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                errorMessage = e.toUserFacingError(
                    context = context,
                    fallbackResId = FeatureSettingsR.string.shell_login_invalid_uri_error,
                    logTag = "AddCustomGridDialog",
                )
            } catch (e: Exception) {
                errorMessage = e.toUserFacingError(
                    context = context,
                    fallbackResId = FeatureSettingsR.string.shell_login_add_grid_failed_error,
                    logTag = "AddCustomGridDialog",
                )
            } finally {
                if (probeJob === coroutineContext[Job]) {
                    probeJob = null
                    probing = false
                }
            }
        }
        probeJob = job
        val _ = job.start()
    }

    val fetchOrRefreshGridInfo: () -> Unit = fetchOrRefresh@{
        if (probing || uriText.isBlank()) return@fetchOrRefresh
        val validationError = validateCurrentUri()
        if (validationError != null) {
            errorMessage = validationError.toUserFacingError(
                context = context,
                fallbackMessage = context.getString(FeatureSettingsR.string.shell_login_invalid_uri_error),
            )
            refreshStatusMessage = null
            return@fetchOrRefresh
        }
        val targetEdit = editingGrid
        val refreshHandler = onRefreshGridInfo
        val probeHandler = onProbeGridInfo
        if (targetEdit != null && refreshHandler == null) return@fetchOrRefresh
        if (targetEdit == null && probeHandler == null) return@fetchOrRefresh
        probeJob?.cancel()
        probing = true
        errorMessage = null
        refreshStatusMessage = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (targetEdit != null && refreshHandler != null) {
                    val refreshed = refreshHandler(
                        targetEdit.key,
                        uriText,
                        nicknameText,
                        allowCleartextCaps,
                        allowInsecureTls,
                    )
                    resolvedGrid = refreshed
                    uriText = refreshed.loginUrl
                    if (nicknameText.isBlank()) {
                        nicknameText = refreshed.label
                    }
                    refreshStatusMessage = context.getString(FeatureSettingsR.string.custom_grid_refresh_success)
                } else if (probeHandler != null) {
                    val probed = probeHandler(
                        uriText,
                        allowCleartextCaps,
                        allowInsecureTls,
                        tlsFingerprintSha256,
                    )
                    probedGridInfo = probed
                    if (probed.loginUrl.isNotBlank()) {
                        uriText = probed.loginUrl
                    }
                    if (nicknameText.isBlank()) {
                        val autoLabel = probed.gridName.trim().ifEmpty { probed.gridNick.trim() }
                        if (autoLabel.isNotEmpty()) {
                            nicknameText = autoLabel
                        }
                    }
                    refreshStatusMessage = context.getString(FeatureSettingsR.string.custom_grid_probe_success)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (targetEdit == null) {
                    probedGridInfo = null
                }
                errorMessage = e.toUserFacingError(
                    context = context,
                    fallbackMessage = context.getString(FeatureSettingsR.string.custom_grid_refresh_failed_error),
                )
            } finally {
                if (probeJob === coroutineContext[Job]) {
                    probeJob = null
                    probing = false
                }
            }
        }
        probeJob = job
        val _ = job.start()
    }

    ThemedDialog(
        title = stringResource(
            if (isEditMode) ViewerResourceBridge.stringResByName("custom_grid_edit_title", "Edit Custom Grid") else ViewerResourceBridge.stringResByName("shell_login_add_custom_grid_2", "Add Custom Grid"),
        ),
        onDismissRequest = cancelAndDismiss,
        canDismiss = true,
        confirmButton = {
            ThemedButton(
                enabled = !probing && uriText.isNotBlank(),
                onClick = submitGrid,
                modifier = Modifier.testTag("custom_grid_confirm"),
            ) {
                Text(
                    stringResource(
                        if (isEditMode) FeatureSettingsR.string.custom_grid_save_changes else FeatureSettingsR.string.shell_login_add_grid,
                    ),
                )
            }
        },
        dismissButton = {
            ThemedButton(
                enabled = true,
                onClick = cancelAndDismiss,
                modifier = Modifier.testTag("custom_grid_cancel"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(viewerStringResource("shell_login_cancel", "Cancel"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            stringResource(
                if (isEditMode) FeatureSettingsR.string.custom_grid_edit_subtitle else FeatureSettingsR.string.shell_login_enter_an_opensim_login_uri,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )
        val canFetchGridInfo = if (isEditMode) onRefreshGridInfo != null else onProbeGridInfo != null
        val fetchButtonLabel = stringResource(
            if (isEditMode) FeatureSettingsR.string.custom_grid_refresh_info else FeatureSettingsR.string.custom_grid_fetch_info,
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val inlineFetchRow = canFetchGridInfo && rememberShouldUseExpandedInlineRow(containerWidth = maxWidth)
            if (inlineFetchRow) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedTextField(
                        value = uriText,
                        onValueChange = {
                            if (it != uriText) {
                                tlsFingerprintSha256 = null
                                probedGridInfo = null
                            }
                            uriText = it
                            errorMessage = null
                            refreshStatusMessage = null
                        },
                        label = { Text(stringResource(FeatureSettingsR.string.shell_login_login_uri)) },
                        placeholder = { Text(stringResource(FeatureSettingsR.string.shell_login_http_grid_example_org_8002)) },
                        singleLine = true,
                        enabled = !probing,
                        isError = errorMessage != null,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                val _ = labelFocusRequester.requestFocusSafely()
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .linkpointFieldError(errorMessage)
                            .testTag("custom_grid_uri_input"),
                    )
                    ThemedButton(
                        onClick = fetchOrRefreshGridInfo,
                        enabled = !probing && uriText.isNotBlank(),
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("custom_grid_refresh_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(densityTokens.listSpacing))
                        Text(
                            text = fetchButtonLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedTextField(
                        value = uriText,
                        onValueChange = {
                            if (it != uriText) {
                                tlsFingerprintSha256 = null
                                probedGridInfo = null
                            }
                            uriText = it
                            errorMessage = null
                            refreshStatusMessage = null
                        },
                        label = { Text(stringResource(FeatureSettingsR.string.shell_login_login_uri)) },
                        placeholder = { Text(stringResource(FeatureSettingsR.string.shell_login_http_grid_example_org_8002)) },
                        singleLine = true,
                        enabled = !probing,
                        isError = errorMessage != null,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = {
                                val _ = labelFocusRequester.requestFocusSafely()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointFieldError(errorMessage)
                            .testTag("custom_grid_uri_input"),
                    )
                    if (canFetchGridInfo) {
                        ThemedButton(
                            onClick = fetchOrRefreshGridInfo,
                            enabled = !probing && uriText.isNotBlank(),
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("custom_grid_refresh_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(densityTokens.listSpacing))
                            Text(
                                text = fetchButtonLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        when {
            probing -> {
                val checkingLabel = stringResource(FeatureSettingsR.string.shell_login_checking_grid_info)
                ThemedInlineStatusBanner(
                    message = checkingLabel,
                    tone = StatusBadgeTone.NEUTRAL,
                    leadingContent = {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    },
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("custom_grid_probing_status"),
                )
            }

            errorMessage != null -> {
                ThemedInlineStatusBanner(
                    message = errorMessage.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.ErrorOutline,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    messageModifier = Modifier.testTag("custom_grid_error"),
                )
            }

            refreshStatusMessage != null -> {
                ThemedInlineStatusBanner(
                    message = refreshStatusMessage.orEmpty(),
                    tone = StatusBadgeTone.PRIMARY,
                    icon = LinkpointIcons.Status.CheckCircle,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("custom_grid_refresh_status"),
                )
            }
        }
        val summaryGrid = resolvedGrid ?: editingGrid
        val summaryProbe = probedGridInfo
        if (summaryGrid != null || summaryProbe != null) {
            val resolvedNick = summaryProbe?.gridNick.orEmpty()
            val resolvedWelcome = summaryProbe?.splashUrl ?: summaryGrid?.splashUrl.orEmpty()
            val resolvedDestinations = summaryProbe?.destinationsUrl ?: summaryGrid?.destinationsUrl.orEmpty()
            val resolvedRegister = summaryProbe?.registerUrl ?: summaryGrid?.registerUrl.orEmpty()
            val resolvedHelp = summaryProbe?.helpUrl ?: summaryGrid?.helpUrl.orEmpty()
            val resolvedPassword = summaryProbe?.passwordUrl ?: summaryGrid?.passwordUrl.orEmpty()
            val resolvedEconomy = summaryProbe?.economyUrl ?: summaryGrid?.helperUri.orEmpty()
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_grid_resolved_info_card"),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.custom_grid_resolved_info_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = contentCs.onSurface,
                    )
                    if (resolvedNick.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_nick_label),
                            url = resolvedNick,
                            valueTestTag = "custom_grid_info_nick",
                        )
                    }
                    if (resolvedWelcome.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_splash_label),
                            url = resolvedWelcome,
                            valueTestTag = "custom_grid_info_splash",
                        )
                    }
                    if (resolvedDestinations.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = viewerStringResource("custom_grid_info_destinations_label", "Destinations:"),
                            url = resolvedDestinations,
                            valueTestTag = "custom_grid_info_destinations",
                        )
                    }
                    if (resolvedRegister.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_register_label),
                            url = resolvedRegister,
                            valueTestTag = "custom_grid_info_register",
                        )
                    }
                    if (resolvedHelp.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_help_label),
                            url = resolvedHelp,
                            valueTestTag = "custom_grid_info_help",
                        )
                    }
                    if (resolvedPassword.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_password_label),
                            url = resolvedPassword,
                            valueTestTag = "custom_grid_info_password",
                        )
                    }
                    if (resolvedEconomy.isNotBlank()) {
                        ResolvedGridInfoUrlRow(
                            label = stringResource(FeatureSettingsR.string.custom_grid_info_economy_label),
                            url = resolvedEconomy,
                            valueTestTag = "custom_grid_info_economy",
                        )
                    }
                    if (isEditMode) {
                        Text(
                            text = stringResource(
                                if (endpointChangesCacheNamespace) {
                                    ViewerResourceBridge.stringResByName("custom_grid_cache_namespace_notice", "Saved accounts stay linked. Changing the endpoint host or port uses a fresh cache namespace.")
                                } else {
                                    ViewerResourceBridge.stringResByName("custom_grid_accounts_intact_note", "Saved accounts and caches stay intact.")
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (endpointChangesCacheNamespace) contentCs.tertiary else contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag(
                                if (endpointChangesCacheNamespace) {
                                    "custom_grid_cache_namespace_notice"
                                } else {
                                    "custom_grid_accounts_intact_note"
                                },
                            ),
                        )
                    }
                }
            }
        }
        ThemedTextField(
            value = nicknameText,
            onValueChange = { nicknameText = it },
            label = { Text(stringResource(FeatureSettingsR.string.shell_login_grid_label_optional)) },
            supportingText = {
                Text(
                    text = stringResource(FeatureSettingsR.string.custom_grid_label_helper),
                    modifier = Modifier.testTag("custom_grid_label_helper"),
                )
            },
            singleLine = true,
            enabled = !probing,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    if (!probing && uriText.isNotBlank()) {
                        submitGrid()
                    }
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(labelFocusRequester)
                .testTag("custom_grid_label_input"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("custom_grid_allow_cleartext_title", "Allow cleartext http:// for this grid"),
            summary = viewerStringResource("custom_grid_allow_cleartext_detail", "OpenSim grids commonly serve login and capability URLs over plain http://. Enable only for a grid you trust; Second Life always stays HTTPS."),
            checked = allowCleartextCaps,
            onCheckedChange = {
                allowCleartextCaps = it
                errorMessage = null
            },
            enabled = !probing,
            modifier = Modifier.testTag("custom_grid_allow_cleartext_switch"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("custom_grid_allow_insecure_tls_title", "Allow unverified TLS for this grid"),
            summary = viewerStringResource("custom_grid_allow_insecure_tls_detail", "For self-signed https:// OpenSim servers: skip certificate and hostname verification for this grid only."),
            checked = allowInsecureTls,
            onCheckedChange = {
                allowInsecureTls = it
                errorMessage = null
            },
            enabled = !probing,
            modifier = Modifier.testTag("custom_grid_allow_insecure_tls_switch"),
        )
        if (!isEditMode && (scanningNearby || discoveredGrids.isNotEmpty())) {
            ThemedSurface(
                shape = look.panelShape,
                containerColor = contentCs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_grid_nearby_section"),
            ) {
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Wifi,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(FeatureSettingsR.string.custom_grid_nearby_heading),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (discoveredGrids.isEmpty()) {
                        ThemedInlineStatusBanner(
                            message = viewerStringResource("custom_grid_nearby_scanning", "Searching your Wi-Fi network…"),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("custom_grid_nearby_scanning"),
                        )
                    } else {
                        discoveredGrids.forEachIndexed { index, grid ->
                            val itemCd = stringResource(FeatureSettingsR.string.custom_grid_nearby_item_cd, grid.displayName, grid.loginUrl)
                            ThemedClickableSurface(
                                onClick = {
                                    uriText = grid.loginUrl
                                    nicknameText = grid.displayName
                                    // NSD is unauthenticated. Trust a self-signed pin only from confirmed pairing.
                                    tlsFingerprintSha256 = null
                                    probedGridInfo = null
                                    errorMessage = null
                                    refreshStatusMessage = null
                                },
                                enabled = !probing,
                                role = ThemedSurfaceRole.CARD,
                                shape = look.panelShape,
                                color = contentCs.surface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { contentDescription = itemCd }
                                    .testTag("custom_grid_nearby_item_$index"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = grid.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = contentCs.onSurface,
                                    )
                                    Text(
                                        text = grid.loginUrl,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                        ),
                                        color = contentCs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!isEditMode) {
            ThemedButton(
                onClick = launchGridQrScanner,
                enabled = !probing,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("custom_grid_scan_qr_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.QrScan,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(viewerStringResource("qr_action_scan", "Scan QR"))
            }
        }
    }
}

@Composable
private fun ResolvedGridInfoUrlRow(
    label: String,
    url: String,
    valueTestTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val resolvedValue = url.ifBlank { "—" }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
            color = cs.onSurfaceVariant,
        )
        Text(
            text = resolvedValue,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
            color = if (url.isNotBlank()) cs.secondary else cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .testTag(valueTestTag),
        )
    }
}
