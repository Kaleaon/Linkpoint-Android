package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun OfflineBuildStudioAdvisoryLiSection(
    state: OfflineBuildStudioState,
    showWeightBreakdown: Boolean,
    onShowWeightBreakdownChange: (Boolean) -> Unit,
    showBudgetControls: Boolean,
    onShowBudgetControlsChange: (Boolean) -> Unit,
    customBudgetInput: String,
    onCustomBudgetInputChange: (String) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val advisoryEstimate = state.advisoryLandImpactEstimate()
    val budgetEvaluation = state.parcelBudgetEvaluation()
    val advisorySummaryText = if (budgetEvaluation != null) {
        stringResource(
            BuildStudioR.string.offline_build_advisory_li_summary_with_budget,
            advisoryEstimate.landImpact,
            budgetEvaluation.targetBudget,
        )
    } else {
        viewerStringResource(
            "offline_build_advisory_li_summary",
            "Advisory est. Land Impact: ~%1\$d LI",
            advisoryEstimate.landImpact,
        )
    }
    Text(
        text = advisorySummaryText,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        color = if (budgetEvaluation?.isOverBudget == true) contentCs.error else contentCs.onSurface,
        modifier = Modifier.testTag("offline_build_advisory_li_summary"),
    )

    if (budgetEvaluation != null && !budgetEvaluation.isOverBudget) {
        Text(
            text = viewerStringResource(
                "offline_build_budget_remaining",
                "Advisory budget remaining: %1\$d LI",
                budgetEvaluation.remainingBudget,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier.testTag("offline_build_budget_remaining"),
        )
    }

    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = showWeightBreakdown,
            onClick = { onShowWeightBreakdownChange(!showWeightBreakdown) },
            label = {
                Text(
                    stringResource(
                        if (showWeightBreakdown) {
                            BuildStudioR.string.offline_build_li_breakdown_hide
                        } else {
                            BuildStudioR.string.offline_build_li_breakdown_show
                        },
                    ),
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_li_breakdown_toggle"),
        )
        ThemedChip(
            selected = showBudgetControls || state.targetParcelBudget != null,
            onClick = {
                onShowBudgetControlsChange(!showBudgetControls)
                if (showBudgetControls) {
                    onCustomBudgetInputChange(state.targetParcelBudget?.toString().orEmpty())
                }
            },
            label = {
                Text(
                    if (state.targetParcelBudget != null) {
                        viewerStringResource(
                            "offline_build_budget_button_active",
                            "Budget: %1\$d LI",
                            state.targetParcelBudget!!,
                        )
                    } else {
                        stringResource(BuildStudioR.string.offline_build_budget_button)
                    },
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_budget_toggle"),
        )
    }

    if (budgetEvaluation?.isOverBudget == true) {
        ThemedInlineStatusBanner(
            message = stringResource(
                BuildStudioR.string.offline_build_budget_over_warning,
                budgetEvaluation.estimatedLandImpact,
                budgetEvaluation.targetBudget,
                budgetEvaluation.overBudgetBy,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_budget_warning"),
        )
    }

    if (showWeightBreakdown) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_li_breakdown"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 12.dp,
            ) {
                Text(
                    text = viewerStringResource(
                        "offline_build_li_download",
                        "Download: %1\$s",
                        LocaleFormatters.formatDecimal(advisoryEstimate.downloadWeight, decimals = 1),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("offline_build_li_download"),
                )
                Text(
                    text = viewerStringResource(
                        "offline_build_li_physics",
                        "Physics: %1\$s",
                        LocaleFormatters.formatDecimal(advisoryEstimate.physicsWeight, decimals = 1),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("offline_build_li_physics"),
                )
                Text(
                    text = viewerStringResource(
                        "offline_build_li_server",
                        "Server: %1\$s",
                        LocaleFormatters.formatDecimal(advisoryEstimate.serverWeight, decimals = 1),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("offline_build_li_server"),
                )
            }
            Text(
                text = viewerStringResource("offline_build_advisory_li_note", "Advisory estimate — simulator GetObjectCost is authoritative when connected."),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("offline_build_advisory_li_note"),
            )
        }
    }

    if (showBudgetControls) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_budget_controls"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.offline_build_budget_title),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 6.dp,
            ) {
                val quickPresets = listOf(
                    ParcelBudgetPreset.PARCEL_512,
                    ParcelBudgetPreset.PARCEL_1024,
                    ParcelBudgetPreset.PARCEL_2048,
                    ParcelBudgetPreset.PARCEL_4096,
                    ParcelBudgetPreset.PARCEL_FULL_REGION,
                )
                for (preset in quickPresets) {
                    ThemedChip(
                        selected = state.targetParcelBudget == preset.landImpactAllowance,
                        onClick = {
                            state.applyParcelBudgetPreset(preset)
                            onCustomBudgetInputChange(preset.landImpactAllowance.toString())
                        },
                        label = {
                            Text(
                                viewerStringResource(
                                    "offline_build_budget_preset_label",
                                    "%1\$s m² (%2\$d LI)",
                                    LocaleFormatters.formatInteger(preset.areaSqm),
                                    preset.landImpactAllowance,
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_budget_preset_${preset.areaSqm}"),
                    )
                }
            }
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                content = {
                    ThemedTextField(
                        value = customBudgetInput,
                        onValueChange = { input ->
                            onCustomBudgetInputChange(input.filter { it.isDigit() })
                        },
                        label = { Text(stringResource(BuildStudioR.string.offline_build_budget_custom_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .preserveBuildStudioFocus()
                            .testTag("offline_build_budget_custom_input"),
                    )
                },
                actions = {
                    val parsedCustomBudget = customBudgetInput.toIntOrNull()?.takeIf { it > 0 }
                    ThemedButton(
                        onClick = {
                            if (parsedCustomBudget != null) {
                                state.updateTargetParcelBudget(parsedCustomBudget)
                            }
                        },
                        enabled = parsedCustomBudget != null,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_budget_apply_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.offline_build_budget_apply))
                    }
                    ThemedButton(
                        onClick = {
                            state.clearTargetParcelBudget()
                            onCustomBudgetInputChange("")
                        },
                        enabled = state.targetParcelBudget != null,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_budget_clear_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.offline_build_budget_clear))
                    }
                },
            )
        }
    }
}

@Composable
internal fun OfflineBuildStudioLifecycleToolbar(
    state: OfflineBuildStudioState,
    prims: List<SimObject>,
    isExportingCollada: Boolean,
    createPreset: OfflinePrimShapePreset,
    onCreatePresetChange: (OfflinePrimShapePreset) -> Unit,
    onFocusCamera: (Vec3, Float) -> Unit,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    onShowLinearArray: () -> Unit,
    onShowColladaExportDialog: () -> Unit,
    runGuardedAction: (() -> Unit) -> Unit,
) {
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        OfflinePrimShapePreset.entries.forEach { preset ->
            ThemedChip(
                selected = createPreset == preset,
                onClick = { onCreatePresetChange(preset) },
                label = { Text(stringResource(preset.labelRes)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_create_preset_${preset.testTagSuffix}"),
            )
        }
    }

    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = 8.dp,
    ) {
        ThemedButton(
            onClick = {
                runGuardedAction {
                    val created = state.createPrim(preset = createPreset)
                    onFocusCamera(
                        created.position,
                        OfflineBuildStudioState.computePrimFocusRadius(created),
                    )
                    onStatusBannerChange(null)
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_create_prim_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(BuildStudioR.string.offline_build_studio_create_prim))
        }

        ThemedButton(
            onClick = { runGuardedAction { state.selectAll() } },
            enabled = prims.isNotEmpty(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_select_all_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.SelectAll,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(BuildStudioR.string.offline_build_studio_select_all))
        }

        ThemedButton(
            onClick = { onShowLinearArray() },
            enabled = state.selectedLocalIds.isNotEmpty(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_array_button"),
        ) {
            Text(stringResource(BuildStudioR.string.offline_array_title))
        }

        ThemedButton(
            onClick = { onShowColladaExportDialog() },
            enabled = prims.isNotEmpty() && !isExportingCollada,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_export_dae_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.Archive,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(BuildStudioR.string.offline_build_collada_export_button))
        }
    }
}

@Composable
internal fun OfflineBuildStudioProjectToolbar(
    state: OfflineBuildStudioState,
    prims: List<SimObject>,
    hasUnsavedChanges: Boolean,
    showRecoverAction: Boolean,
    outboxStore: OfflineOutboxStore?,
    normalizedAccountScope: String?,
    hasSelectedAccount: Boolean,
    isProjectBusy: Boolean,
    isExportingCollada: Boolean,
    openQueueOutboxDialog: () -> Unit,
    onRequestOpenPfs: (Boolean) -> Unit,
    onRequestSavePfs: () -> Unit,
    onRequestRecoverPfs: (Boolean) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val canQueueToOutbox = !isProjectBusy && hasSelectedAccount
    val hasPfsOverwriteRisk = prims.isNotEmpty() || state.canUndo || hasUnsavedChanges
    if (showRecoverAction) {
        ThemedInlineStatusBanner(
            message = viewerStringResource("offline_grid_pfs_recovery_available", "Uncommitted autosave or undo journal detected."),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_pfs_recovery_banner"),
        )
    }
    if (isProjectBusy || isExportingCollada) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_toolbar_busy_indicator"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = stringResource(
                    if (isExportingCollada) {
                        BuildStudioR.string.offline_build_collada_exporting_status
                    } else {
                        BuildStudioR.string.offline_grid_pfs_working_status
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            ThemedLinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_toolbar_progress_bar"),
            )
        }
    }
    if (outboxStore != null && normalizedAccountScope == null) {
        Text(
            text = viewerStringResource("offline_build_outbox_no_account_notice", "Select a saved account in Offline Companion Hub before queueing builds to the Outbox."),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_outbox_no_account_notice"),
        )
    }
    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = 8.dp,
    ) {
        if (outboxStore != null) {
            ThemedButton(
                enabled = canQueueToOutbox,
                onClick = openQueueOutboxDialog,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_queue_outbox_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.UploadFile,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_queue_offline_button))
            }
        }

        ThemedButton(
            enabled = !isProjectBusy,
            onClick = { onRequestOpenPfs(hasPfsOverwriteRisk) },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_pfs_open_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.FolderOpen,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(viewerStringResource("offline_grid_pfs_open_btn", "Open .pfs"))
        }

        ThemedButton(
            enabled = !isProjectBusy,
            onClick = onRequestSavePfs,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_pfs_save_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Save,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(viewerStringResource("offline_grid_pfs_save_btn", "Save .pfs"))
        }

        if (showRecoverAction) {
            ThemedButton(
                enabled = !isProjectBusy,
                onClick = { onRequestRecoverPfs(hasPfsOverwriteRisk) },
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_pfs_recover_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.ResetUndo,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(viewerStringResource("offline_grid_pfs_recover_btn", "Recover autosave"))
            }
        }
    }
}

