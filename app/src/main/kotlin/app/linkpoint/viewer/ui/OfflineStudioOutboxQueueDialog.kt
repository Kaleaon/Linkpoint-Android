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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert

internal data class OfflineStudioOutboxQueueRequest(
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
internal fun OfflineStudioOutboxQueueDialog(
    initialProjectName: String,
    primCount: Int,
    isQueueing: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (OfflineStudioOutboxQueueRequest) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var projectName by rememberSaveable(initialProjectName) { mutableStateOf(initialProjectName) }
    var uploadBundledAssets by rememberSaveable { mutableStateOf(true) }
    var targetRegionName by rememberSaveable { mutableStateOf("") }
    var conflictResolution by rememberSaveable { mutableStateOf(StudioBuildConflictResolution.PAUSE_ON_CONFLICT) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val emptyProjectNameError = stringResource(R.string.offline_build_outbox_error_project_name_required)
    val emptySceneError = stringResource(R.string.offline_build_outbox_error_empty_scene)

    ThemedDialog(
        title = stringResource(R.string.offline_build_outbox_dialog_title),
        subtitle = stringResource(R.string.offline_build_outbox_dialog_subtitle),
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
                Text(stringResource(R.string.offline_outbox_action_cancel))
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
                Text(stringResource(R.string.world_build_rez_studio_plan_queue_offline_button))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = pluralStringResource(
                    R.plurals.world_build_rez_studio_plan_prim_count,
                    primCount,
                    primCount,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                modifier = Modifier.testTag("offline_studio_outbox_prim_count"),
            )

            ThemedTextField(
                value = projectName,
                onValueChange = {
                    projectName = it
                    validationError = null
                },
                label = { Text(stringResource(R.string.offline_build_outbox_project_name_label)) },
                singleLine = true,
                enabled = !isQueueing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_studio_outbox_project_name_input"),
            )

            val uploadLabel = stringResource(R.string.offline_outbox_build_upload_assets_label)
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
                label = { Text(stringResource(R.string.offline_build_outbox_target_region_label)) },
                placeholder = { Text(stringResource(R.string.offline_outbox_item_build_any_region)) },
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
                    text = stringResource(R.string.offline_build_outbox_conflict_policy_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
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
                text = stringResource(R.string.offline_build_outbox_preflight_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("offline_studio_outbox_preflight_note"),
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_studio_outbox_error"),
                )
            }
        }
    }
}

internal fun StudioBuildConflictResolution.offlineOutboxLabelRes(): Int = when (this) {
    StudioBuildConflictResolution.PAUSE_ON_CONFLICT -> R.string.offline_build_outbox_conflict_pause
    StudioBuildConflictResolution.SKIP_CONFLICTS -> R.string.offline_build_outbox_conflict_skip
    StudioBuildConflictResolution.OVERWRITE_REMOTE -> R.string.offline_build_outbox_conflict_overwrite
}
