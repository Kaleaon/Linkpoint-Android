package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LslFolderPersistenceUncertainException
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

const val SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY = "settings_build_lsl_preprocessor_panel"

@Composable
fun LslPreprocessorSettingsPanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val config by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    var folderNotice by remember { mutableStateOf<String?>(null) }
    var pendingSelectionVersion by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingFolderUri by rememberSaveable { mutableStateOf<String?>(null) }
    var permissionRevision by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permissionRevision++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val configuredFolderUri = config.localIncludeFolderUri?.takeIf(String::isNotBlank)
    val isFolderPermissionRevoked = remember(configuredFolderUri, permissionRevision) {
        configuredFolderUri != null && !host.hasPersistedLslIncludeFolderPermission(configuredFolderUri)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        val expectedVersion = pendingSelectionVersion
        val expectedFolderUri = pendingFolderUri
        pendingSelectionVersion = null
        pendingFolderUri = null
        permissionRevision++
        if (treeUri != null) {
            val result = if (expectedVersion != null) {
                host.setLslLocalIncludeFolder(treeUri, expectedVersion, expectedFolderUri)
            } else {
                Result.failure(IllegalStateException("Local include folder picker was superseded"))
            }
            folderNotice = when {
                result.isSuccess -> null
                result.exceptionOrNull() is LslFolderPersistenceUncertainException -> context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_status_save_failed", "Save failed"))
                else -> context.getString(ViewerResourceBridge.stringResByName("settings_lsl_preproc_local_folder_persist_failed", "Could not keep access to the selected folder. Your previous folder setting was kept."))
            }
        }
    }

    val subtitle = if (config.enabled) {
        viewerStringResource("settings_lsl_preproc_subtitle_enabled", "Enabled")
    } else {
        viewerStringResource("settings_lsl_preproc_subtitle_disabled", "Disabled")
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_lsl_preproc_panel_title", "Build & LSL preprocessor"),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedSwitchRow(
                title = viewerStringResource("settings_lsl_preproc_enable_title", "Enable LSL preprocessor"),
                summary = viewerStringResource("settings_lsl_preproc_enable_summary", "Expand #include, macros, and Firestorm syntax when previewing, compiling, or bulk-recompiling LSL scripts."),
                checked = config.enabled,
                onCheckedChange = { enabled ->
                    host.updateLslPreprocessorConfig { it.copy(enabled = enabled) }
                },
                modifier = Modifier.testTag("settings_lsl_preproc_enabled_toggle"),
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ThemedSwitchRow(
                title = viewerStringResource("settings_lsl_preproc_optimizer_title", "Dead-code optimizer"),
                summary = viewerStringResource("settings_lsl_preproc_optimizer_summary", "Strip unused top-level globals and user functions before upload."),
                checked = config.optimizerEnabled,
                enabled = config.enabled,
                onCheckedChange = { enabled ->
                    host.updateLslPreprocessorConfig { it.copy(optimizerEnabled = enabled) }
                },
                modifier = Modifier.testTag("settings_lsl_preproc_optimizer_toggle"),
            )

            ThemedSwitchRow(
                title = viewerStringResource("settings_lsl_preproc_switch_title", "switch() statement"),
                summary = viewerStringResource("settings_lsl_preproc_switch_summary", "Lower Firestorm switch() blocks into standard LSL conditionals."),
                checked = config.switchStatementEnabled,
                enabled = config.enabled,
                onCheckedChange = { enabled ->
                    host.updateLslPreprocessorConfig { it.copy(switchStatementEnabled = enabled) }
                },
                modifier = Modifier.testTag("settings_lsl_preproc_switch_toggle"),
            )

            ThemedSwitchRow(
                title = viewerStringResource("settings_lsl_preproc_lazy_lists_title", "Lazy lists"),
                summary = viewerStringResource("settings_lsl_preproc_lazy_lists_summary", "Lower list[index] reads and assignments into LSL list calls."),
                checked = config.lazyListsEnabled,
                enabled = config.enabled,
                onCheckedChange = { enabled ->
                    host.updateLslPreprocessorConfig { it.copy(lazyListsEnabled = enabled) }
                },
                modifier = Modifier.testTag("settings_lsl_preproc_lazy_lists_toggle"),
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ThemedSectionTitle(viewerStringResource("settings_lsl_preproc_local_folder_title", "Local #include folder"))
            Text(
                text = configuredFolderUri
                    ?: viewerStringResource("settings_lsl_preproc_local_folder_not_set", "Not set (resolving from inventory only)"),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("settings_lsl_preproc_local_folder_value"),
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        pendingSelectionVersion = host.captureLslFolderSelectionVersion()
                        pendingFolderUri = host.lslPreprocessorConfig.value.localIncludeFolderUri
                        val _ = folderPickerLauncher.safeLaunch(null) {
                            pendingSelectionVersion = null
                            pendingFolderUri = null
                            folderNotice = context.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                        }
                    },
                    enabled = config.enabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_lsl_preproc_pick_folder_button"),
                ) {
                    Text(
                        text = viewerStringResource("settings_lsl_preproc_pick_folder", "Choose folder"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (configuredFolderUri != null) {
                    ThemedButton(
                        onClick = {
                            pendingSelectionVersion = null
                            pendingFolderUri = null
                            val result = host.clearLslLocalIncludeFolder()
                            permissionRevision++
                            folderNotice = when {
                                result.isSuccess -> null
                                result.exceptionOrNull() is LslFolderPersistenceUncertainException -> context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_status_save_failed", "Save failed"))
                                else -> context.getString(ViewerResourceBridge.stringResByName("settings_lsl_preproc_local_folder_persist_failed", "Could not keep access to the selected folder. Your previous folder setting was kept."))
                            }
                        },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_lsl_preproc_clear_folder_button"),
                    ) {
                        Text(
                            text = viewerStringResource("settings_lsl_preproc_clear_folder", "Clear folder"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            folderNotice?.let { notice ->
                ThemedInlineStatusBanner(
                    message = notice,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("settings_lsl_preproc_folder_notice"),
                )
            }

            if (isFolderPermissionRevoked) {
                ThemedInlineStatusBanner(
                    message = viewerStringResource("settings_lsl_preproc_local_folder_permission_revoked", "Access to this folder was revoked. Choose the folder again or clear it."),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_lsl_preproc_folder_revoked_notice"),
                )
            }
        }
    }
}