@Composable
internal fun OfflineBuildStudioDeleteRow(
    state: OfflineBuildStudioState,
    snack: SnackbarHostState,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    runGuardedAction: (() -> Unit) -> Unit,
    resources: Resources,
    scope: CoroutineScope,
) {
    val contentCs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        val canDelete = state.selectedLocalIds.isNotEmpty()
        val handleDeleteSelectedPrims: () -> Unit = {
            val deleteResult = state.deleteSelectedPrimsWithResult()
            val removed = deleteResult.deletedCount
            val skippedLocked = deleteResult.skippedLockedCount
            onStatusBannerChange(
                when {
                    removed == 0 && skippedLocked > 0 -> BuildStudioStatus(
                        message = resources.getQuantityString(
                            ViewerResourceBridge.pluralResByName("offline_build_delete_blocked_locked", "Cannot delete %1\$d locked prim. Unlock it in the Permissions tab first.", "Cannot delete %1\$d locked prims. Unlock them in the Permissions tab first."),
                            skippedLocked,
                            skippedLocked,
                        ),
                        isError = true,
                    )

                    removed > 0 && skippedLocked > 0 -> BuildStudioStatus(
                        message = resources.getQuantityString(
                            ViewerResourceBridge.pluralResByName("offline_build_delete_partial_locked", "Deleted %1\$d prim · Protected %2\$d locked", "Deleted %1\$d prims · Protected %2\$d locked"),
                            removed,
                            removed,
                            skippedLocked,
                        ),
                        isError = false,
                    )

                    else -> null
                },
            )
            if (removed > 0) {
                val deleteEntryId = state.nextUndoEntry?.id
                val message = resources.getQuantityString(
                    ViewerResourceBridge.pluralResByName("offline_build_delete_snackbar_message", "Deleted %1\$d prim", "Deleted %1\$d prims"),
                    removed,
                    removed,
                )
                val _ = scope.launch {
                    val _ = showUndoSnackbar(
                        hostState = snack,
                        message = message,
                    ) {
                        val restored = deleteEntryId?.let(state::undoIfTopEntry)
                        if (restored != null) {
                            onStatusBannerChange(
                                BuildStudioStatus(
                                    message = formatOfflineHistoryStatus(
                                        resources = resources,
                                        entry = restored,
                                        isRedo = false,
                                    ),
                                    isError = false,
                                ),
                            )
                        }
                    }
                }
            }
        }
        ThemedButton(
            onClick = { runGuardedAction(handleDeleteSelectedPrims) },
            enabled = canDelete,
            variant = ThemedButtonVariant.OUTLINED,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
            border = LocalLinkpointLook.current.borderStroke(color = if (canDelete) contentCs.error else contentCs.outlineVariant),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_build_delete_prim_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Trash,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
            Text(stringResource(BuildStudioR.string.offline_build_studio_delete))
        }
    }
}

