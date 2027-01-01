package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ResidentVaultApplyOutcome
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.ResidentStoreGroup
import app.linkpoint.viewer.data.ResidentVaultCodec
import app.linkpoint.viewer.data.ResidentVaultInspectResult
import app.linkpoint.viewer.data.ResidentVaultPreview
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.data.SafStagedImportResult
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsBackupError
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.SettingsRollbackSnapshot
import app.linkpoint.viewer.data.captureSettingsSnapshot
import app.linkpoint.viewer.exportResidentVaultToStream
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.inspectResidentVault
import app.linkpoint.viewer.measureResidentStoreGroupBytes
import app.linkpoint.viewer.restoreResidentVault
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Categorized settings backup, previewed selective restore, and scoped/global reset panel
 * mounted inside [SettingsScreen] (accessible both pre-login and during an active session).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreResetSection(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val activeLayout = LocalLinkpointLayout.current
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack

    var statusBanner by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    val autoBackupSettingsEnabled by host.autoBackupSettingsEnabled.collectAsStateWithLifecycle()
    val autoBackupResidentStoresEnabled by host.autoBackupResidentStoresEnabled.collectAsStateWithLifecycle()

    // Export state
    var showExportSheet by remember { mutableStateOf(false) }
    var exportSelectedCategories by remember { mutableStateOf(SettingsCategory.entries.toSet()) }
    var exportSelectedStoreGroups by remember { mutableStateOf(ResidentStoreGroup.entries.toSet()) }

    // Legacy JSON restore preview state
    var pendingRestoreDoc by remember { mutableStateOf<SettingsBackupDocument?>(null) }
    var restoreSelectedCategories by remember { mutableStateOf<Set<SettingsCategory>>(emptySet()) }

    // Encrypted .lpvault restore state (ephemeral in-memory; passphrase never persisted)
    var stagedVaultImportToken by remember { mutableStateOf<String?>(null) }
    var pendingVaultUnlockError by remember { mutableStateOf<String?>(null) }
    var vaultUnlocking by remember { mutableStateOf(false) }
    var pendingVaultPreview by remember { mutableStateOf<ResidentVaultPreview?>(null) }
    var pendingVaultPassphrase by remember { mutableStateOf<CharArray?>(null) }
    var vaultRestoreSelectedCategories by remember { mutableStateOf<Set<SettingsCategory>>(emptySet()) }
    var vaultRestoreSelectedGroups by remember { mutableStateOf<Set<ResidentStoreGroup>>(emptySet()) }
    var vaultRestoring by remember { mutableStateOf(false) }

    fun clearPendingVaultImport() {
        val token = stagedVaultImportToken
        stagedVaultImportToken = null
        pendingVaultUnlockError = null
        vaultUnlocking = false
        pendingVaultPreview = null
        pendingVaultPassphrase?.fill('\u0000')
        pendingVaultPassphrase = null
        vaultRestoring = false
        if (token != null) {
            val _ = scope.launch(Dispatchers.IO) {
                val _ = SafPendingActionStore.discardStagedFile(ctx.cacheDir, token)
            }
        }
    }

    // Reset state
    var showResetSheet by remember { mutableStateOf(false) }
    var resetSelectedCategories by remember { mutableStateOf(SettingsCategory.entries.toSet()) }
    var confirmResetDialog by remember { mutableStateOf(false) }
    var activeRollbackSnapshot by remember { mutableStateOf<SettingsRollbackSnapshot?>(null) }

    DisposableEffect(host) {
        onDispose {
            val pending = activeRollbackSnapshot
            activeRollbackSnapshot = null
            if (pending != null) {
                host.finalizeSettingsRollback(pending)
            }
            pendingVaultPassphrase?.fill('\u0000')
            pendingVaultPassphrase = null
            val token = stagedVaultImportToken
            stagedVaultImportToken = null
            if (token != null) {
                val _ = SafPendingActionStore.discardStagedFile(ctx.cacheDir, token)
            }
        }
    }

    fun launchUndoSnackbar(
        snapshot: SettingsRollbackSnapshot,
        message: String,
        undoLabel: String,
    ) {
        val previous = activeRollbackSnapshot
        if (previous != null && previous !== snapshot) {
            host.finalizeSettingsRollback(previous)
        }
        activeRollbackSnapshot = snapshot
        scope.launch {
            var undone = false
            try {
                undone = showUndoSnackbar(snack, message, undoLabel) {
                    if (activeRollbackSnapshot === snapshot) {
                        activeRollbackSnapshot = null
                    }
                    host.restoreSettingsRollback(snapshot)
                }
            } catch (e: CancellationException) {
                if (activeRollbackSnapshot === snapshot) {
                    activeRollbackSnapshot = null
                }
                host.finalizeSettingsRollback(snapshot)
                throw e
            }
            if (!undone) {
                if (activeRollbackSnapshot === snapshot) {
                    activeRollbackSnapshot = null
                }
                host.finalizeSettingsRollback(snapshot)
            }
        }
    }

    val createDocLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = SettingsBackupCodec.MIME_TYPE_JSON,
    ) { uri, token, metadata ->
        val fileName = metadata.orEmpty()
        val _ = scope.launch {
            val writeOutcome = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                )
            }
            writeOutcome.fold(
                onSuccess = {
                    statusIsError = false
                    statusBanner = ctx.getString(FeatureSettingsR.string.settings_backup_export_success, fileName)
                },
                onFailure = { err ->
                    statusIsError = true
                    statusBanner = ctx.getString(
                        FeatureSettingsR.string.settings_backup_export_failed,
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                            logTag = "BackupRestore",
                        ),
                    )
                },
            )
        }
    }

    val createVaultLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = ResidentVaultCodec.MIME_TYPE_VAULT,
    ) { uri, token, metadata ->
        val fileName = metadata.orEmpty()
        val _ = scope.launch {
            val writeOutcome = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                )
            }
            writeOutcome.fold(
                onSuccess = {
                    statusIsError = false
                    statusBanner = ctx.getString(FeatureSettingsR.string.settings_backup_export_success, fileName)
                },
                onFailure = { err ->
                    statusIsError = true
                    statusBanner = ctx.getString(
                        FeatureSettingsR.string.settings_backup_export_failed,
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                            logTag = "BackupRestore",
                        ),
                    )
                },
            )
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val stagedResult = withContext(Dispatchers.IO) {
                    SafPendingActionStore.stageFromUri(
                        context = ctx,
                        uri = uri,
                        maxBytes = ResidentVaultCodec.MAX_VAULT_FILE_BYTES,
                    )
                }
                when (stagedResult) {
                    is SafStagedImportResult.Success -> {
                        val isVault = withContext(Dispatchers.IO) {
                            ResidentVaultCodec.isVaultFile(stagedResult.file)
                        }
                        if (isVault) {
                            clearPendingVaultImport()
                            statusIsError = false
                            statusBanner = null
                            stagedVaultImportToken = stagedResult.token
                        } else {
                            // Legacy plaintext v1/v2 JSON backup path (2 MiB limit).
                            val rawText = withContext(Dispatchers.IO) {
                                try {
                                    if (stagedResult.byteCount > SettingsBackupCodec.MAX_BACKUP_FILE_BYTES) {
                                        null
                                    } else {
                                        stagedResult.file.readText(Charsets.UTF_8)
                                    }
                                } finally {
                                    val _ = SafPendingActionStore.discardStagedFile(ctx.cacheDir, stagedResult.token)
                                }
                            }
                            if (rawText == null) {
                                val maxMb = (SettingsBackupCodec.MAX_BACKUP_FILE_BYTES / (1024L * 1024L)).coerceAtLeast(1L)
                                statusIsError = true
                                statusBanner = ctx.getString(
                                    FeatureSettingsR.string.settings_backup_restore_too_large,
                                    maxMb,
                                )
                            } else {
                                when (val parsed = SettingsBackupCodec.decode(rawText)) {
                                    is SettingsBackupParseResult.Success -> {
                                        statusIsError = false
                                        statusBanner = null
                                        pendingRestoreDoc = parsed.document
                                        restoreSelectedCategories = parsed.document.nonEmptyCategories()
                                    }

                                    is SettingsBackupParseResult.Failure -> {
                                        statusIsError = true
                                        statusBanner = formatBackupError(ctx, parsed.error)
                                    }
                                }
                            }
                        }
                    }

                    is SafStagedImportResult.TooLarge -> {
                        val maxMb = (stagedResult.maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        statusIsError = true
                        statusBanner = ctx.getString(
                            FeatureSettingsR.string.settings_backup_restore_too_large,
                            maxMb,
                        )
                    }

                    is SafStagedImportResult.Unreadable -> {
                        statusIsError = true
                        statusBanner = ctx.getString(
                            FeatureSettingsR.string.settings_backup_restore_read_failed,
                            stagedResult.message,
                        )
                    }
                }
            }
        }
    }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_backup_panel_title),
        subtitle = viewerStringResource("settings_backup_panel_subtitle", "Export, selectively restore, or reset viewer settings without touching saved passwords or device keys"),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_backup_restore_reset_panel"),
    ) {
        Text(
            text = stringResource(FeatureSettingsR.string.settings_backup_security_note),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_backup_auto_backup_title),
            summary = stringResource(FeatureSettingsR.string.settings_backup_auto_backup_summary),
            checked = autoBackupSettingsEnabled,
            onCheckedChange = { host.setAutoBackupSettingsEnabled(it) },
            modifier = Modifier.testTag("settings_backup_auto_backup_toggle"),
        )

        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_backup_auto_backup_stores_title),
            summary = stringResource(FeatureSettingsR.string.settings_backup_auto_backup_stores_summary),
            checked = autoBackupResidentStoresEnabled,
            onCheckedChange = { host.setAutoBackupResidentStoresEnabled(it) },
            modifier = Modifier.testTag("settings_backup_auto_backup_stores_toggle"),
        )

        statusBanner?.let { message ->
            ThemedInlineStatusBanner(
                message = message,
                tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                icon = if (statusIsError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.Status.CheckCircle,
                modifier = Modifier.testTag("settings_backup_status_banner"),
            )
        }

        AdaptiveActionButtonGroup(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { buttonModifier ->
            ThemedButton(
                onClick = {
                    exportSelectedCategories = SettingsCategory.entries.toSet()
                    exportSelectedStoreGroups = ResidentStoreGroup.entries.toSet()
                    showExportSheet = true
                },
                shape = buttonShape,
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_backup_export_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Action.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(viewerStringResource("settings_backup_export_button", "Export Backup"))
            }

            ThemedButton(
                onClick = {
                    val _ = openDocLauncher.safeLaunch(arrayOf("*/*")) {
                        statusIsError = true
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                    }
                },
                shape = buttonShape,
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_backup_restore_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(viewerStringResource("settings_backup_restore_button", "Restore Backup"))
            }
        }

        ThemedButton(
            onClick = {
                resetSelectedCategories = SettingsCategory.entries.toSet()
                showResetSheet = true
            },
            shape = buttonShape,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_backup_reset_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.Restart, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(viewerStringResource("settings_backup_reset_button", "Reset Settings"))
        }

        if (hostSnack == null) {
            LinkpointSnackbarHost(hostState = fallbackSnack)
        }
    }

    if (showExportSheet) {
        val snapshotCounts = remember(showExportSheet) {
            host.prefs.captureSettingsSnapshot().mapValues { it.value.size }
        }
        val storeGroupBytes = remember(showExportSheet) {
            host.measureResidentStoreGroupBytes()
        }
        ExportResidentVaultSheet(
            snapshotCounts = snapshotCounts,
            storeGroupBytes = storeGroupBytes,
            selectedCategories = exportSelectedCategories,
            onSelectedCategoriesChange = { exportSelectedCategories = it },
            selectedStoreGroups = exportSelectedStoreGroups,
            onSelectedStoreGroupsChange = { exportSelectedStoreGroups = it },
            buttonShape = buttonShape,
            onDismiss = { showExportSheet = false },
            onExportVault = { categories, groups, passphrase ->
                showExportSheet = false
                val suggestedName = ResidentVaultCodec.defaultVaultFileName()
                createVaultLauncher.launchWithStagedStream(
                    suggestedFileName = suggestedName,
                    metadata = suggestedName,
                    writer = { out ->
                        try {
                            host.exportResidentVaultToStream(
                                categories = categories,
                                storeGroups = groups,
                                passphrase = passphrase,
                                outputStream = out,
                            )
                        } finally {
                            passphrase.fill('\u0000')
                        }
                    },
                    onStageFailed = { err ->
                        statusIsError = true
                        statusBanner = ctx.getString(
                            FeatureSettingsR.string.settings_backup_export_failed,
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                                logTag = "BackupRestore",
                            ),
                        )
                    },
                    onUnavailable = {
                        statusIsError = true
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                    },
                )
            },
            onExportPlaintextJson = { categories ->
                showExportSheet = false
                val suggestedName = SettingsBackupCodec.defaultBackupFileName()
                val json = host.exportSettingsBackupJson(categories)
                createDocLauncher.launchWithStagedText(
                    suggestedFileName = suggestedName,
                    content = json,
                    metadata = suggestedName,
                    onStageFailed = { err ->
                        statusIsError = true
                        statusBanner = ctx.getString(
                            FeatureSettingsR.string.settings_backup_export_failed,
                            err.toUserFacingError(
                                context = ctx,
                                fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                                logTag = "BackupRestore",
                            ),
                        )
                    },
                    onUnavailable = {
                        statusIsError = true
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                    },
                )
            },
        )
    }

    if (stagedVaultImportToken != null && pendingVaultPreview == null) {
        UnlockResidentVaultSheet(
            unlockError = pendingVaultUnlockError,
            unlocking = vaultUnlocking,
            buttonShape = buttonShape,
            onDismiss = { clearPendingVaultImport() },
            onUnlock = { passphrase ->
                val token = stagedVaultImportToken ?: return@UnlockResidentVaultSheet
                vaultUnlocking = true
                pendingVaultUnlockError = null
                val _ = scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        val file = SafPendingActionStore.resolveStagedFile(ctx.cacheDir, token)
                        if (file == null || !file.isFile) {
                            null
                        } else {
                            host.inspectResidentVault(file, passphrase)
                        }
                    }
                    vaultUnlocking = false
                    when (outcome) {
                        null -> {
                            passphrase.fill('\u0000')
                            clearPendingVaultImport()
                            statusIsError = true
                            statusBanner = ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_malformed)
                        }

                        is ResidentVaultInspectResult.Failure -> {
                            passphrase.fill('\u0000')
                            pendingVaultUnlockError = formatVaultError(ctx, outcome.error)
                        }

                        is ResidentVaultInspectResult.Success -> {
                            pendingVaultPassphrase?.fill('\u0000')
                            pendingVaultPassphrase = passphrase
                            pendingVaultPreview = outcome.preview
                            vaultRestoreSelectedCategories = outcome.preview.settingsDocument?.nonEmptyCategories().orEmpty()
                            vaultRestoreSelectedGroups = outcome.preview.nonEmptyStoreGroups
                        }
                    }
                }
            },
        )
    }

    pendingVaultPreview?.let { preview ->
        RestoreResidentVaultSheet(
            preview = preview,
            selectedCategories = vaultRestoreSelectedCategories,
            onSelectedCategoriesChange = { vaultRestoreSelectedCategories = it },
            selectedStoreGroups = vaultRestoreSelectedGroups,
            onSelectedStoreGroupsChange = { vaultRestoreSelectedGroups = it },
            restoring = vaultRestoring,
            buttonShape = buttonShape,
            onDismiss = { clearPendingVaultImport() },
            onConfirmRestore = {
                val token = stagedVaultImportToken ?: return@RestoreResidentVaultSheet
                val passphrase = pendingVaultPassphrase ?: return@RestoreResidentVaultSheet
                val selectedCats = vaultRestoreSelectedCategories
                val selectedGroups = vaultRestoreSelectedGroups
                vaultRestoring = true
                val _ = scope.launch {
                    val outcome = withContext(Dispatchers.IO) {
                        val file = SafPendingActionStore.resolveStagedFile(ctx.cacheDir, token)
                        if (file == null || !file.isFile) {
                            null
                        } else {
                            host.restoreResidentVault(
                                vaultFile = file,
                                passphrase = passphrase,
                                selectedCategories = selectedCats,
                                selectedGroups = selectedGroups,
                            )
                        }
                    }
                    clearPendingVaultImport()
                    when (outcome) {
                        null -> {
                            statusIsError = true
                            statusBanner = ctx.getString(FeatureSettingsR.string.settings_backup_vault_error_malformed)
                        }

                        is ResidentVaultApplyOutcome.Failure -> {
                            statusIsError = true
                            statusBanner = formatVaultError(ctx, outcome.error)
                        }

                        is ResidentVaultApplyOutcome.Success -> {
                            statusIsError = false
                            val settingsImport = outcome.settingsImport
                            val msg = if (settingsImport != null && outcome.restoredFileCount > 0) {
                                formatVaultRestoreBothSuccess(
                                    ctx = ctx,
                                    appliedEntryCount = settingsImport.appliedEntryCount,
                                    restoredFileCount = outcome.restoredFileCount,
                                )
                            } else if (settingsImport != null) {
                                ctx.resources.getQuantityString(
                                    ViewerResourceBridge.pluralResByName("settings_backup_restore_success_undo", "Restored %1\$d setting", "Restored %1\$d settings"),
                                    settingsImport.appliedEntryCount,
                                    settingsImport.appliedEntryCount,
                                )
                            } else {
                                ctx.getString(
                                    FeatureSettingsR.string.settings_backup_vault_restore_stores_only_success,
                                )
                            }
                            statusBanner = msg
                            if (settingsImport != null) {
                                val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                                launchUndoSnackbar(
                                    snapshot = settingsImport.rollbackSnapshot,
                                    message = msg,
                                    undoLabel = undoLabel,
                                )
                            }
                        }
                    }
                }
            },
        )
    }

    pendingRestoreDoc?.let { doc ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { pendingRestoreDoc = null },
            sheetState = sheetState,
            paneTitleText = stringResource(FeatureSettingsR.string.settings_backup_restore_sheet_title),
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("settings_backup_restore_preview_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            val innerCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_restore_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_restore_sheet_meta, doc.appVersion.ifBlank { "—" }, doc.exportedAtUtc.ifBlank { "—" }, doc.schemaVersion),
                    style = MaterialTheme.typography.labelSmall,
                    color = innerCs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_restore_sheet_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = innerCs.onSurfaceVariant,
                )
                if (doc.totalEntryCount == 0) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_backup_restore_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = innerCs.onSurfaceVariant,
                    )
                } else {
                    SelectAllNoneRow(
                        onSelectAll = { restoreSelectedCategories = doc.nonEmptyCategories() },
                        onSelectNone = { restoreSelectedCategories = emptySet() },
                        buttonShape = buttonShape,
                    )
                    ThemedHorizontalDivider()
                    for (category in SettingsCategory.entries) {
                        val count = doc.entryCountFor(category)
                        if (count <= 0) continue
                        val summaryText = "${stringResource(category.summaryRes)} · ${
                            viewerPluralStringResource("settings_backup_entry_count", "%1\$d saved entry", "%1\$d saved entries", count, count)
                        }"
                        ThemedCheckboxRow(
                            title = stringResource(category.titleRes),
                            summary = summaryText,
                            checked = category in restoreSelectedCategories,
                            onCheckedChange = { checked ->
                                restoreSelectedCategories = if (checked) {
                                    restoreSelectedCategories + category
                                } else {
                                    restoreSelectedCategories - category
                                }
                            },
                            modifier = Modifier.testTag("settings_backup_restore_cat_${category.wireKey}"),
                        )
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { pendingRestoreDoc = null },
                        shape = buttonShape,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_cancel))
                    }
                    ThemedButton(
                        onClick = {
                            val selected = restoreSelectedCategories
                            pendingRestoreDoc = null
                            val result = host.importSettingsBackup(doc, selected)
                            statusIsError = false
                            val msg = ctx.resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("settings_backup_restore_success_undo", "Restored %1\$d setting", "Restored %1\$d settings"),
                                result.appliedEntryCount,
                                result.appliedEntryCount,
                            )
                            statusBanner = msg
                            val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                            launchUndoSnackbar(
                                snapshot = result.rollbackSnapshot,
                                message = msg,
                                undoLabel = undoLabel,
                            )
                        },
                        enabled = doc.totalEntryCount > 0 && restoreSelectedCategories.isNotEmpty(),
                        shape = buttonShape,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_backup_restore_confirm_button"),
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_restore_confirm))
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
            }
        }
    }

    if (showResetSheet) {
        val allSelected = resetSelectedCategories.size == SettingsCategory.entries.size
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showResetSheet = false },
            sheetState = sheetState,
            paneTitleText = stringResource(FeatureSettingsR.string.settings_backup_reset_sheet_title),
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("settings_backup_reset_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_reset_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_backup_reset_sheet_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceCs.onSurfaceVariant,
                )
                ThemedCheckboxRow(
                    title = stringResource(FeatureSettingsR.string.settings_backup_reset_all_option),
                    summary = stringResource(FeatureSettingsR.string.settings_backup_reset_all_summary),
                    checked = allSelected,
                    onCheckedChange = { checked ->
                        resetSelectedCategories = if (checked) {
                            SettingsCategory.entries.toSet()
                        } else {
                            emptySet()
                        }
                    },
                    modifier = Modifier.testTag("settings_backup_reset_all_checkbox"),
                )
                ThemedHorizontalDivider()
                for (category in SettingsCategory.entries) {
                    ThemedCheckboxRow(
                        title = stringResource(category.titleRes),
                        summary = stringResource(category.summaryRes),
                        checked = category in resetSelectedCategories,
                        onCheckedChange = { checked ->
                            resetSelectedCategories = if (checked) {
                                resetSelectedCategories + category
                            } else {
                                resetSelectedCategories - category
                            }
                        },
                        modifier = Modifier.testTag("settings_backup_reset_cat_${category.wireKey}"),
                    )
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                AdaptiveActionButtonGroup(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { buttonModifier ->
                    ThemedButton(
                        onClick = { showResetSheet = false },
                        shape = buttonShape,
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_cancel))
                    }
                    ThemedButton(
                        onClick = {
                            showResetSheet = false
                            confirmResetDialog = true
                        },
                        enabled = resetSelectedCategories.isNotEmpty(),
                        shape = buttonShape,
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_backup_reset_continue_button"),
                    ) {
                        Text(stringResource(FeatureSettingsR.string.settings_backup_reset_continue))
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
            }
        }
    }

    if (confirmResetDialog) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSettingsR.string.settings_backup_reset_confirm_title),
            message = stringResource(FeatureSettingsR.string.settings_backup_reset_confirm_message),
            confirmLabel = stringResource(FeatureSettingsR.string.settings_backup_reset_confirm_action),
            onConfirm = {
                val targetCategories = resetSelectedCategories
                confirmResetDialog = false
                val rollback = host.resetSettingsCategories(targetCategories)
                statusIsError = false
                val msg = ctx.resources.getQuantityString(
                    ViewerResourceBridge.pluralResByName("settings_backup_reset_success_undo", "Reset %1\$d settings category to defaults", "Reset %1\$d settings categories to defaults"),
                    targetCategories.size,
                    targetCategories.size,
                )
                statusBanner = msg
                val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                launchUndoSnackbar(
                    snapshot = rollback,
                    message = msg,
                    undoLabel = undoLabel,
                )
            },
            onDismiss = { confirmResetDialog = false },
            confirmTestTag = "settings_backup_reset_confirm_dialog",
        )
    }
}

