package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource

data class OfflineStudioOutboxQueueRequest(
    val projectName: String,
    val uploadBundledAssets: Boolean,
    val targetRegionName: String?,
    val conflictResolution: StudioBuildConflictResolution,
)

/**
 * Dedicated offline queueing dialog for [OfflineBuildStudioScreen].
 *
 * Collects project metadata, bundled-asset upload preference, optional target region name, and
 * conflict resolution policy without touching any live session or approving upload fees offline.
 */
@Composable
fun OfflineStudioOutboxQueueDialog(
    initialProjectName: String,
    primCount: Int,
    isQueueing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (OfflineStudioOutboxQueueRequest) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var projectName by rememberSaveable(initialProjectName) { mutableStateOf(initialProjectName) }
    var uploadBundledAssets by rememberSaveable { mutableStateOf(true) }
    var targetRegionName by rememberSaveable { mutableStateOf("") }
    var conflictResolution by rememberSaveable { mutableStateOf(StudioBuildConflictResolution.PAUSE_ON_CONFLICT) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val emptyProjectNameError = viewerStringResource("offline_build_outbox_error_project_name_required", "Enter a project name before queueing.")
    val emptySceneError = viewerStringResource("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")

    ThemedDialog(
        title = viewerStringResource("offline_build_outbox_dialog_title", "Queue Build to Offline Outbox"),
        subtitle = viewerStringResource("offline_build_outbox_dialog_subtitle", "Package the active scene into a .pfs archive for your next grid login"),
        onDismissRequest = {
            if (!isQueueing) {
                onDismiss()
            }
        },
        canDismiss = !isQueueing,
        showCloseButton = !isQueueing,
        closeTestTag = "offline_studio_outbox_close_icon",
        modifier = Modifier.testTag("offline_studio_outbox_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                enabled = !isQueueing,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_studio_outbox_cancel_button"),
            ) {
                Text(viewerStringResource("offline_outbox_action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    val cleanName = projectName.trim()
                    when {
                        primCount <= 0 -> {
                            validationError = emptySceneError
                        }

                        cleanName.isEmpty() -> {
                            validationError = emptyProjectNameError
                        }

                        else -> {
                            validationError = null
                            onConfirm(
                                OfflineStudioOutboxQueueRequest(
                                    projectName = cleanName,
                                    uploadBundledAssets = uploadBundledAssets,
                                    targetRegionName = targetRegionName.trim().takeIf { it.isNotEmpty() },
                                    conflictResolution = conflictResolution,
                                ),
                            )
                        }
                    }
                },
                enabled = !isQueueing && primCount > 0 && projectName.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_studio_outbox_confirm_button"),
            ) {
                Text(viewerStringResource("world_build_rez_studio_plan_queue_offline_button", "Queue for Sync"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_prim_count",
                    "%1\$d prim",
                    "%1\$d prims",
                    primCount,
                    primCount,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = contentCs.primary,
                modifier = Modifier.testTag("offline_studio_outbox_prim_count"),
            )

            ThemedTextField(
                value = projectName,
                onValueChange = {
                    projectName = it
                    validationError = null
                },
                label = { Text(viewerStringResource("offline_build_outbox_project_name_label", "Project name")) },
                singleLine = true,
                enabled = !isQueueing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_studio_outbox_project_name_input"),
            )

            val uploadLabel = viewerStringResource("offline_outbox_build_upload_assets_label", "Upload bundled textures and PBR materials")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uploadLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = uploadBundledAssets,
                    onCheckedChange = { uploadBundledAssets = it },
                    enabled = !isQueueing,
                    modifier = Modifier
                        .semantics { contentDescription = uploadLabel }
                        .testTag("offline_studio_outbox_upload_assets_switch"),
                )
            }

            ThemedTextField(
                value = targetRegionName,
                onValueChange = { targetRegionName = it },
                label = { Text(viewerStringResource("offline_build_outbox_target_region_label", "Target region (optional)")) },
                placeholder = { Text(viewerStringResource("offline_outbox_item_build_any_region", "Current region")) },
                singleLine = true,
                enabled = !isQueueing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_studio_outbox_target_region_input"),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = viewerStringResource("offline_build_outbox_conflict_policy_label", "Conflict resolution on sync"),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .testTag("offline_studio_outbox_conflict_group"),
                    horizontalSpacing = density.compactSpacing,
                ) {
                    for (policy in StudioBuildConflictResolution.entries) {
                        ThemedChip(
                            selected = conflictResolution == policy,
                            onClick = { conflictResolution = policy },
                            enabled = !isQueueing,
                            label = { Text(stringResource(policy.offlineOutboxLabelRes())) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_studio_outbox_conflict_${policy.name.lowercase()}"),
                        )
                    }
                }
            }

            Text(
                text = viewerStringResource("offline_build_outbox_preflight_note", "Parcel eligibility, permissions, and upload fees will be verified on reconnect before rezzing."),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("offline_studio_outbox_preflight_note"),
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_studio_outbox_error"),
                )
            }
        }
    }
}

fun StudioBuildConflictResolution.offlineOutboxLabelRes(): Int = when (this) {
    StudioBuildConflictResolution.PAUSE_ON_CONFLICT -> ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_pause", "Pause on Conflict")
    StudioBuildConflictResolution.SKIP_CONFLICTS -> ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_skip", "Skip Conflicts")
    StudioBuildConflictResolution.OVERWRITE_REMOTE -> ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_overwrite", "Overwrite Remote")
}
