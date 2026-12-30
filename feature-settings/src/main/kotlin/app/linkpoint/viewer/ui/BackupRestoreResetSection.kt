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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentReadResult
import app.linkpoint.viewer.data.SafDocumentReader
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsBackupError
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.SettingsRollbackSnapshot
import app.linkpoint.viewer.data.captureSettingsSnapshot
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    // Export state
    var showExportSheet by remember { mutableStateOf(false) }
    var exportSelectedCategories by remember { mutableStateOf(SettingsCategory.entries.toSet()) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var pendingExportName by remember { mutableStateOf("") }

    // Restore preview state
    var pendingRestoreDoc by remember { mutableStateOf<SettingsBackupDocument?>(null) }
    var restoreSelectedCategories by remember { mutableStateOf<Set<SettingsCategory>>(emptySet()) }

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

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SettingsBackupCodec.MIME_TYPE_JSON),
    ) { uri: Uri? ->
        val json = pendingExportJson
        val fileName = pendingExportName
        pendingExportJson = null
        pendingExportName = ""
        if (uri != null && json != null) {
            scope.launch {
                val writeOutcome = withContext(Dispatchers.IO) {
                    SafDocumentWriter.writeText(ctx, uri, json)
                }
                writeOutcome.fold(
                    onSuccess = {
                        statusIsError = false
                        statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_export_success", "Settings backup saved (%1\$s)."), fileName)
                    },
                    onFailure = { err ->
                        statusIsError = true
                        statusBanner = ctx.getString(
                            ViewerResourceBridge.stringResByName("settings_backup_export_failed", "Could not save backup: %1\$s"),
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
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    SafDocumentReader.readDocument(
                        context = ctx,
                        uri = uri,
                        maxBytes = SettingsBackupCodec.MAX_BACKUP_FILE_BYTES,
                    )
                }
                when (readResult) {
                    is SafDocumentReadResult.Success -> {
                        val raw = readResult.bytes.toString(Charsets.UTF_8)
                        when (val parsed = SettingsBackupCodec.decode(raw)) {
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

                    is SafDocumentReadResult.TooLarge -> {
                        val maxMb = (readResult.maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        statusIsError = true
                        statusBanner = ctx.getString(
                            ViewerResourceBridge.stringResByName("settings_backup_restore_too_large", "Backup file is too large (maximum %1\$d MB)."),
                            maxMb,
                        )
                    }

                    is SafDocumentReadResult.Unreadable -> {
                        statusIsError = true
                        statusBanner = ctx.getString(
                            ViewerResourceBridge.stringResByName("settings_backup_restore_read_failed", "Could not read backup file: %1\$s"),
                            readResult.message,
                        )
                    }
                }
            }
        }
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_backup_panel_title", "Backup, Restore & Reset"),
        subtitle = viewerStringResource("settings_backup_panel_subtitle", "Export, selectively restore, or reset viewer settings without touching saved passwords or device keys"),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_backup_restore_reset_panel"),
    ) {
        Text(
            text = viewerStringResource("settings_backup_security_note", "Saved passwords, MFA device hashes, MCP tokens, device IDs, ToS flags, and security controls (biometrics, spend guardrails, RLVa and Lovense trust, MCP, and bug-upload endpoints) stay device-local and are never exported, overwritten, or reset."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        ThemedSwitchRow(
            title = viewerStringResource("settings_backup_auto_backup_title", "Automatic Android settings backup"),
            summary = viewerStringResource("settings_backup_auto_backup_summary", "Include non-secret viewer preferences in encrypted Android Auto Backup and Device Transfer. Turn off to keep settings local while retaining manual export."),
            checked = autoBackupSettingsEnabled,
            onCheckedChange = { host.setAutoBackupSettingsEnabled(it) },
            modifier = Modifier.testTag("settings_backup_auto_backup_toggle"),
        )

        statusBanner?.let { message ->
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_backup_status_banner"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusIsError) contentCs.error else contentCs.onSurface,
                )
            }
        }

        AdaptiveActionButtonGroup(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { buttonModifier ->
            ThemedButton(
                onClick = {
                    exportSelectedCategories = SettingsCategory.entries.toSet()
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
                    val _ = openDocLauncher.safeLaunch(arrayOf(SettingsBackupCodec.MIME_TYPE_JSON, "text/plain")) {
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
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { showExportSheet = false },
            sheetState = sheetState,
            paneTitleText = viewerStringResource("settings_backup_export_sheet_title", "Export Settings Backup"),
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("settings_backup_export_sheet"),
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = viewerStringResource("settings_backup_export_sheet_title", "Export Settings Backup"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = viewerStringResource("settings_backup_export_sheet_desc", "Choose which setting categories to include in the JSON backup file."),
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                )
                SelectAllNoneRow(
                    onSelectAll = { exportSelectedCategories = SettingsCategory.entries.toSet() },
                    onSelectNone = { exportSelectedCategories = emptySet() },
                    buttonShape = buttonShape,
                )
                ThemedHorizontalDivider()
                for (category in SettingsCategory.entries) {
                    val count = snapshotCounts[category] ?: 0
                    val summaryText = "${stringResource(category.summaryRes)} · ${
                        viewerPluralStringResource("settings_backup_entry_count", "%1\$d saved entry", "%1\$d saved entries", count, count)
                    }"
                    ThemedCheckboxRow(
                        title = stringResource(category.titleRes),
                        summary = summaryText,
                        checked = category in exportSelectedCategories,
                        onCheckedChange = { checked ->
                            exportSelectedCategories = if (checked) {
                                exportSelectedCategories + category
                            } else {
                                exportSelectedCategories - category
                            }
                        },
                        modifier = Modifier.testTag("settings_backup_export_cat_${category.wireKey}"),
                    )
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                AdaptiveActionButtonGroup(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { buttonModifier ->
                    ThemedButton(
                        onClick = { showExportSheet = false },
                        shape = buttonShape,
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(viewerStringResource("settings_backup_cancel", "Cancel"))
                    }
                    ThemedButton(
                        onClick = {
                            val selected = exportSelectedCategories
                            showExportSheet = false
                            val suggestedName = SettingsBackupCodec.defaultBackupFileName()
                            pendingExportName = suggestedName
                            pendingExportJson = host.exportSettingsBackupJson(selected)
                            val _ = createDocLauncher.safeLaunch(suggestedName) {
                                pendingExportJson = null
                                pendingExportName = ""
                                statusIsError = true
                                statusBanner = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                            }
                        },
                        enabled = exportSelectedCategories.isNotEmpty(),
                        shape = buttonShape,
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_backup_export_confirm_button"),
                    ) {
                        Text(viewerStringResource("settings_backup_export_confirm", "Save Backup JSON"))
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
            }
        }
    }

    pendingRestoreDoc?.let { doc ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ThemedBottomSheet(
            onDismissRequest = { pendingRestoreDoc = null },
            sheetState = sheetState,
            paneTitleText = viewerStringResource("settings_backup_restore_sheet_title", "Restore Settings Backup"),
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
                    text = viewerStringResource("settings_backup_restore_sheet_title", "Restore Settings Backup"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = viewerStringResource(
                        "settings_backup_restore_sheet_meta",
                        "App v%1\$s · Exported %2\$s · Schema v%3\$d",
                        doc.appVersion.ifBlank { "—" },
                        doc.exportedAtUtc.ifBlank { "—" },
                        doc.schemaVersion,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = innerCs.onSurfaceVariant,
                )
                Text(
                    text = viewerStringResource("settings_backup_restore_sheet_desc", "Review detected categories and choose which ones to apply immediately."),
                    style = MaterialTheme.typography.bodySmall,
                    color = innerCs.onSurfaceVariant,
                )
                if (doc.totalEntryCount == 0) {
                    Text(
                        text = viewerStringResource("settings_backup_restore_empty", "This backup file does not contain any saved setting entries."),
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
                        Text(viewerStringResource("settings_backup_cancel", "Cancel"))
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
                        Text(viewerStringResource("settings_backup_restore_confirm", "Restore Selected"))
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
            paneTitleText = viewerStringResource("settings_backup_reset_sheet_title", "Reset Viewer Settings"),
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
                    text = viewerStringResource("settings_backup_reset_sheet_title", "Reset Viewer Settings"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = viewerStringResource("settings_backup_reset_sheet_desc", "Choose specific categories or reset all viewer settings to defaults. Disk caches and Keystore passwords are preserved."),
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceCs.onSurfaceVariant,
                )
                ThemedCheckboxRow(
                    title = viewerStringResource("settings_backup_reset_all_option", "All Viewer Settings"),
                    summary = viewerStringResource("settings_backup_reset_all_summary", "Reset every non-secret preference category to Linkpoint defaults"),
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
                        Text(viewerStringResource("settings_backup_cancel", "Cancel"))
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
                        Text(viewerStringResource("settings_backup_reset_continue", "Review & Reset"))
                    }
                }
                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
            }
        }
    }

    if (confirmResetDialog) {
        ConfirmDestructiveDialog(
            title = viewerStringResource("settings_backup_reset_confirm_title", "Reset selected settings?"),
            message = viewerStringResource("settings_backup_reset_confirm_message", "Selected viewer settings will return to Linkpoint defaults immediately. Keystore passwords, MFA hashes, and disk caches will not be touched."),
            confirmLabel = viewerStringResource("settings_backup_reset_confirm_action", "Reset Now"),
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
            Text(viewerStringResource("settings_backup_select_all", "Select All"))
        }
        ThemedButton(
            onClick = onSelectNone,
            shape = buttonShape,
            modifier = buttonModifier
                .defaultMinSize(minHeight = 48.dp),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(viewerStringResource("settings_backup_select_none", "Select None"))
        }
    }
}

private fun formatBackupError(ctx: Context, error: SettingsBackupError): String = when (error) {
    SettingsBackupError.MALFORMED_JSON -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_malformed", "Invalid backup file: malformed JSON."))
    SettingsBackupError.UNSUPPORTED_SCHEMA_VERSION -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_schema", "Unsupported backup schema version. Update Linkpoint to restore this file."))
    SettingsBackupError.MISSING_CATEGORIES -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_missing_categories", "Invalid backup file: missing settings categories section."))
    SettingsBackupError.UNKNOWN_CATEGORY -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_unknown_category", "Rejected backup: contains an unrecognized settings category."))
    SettingsBackupError.UNKNOWN_OR_FORBIDDEN_KEY -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_forbidden_key", "Rejected backup: contains an unknown or restricted preference key."))
    SettingsBackupError.TYPE_MISMATCH -> ctx.getString(ViewerResourceBridge.stringResByName("settings_backup_error_type_mismatch", "Rejected backup: one or more preference values have an invalid type."))
}