@Composable
private fun SelectAllNoneRow(
    onSelectAll: () -> Unit,
    onSelectNone: () -> Unit,
    buttonShape: androidx.compose.ui.graphics.Shape,
) {
    AdaptiveActionButtonGroup(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { buttonModifier ->
        ThemedButton(
            onClick = onSelectAll,
            shape = buttonShape,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 48.dp),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(FeatureSettingsR.string.settings_backup_select_all))
        }
        ThemedButton(
            onClick = onSelectNone,
            shape = buttonShape,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 48.dp),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(FeatureSettingsR.string.settings_backup_select_none))
        }
    }
}

private fun formatVaultRestoreBothSuccess(
    ctx: Context,
    appliedEntryCount: Int,
    restoredFileCount: Int,
): String {
    val settingsLabel = ctx.resources.getQuantityString(
        FeatureSettingsR.plurals.settings_backup_vault_restore_settings_count,
        appliedEntryCount,
        appliedEntryCount,
    )
    val filesLabel = ctx.resources.getQuantityString(
        FeatureSettingsR.plurals.settings_backup_vault_restore_files_count,
        restoredFileCount,
        restoredFileCount,
    )
    return ctx.getString(
        FeatureSettingsR.string.settings_backup_vault_restore_success,
        settingsLabel,
        filesLabel,
    )
}

private fun formatBackupError(ctx: Context, error: SettingsBackupError): String = when (error) {
    SettingsBackupError.MALFORMED_JSON -> ctx.getString(FeatureSettingsR.string.settings_backup_error_malformed)
    SettingsBackupError.UNSUPPORTED_SCHEMA_VERSION -> ctx.getString(FeatureSettingsR.string.settings_backup_error_schema)
    SettingsBackupError.MISSING_CATEGORIES -> ctx.getString(FeatureSettingsR.string.settings_backup_error_missing_categories)
    SettingsBackupError.UNKNOWN_CATEGORY -> ctx.getString(FeatureSettingsR.string.settings_backup_error_unknown_category)
    SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY -> ctx.getString(FeatureSettingsR.string.settings_backup_error_forbidden_key)
    SettingsBackupError.TYPE_MISMATCH -> ctx.getString(FeatureSettingsR.string.settings_backup_error_type_mismatch)
}