@Composable
internal fun OfflineBuildStudioOutlinerSection(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    prims: List<SimObject>,
    runGuardedAction: (() -> Unit) -> Unit,
    onFocusCamera: (Vec3, Float) -> Unit,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    resources: Resources,
) {
    if (prims.isEmpty()) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_empty_scene"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(BuildStudioR.string.offline_build_studio_empty_scene),
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurfaceVariant,
            )
        }
    } else {
        OfflineBuildStudioLinksetOutlinerSection(
            state = state,
            prims = prims,
            onSelectPart = { part ->
                runGuardedAction {
                    val action = resolveOutlinerSelectionAction(
                        part = part,
                        editLinkedEnabled = state.editLinkedEnabled,
                        multiSelectEnabled = state.multiSelectEnabled,
                    )
                    if (action.enableEditLinked) {
                        state.toggleEditLinked(true)
                    }
                    if (action.toggleMultiSelect) {
                        state.toggleSelectPrim(action.targetLocalId)
                    } else {
                        state.selectPrim(action.targetLocalId)
                    }
                }
            },
            onFocusPart = { part ->
                val (focusCenter, focusRadius) = state.computeFocusTargetAndRadiusFor(part.localId)
                onFocusCamera(focusCenter, focusRadius)
            },
            onDelinkPart = { part ->
                runGuardedAction {
                    if (backend.delinkObjects(listOf(part.localId)) { err ->
                            onStatusBannerChange(BuildStudioStatus(err, isError = true))
                        }
                    ) {
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = resources.getString(BuildStudioR.string.world_build_studio_status_delink_requested),
                                isError = false,
                            ),
                        )
                    }
                }
            },
        )
    }
}
