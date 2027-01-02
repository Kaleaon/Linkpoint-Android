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
import app.linkpoint.core.scene.StudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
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
import app.linkpoint.feature.buildstudio.R as BuildStudioR

data class OfflineStudioOutboxQueueRequest(
    val projectName: String,
    val uploadBundledAssets: Boolean,
    val targetRegionName: String?,
    val conflictResolution: StudioBuildConflictResolution,
    val allowInPlaceUpdates: Boolean = false,
)

/**
 * Resolves a verified local manifest provenance token for a local (non-external) studio build
 * being queued offline. External `.pfs` imports always fail closed and return `null`.
 */
internal fun resolveOfflineLocalManifestProvenanceToken(
    manifestStore: StudioBuildSyncManifestStore?,
    accountScope: String,
    projectId: String,
    targetRegionName: String?,
    isExternalImport: Boolean,
): String? {
    if (isExternalImport || manifestStore == null) return null
    val cleanScope = accountScope.trim()
    val cleanProjectId = projectId.trim()
    if (cleanScope.isEmpty() || cleanProjectId.isEmpty()) return null
    val candidates = runCatching { manifestStore.listForAccount(cleanScope) }
        .getOrDefault(emptyList())
        .filter { manifest ->
            manifest.projectId == cleanProjectId && manifest.provenanceToken.isNotBlank()
        }
    if (candidates.isEmpty()) return null
    val cleanTargetRegion = targetRegionName?.trim()?.takeIf { it.isNotEmpty() }
    val matching = if (cleanTargetRegion != null) {
        candidates.filter { manifest ->
            manifest.regionName.equals(cleanTargetRegion, ignoreCase = true) ||
                manifest.regionId.equals(cleanTargetRegion, ignoreCase = true)
        }
    } else {
        candidates
    }
    return matching.maxByOrNull { it.updatedAtUtc }?.provenanceToken?.trim()?.takeIf { it.isNotEmpty() }
}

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
    structuralBlockers: List<StudioPlanPreflightBlocker> = emptyList(),
) {
    val density = LocalLinkpointLook.current.densityTokens
    var projectName by rememberSaveable(initialProjectName) { mutableStateOf(initialProjectName) }
    var uploadBundledAssets by rememberSaveable { mutableStateOf(true) }
    var allowInPlaceUpdates by rememberSaveable { mutableStateOf(false) }
    var targetRegionName by rememberSaveable { mutableStateOf("") }
    var conflictResolution by rememberSaveable { mutableStateOf(StudioBuildConflictResolution.PAUSE_ON_CONFLICT) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val activeStructuralBlockers = remember(structuralBlockers) {
        structuralBlockers.filter {
            it is StudioPlanPreflightBlocker.LinksetLimitExceeded ||
                it is StudioPlanPreflightBlocker.LinksetDistanceExceeded
        }
    }
    val structuralBlockerMessages = activeStructuralBlockers.map { blocker ->
        when (blocker) {
            is StudioPlanPreflightBlocker.LinksetLimitExceeded -> stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_blocker_linkset_limit,
                blocker.primCount,
                blocker.maxPrims,
            )

            is StudioPlanPreflightBlocker.LinksetDistanceExceeded -> viewerStringResource(
                "world_build_rez_studio_plan_blocker_linkset_distance",
                "Linkset span (%1\$.1f m) exceeds the maximum allowed (%2\$.0f m).",
                blocker.maxDistanceMeters,
                blocker.maxAllowedMeters,
            )

            else -> ""
        }
    }.filter { it.isNotEmpty() }
    val hasStructuralBlockers = structuralBlockerMessages.isNotEmpty()

    val emptyProjectNameError = stringResource(BuildStudioR.string.offline_build_outbox_error_project_name_required)
    val emptySceneError = viewerStringResource("offline_build_outbox_error_empty_scene", "Add at least one prim before queueing to the Offline Outbox.")

    ThemedDialog(
        title = stringResource(BuildStudioR.string.offline_build_outbox_dialog_title),
        subtitle = stringResource(BuildStudioR.string.offline_build_outbox_dialog_subtitle),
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

                        hasStructuralBlockers -> {
                            validationError = structuralBlockerMessages.first()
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
                                    allowInPlaceUpdates = allowInPlaceUpdates,
                                ),
                            )
                        }
                    }
                },
                enabled = !isQueueing && primCount > 0 && projectName.isNotBlank() && !hasStructuralBlockers,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_studio_outbox_confirm_button"),
            ) {
                Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_queue_offline_button))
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
                label = { Text(stringResource(BuildStudioR.string.offline_build_outbox_project_name_label)) },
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

            val allowInPlaceLabel = viewerStringResource(
                "offline_outbox_build_allow_in_place_updates_label",
                "Allow updating existing live prims in place",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = allowInPlaceLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = allowInPlaceUpdates,
                    onCheckedChange = { allowInPlaceUpdates = it },
                    enabled = !isQueueing,
                    modifier = Modifier
                        .semantics { contentDescription = allowInPlaceLabel }
                        .testTag("offline_studio_outbox_allow_in_place_updates_switch"),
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
                            label = { Text(policy.offlineOutboxLabel()) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_studio_outbox_conflict_${policy.name.lowercase()}"),
                        )
                    }
                }
            }

            Text(
                text = stringResource(BuildStudioR.string.offline_build_outbox_preflight_note),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("offline_studio_outbox_preflight_note"),
            )

            for ((index, blockerMessage) in structuralBlockerMessages.withIndex()) {
                Text(
                    text = blockerMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_studio_outbox_structural_blocker_$index"),
                )
            }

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
