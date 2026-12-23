package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.launch

internal data class OfflineBuildUndoRedoUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoContentDesc: String,
    val redoContentDesc: String,
)

internal fun resolveOfflineBuildUndoRedoUiState(
    resources: Resources,
    nextUndoEntry: OfflineSceneHistoryEntry?,
    nextRedoEntry: OfflineSceneHistoryEntry?,
): OfflineBuildUndoRedoUiState {
    val undoContentDesc = if (nextUndoEntry != null) {
        resources.getString(
            R.string.world_build_undo_kind_cd,
            resources.getString(nextUndoEntry.kind.labelRes),
        )
    } else {
        resources.getString(R.string.shell_undo_action)
    }
    val redoContentDesc = if (nextRedoEntry != null) {
        resources.getString(
            R.string.world_build_redo_kind_cd,
            resources.getString(nextRedoEntry.kind.labelRes),
        )
    } else {
        resources.getString(R.string.shell_redo_action)
    }
    return OfflineBuildUndoRedoUiState(
        canUndo = nextUndoEntry != null,
        canRedo = nextRedoEntry != null,
        undoContentDesc = undoContentDesc,
        redoContentDesc = redoContentDesc,
    )
}

private fun formatOfflineHistoryStatus(
    resources: Resources,
    entry: OfflineSceneHistoryEntry,
    isRedo: Boolean,
): String {
    val kindLabel = resources.getString(entry.kind.labelRes)
    val count = entry.affectedPrimCount
    val pluralRes = if (isRedo) {
        R.plurals.offline_build_history_redo_applied
    } else {
        R.plurals.offline_build_history_undo_applied
    }
    return resources.getQuantityString(pluralRes, count, kindLabel, count)
}

/**
 * Standalone offline Build Studio workspace backed by a local in-memory [OfflineBuildStudioState].
 *
 * Hosts decoupled grid controls ([BuildStudioGridFrameBar], [BuildStudioGridOptionsDialog],
 * [BuildStudioSizeStretchToggles]), pure-Kotlin legacy texture editing ([BuildStudioTextureLogic]),
 * multi-prim alignment ([BuildStudioAlignTab]), unified local undo/redo ([OfflineSceneHistory]),
 * and a minimal prim inspector without accessing any live network session.
 */
@Composable
internal fun OfflineBuildStudioScreen(
    modifier: Modifier = Modifier,
    state: OfflineBuildStudioState = remember { OfflineBuildStudioState() },
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val resources = LocalContext.current.resources
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val scope = rememberCoroutineScope()

    var activeTab by rememberSaveable { mutableStateOf(OfflineBuildStudioTab.OBJECT) }
    var createPreset by rememberSaveable { mutableStateOf(OfflinePrimShapePreset.BOX) }
    var showGridOptionsDialog by rememberSaveable { mutableStateOf(false) }
    var showWeightBreakdown by rememberSaveable { mutableStateOf(false) }
    var showBudgetControls by rememberSaveable { mutableStateOf(false) }
    var customBudgetInput by rememberSaveable { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<BuildStudioStatus?>(null) }

    val prims = state.primsSnapshot()
    val advisoryEstimate = state.advisoryLandImpactEstimate()
    val budgetEvaluation = state.parcelBudgetEvaluation()
    val selectedPrim = state.primarySelectedPrim()
    val promotedRoots = state.promotedSelectedRoots()
    val anchorRootId = resolveAlignAnchorRootId(promotedRoots, state.primarySelectedId)
    val undoRedoUi = resolveOfflineBuildUndoRedoUiState(
        resources = resources,
        nextUndoEntry = state.nextUndoEntry,
        nextRedoEntry = state.nextRedoEntry,
    )

    if (showGridOptionsDialog) {
        BuildStudioGridOptionsDialog(
            settings = state.gridSettings,
            onDismiss = { showGridOptionsDialog = false },
            onSave = { updated ->
                state.updateGridSettings(updated)
                showGridOptionsDialog = false
            },
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("offline_build_studio_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            // Header card with summary and unified scene Undo/Redo actions
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Build,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.offline_build_studio_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.offline_build_studio_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        ThemedUndoRedoHeaderActions(
                            canUndo = undoRedoUi.canUndo,
                            canRedo = undoRedoUi.canRedo,
                            onUndo = {
                                snack.currentSnackbarData?.dismiss()
                                val entry = state.undo()
                                if (entry != null) {
                                    statusBanner = BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = false),
                                        isError = false,
                                    )
                                }
                            },
                            onRedo = {
                                snack.currentSnackbarData?.dismiss()
                                val entry = state.redo()
                                if (entry != null) {
                                    statusBanner = BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = true),
                                        isError = false,
                                    )
                                }
                            },
                            undoTestTag = "offline_build_undo_button",
                            redoTestTag = "offline_build_redo_button",
                            undoContentDescription = undoRedoUi.undoContentDesc,
                            redoContentDescription = undoRedoUi.redoContentDesc,
                        )
                    }

                    Text(
                        text = pluralStringResource(
                            R.plurals.offline_build_studio_prim_count,
                            prims.size,
                            prims.size,
                            state.selectedLocalIds.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.testTag("offline_build_prim_count"),
                    )

                    // Advisory Land Impact readout and budget/breakdown toggles
                    val advisorySummaryText = if (budgetEvaluation != null) {
                        stringResource(
                            R.string.offline_build_advisory_li_summary_with_budget,
                            advisoryEstimate.landImpact,
                            budgetEvaluation.targetBudget,
                        )
                    } else {
                        stringResource(
                            R.string.offline_build_advisory_li_summary,
                            advisoryEstimate.landImpact,
                        )
                    }
                    Text(
                        text = advisorySummaryText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (budgetEvaluation?.isOverBudget == true) cs.error else cs.onSurface,
                        modifier = Modifier.testTag("offline_build_advisory_li_summary"),
                    )

                    if (budgetEvaluation != null && !budgetEvaluation.isOverBudget) {
                        Text(
                            text = stringResource(
                                R.string.offline_build_budget_remaining,
                                budgetEvaluation.remainingBudget,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("offline_build_budget_remaining"),
                        )
                    }

                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = showWeightBreakdown,
                            onClick = { showWeightBreakdown = !showWeightBreakdown },
                            label = {
                                Text(
                                    stringResource(
                                        if (showWeightBreakdown) {
                                            R.string.offline_build_li_breakdown_hide
                                        } else {
                                            R.string.offline_build_li_breakdown_show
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
                                showBudgetControls = !showBudgetControls
                                if (showBudgetControls) {
                                    customBudgetInput = state.targetParcelBudget?.toString().orEmpty()
                                }
                            },
                            label = {
                                Text(
                                    if (state.targetParcelBudget != null) {
                                        stringResource(
                                            R.string.offline_build_budget_button_active,
                                            state.targetParcelBudget!!,
                                        )
                                    } else {
                                        stringResource(R.string.offline_build_budget_button)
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
                                R.string.offline_build_budget_over_warning,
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
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 12.dp,
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_download,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.downloadWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_download"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_physics,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.physicsWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_physics"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.offline_build_li_server,
                                        LocaleFormatters.formatDecimal(advisoryEstimate.serverWeight, decimals = 1),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    modifier = Modifier.testTag("offline_build_li_server"),
                                )
                            }
                            Text(
                                text = stringResource(R.string.offline_build_advisory_li_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("offline_build_advisory_li_note"),
                            )
                        }
                    }

                    if (showBudgetControls) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("offline_build_budget_controls"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.offline_build_budget_title),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurfaceVariant,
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
                                            customBudgetInput = preset.landImpactAllowance.toString()
                                        },
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.offline_build_budget_preset_label,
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedTextField(
                                    value = customBudgetInput,
                                    onValueChange = { input ->
                                        customBudgetInput = input.filter { it.isDigit() }
                                    },
                                    label = { Text(stringResource(R.string.offline_build_budget_custom_label)) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("offline_build_budget_custom_input"),
                                )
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
                                    Text(stringResource(R.string.offline_build_budget_apply))
                                }
                                ThemedButton(
                                    onClick = {
                                        state.clearTargetParcelBudget()
                                        customBudgetInput = ""
                                    },
                                    enabled = state.targetParcelBudget != null,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("offline_build_budget_clear_button"),
                                ) {
                                    Text(stringResource(R.string.offline_build_budget_clear))
                                }
                            }
                        }
                    }

                    // Shape preset chips for prim creation
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalSpacing = 6.dp,
                    ) {
                        OfflinePrimShapePreset.entries.forEach { preset ->
                            ThemedChip(
                                selected = createPreset == preset,
                                onClick = { createPreset = preset },
                                label = { Text(stringResource(preset.labelRes)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("offline_build_create_preset_${preset.testTagSuffix}"),
                            )
                        }
                    }

                    // Scene prim lifecycle toolbar
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = 8.dp,
                    ) {
                        ThemedButton(
                            onClick = {
                                val _ = state.createPrim(preset = createPreset)
                                statusBanner = null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_create_prim_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_create_prim))
                        }

                        ThemedButton(
                            onClick = { state.selectAll() },
                            enabled = prims.isNotEmpty(),
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_select_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_select_all))
                        }
                    }

                    ThemedHorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        val canDelete = state.selectedLocalIds.isNotEmpty()
                        ThemedButton(
                            onClick = {
                                val removed = state.deleteSelectedPrims()
                                statusBanner = null
                                if (removed > 0) {
                                    val deleteEntryId = state.nextUndoEntry?.id
                                    val message = resources.getQuantityString(
                                        R.plurals.offline_build_delete_snackbar_message,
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
                                                statusBanner = BuildStudioStatus(
                                                    message = formatOfflineHistoryStatus(
                                                        resources = resources,
                                                        entry = restored,
                                                        isRedo = false,
                                                    ),
                                                    isError = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = canDelete,
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                            border = BorderStroke(1.dp, if (canDelete) cs.error else cs.outlineVariant),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_delete_prim_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.offline_build_studio_delete))
                        }
                    }
                }
            }

            statusBanner?.let { banner ->
                ThemedInlineStatusBanner(
                    message = banner.message,
                    tone = if (banner.isError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_status_banner"),
                )
            }

            // Local scene prim selector strip
            if (prims.isEmpty()) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_empty_scene"),
                ) {
                    Text(
                        text = stringResource(R.string.offline_build_studio_empty_scene),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(density.cardPadding),
                    )
                }
            } else {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_prim_list"),
                    horizontalSpacing = 6.dp,
                ) {
                    for (prim in prims) {
                        val isSelected = prim.localId in state.selectedLocalIds
                        val presetLabel = stringResource(OfflinePrimShapePreset.fromParams(prim.params).labelRes)
                        ThemedChip(
                            selected = isSelected,
                            onClick = { state.toggleSelectPrim(prim.localId) },
                            label = {
                                Text(
                                    text = "#${prim.localId} · $presetLabel",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_prim_chip_${prim.localId}"),
                        )
                    }
                }
            }

            // Sub-tabs: Object / Texture / Align
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("offline_build_subtabs"),
                horizontalSpacing = 8.dp,
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.world_build_studio_tab_object),
                    selected = activeTab == OfflineBuildStudioTab.OBJECT,
                    role = Role.Tab,
                    onClick = { activeTab = OfflineBuildStudioTab.OBJECT },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_tab_object"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.world_build_studio_tab_texture),
                    selected = activeTab == OfflineBuildStudioTab.TEXTURE,
                    role = Role.Tab,
                    onClick = { activeTab = OfflineBuildStudioTab.TEXTURE },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_tab_texture"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.world_build_studio_tab_align),
                    selected = activeTab == OfflineBuildStudioTab.ALIGN,
                    role = Role.Tab,
                    onClick = { activeTab = OfflineBuildStudioTab.ALIGN },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_tab_align"),
                )
            }

            ThemedHorizontalDivider()

            when (activeTab) {
                OfflineBuildStudioTab.OBJECT -> OfflineBuildObjectPanel(
                    state = state,
                    prim = selectedPrim,
                    onOpenGridOptions = { showGridOptionsDialog = true },
                )

                OfflineBuildStudioTab.TEXTURE -> OfflineBuildTexturePanel(
                    state = state,
                    prim = selectedPrim,
                )

                OfflineBuildStudioTab.ALIGN -> BuildStudioAlignTab(
                    promotedRoots = promotedRoots,
                    anchorRootId = anchorRootId,
                    isConnected = true,
                    onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                        val descriptor = formatAlignAxisDescriptor(resources, mode, axis, edge)
                        val result = state.executeAlign(
                            mode = mode,
                            axis = axis,
                            edge = edge,
                            anchorToRoot = anchorToRoot,
                            label = descriptor,
                        )
                        statusBanner = if (result.moves.isEmpty()) {
                            BuildStudioStatus(
                                message = resources.getString(R.string.world_build_align_already_aligned),
                                isError = false,
                            )
                        } else {
                            BuildStudioStatus(
                                message = formatAlignResultMessage(
                                    resources = resources,
                                    mode = mode,
                                    movedCount = result.moves.size,
                                    skippedCount = result.skippedLockedCount,
                                    axisDescriptor = descriptor,
                                ),
                                isError = false,
                            )
                        }
                    },
                )
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun OfflineBuildObjectPanel(
    state: OfflineBuildStudioState,
    prim: SimObject?,
    onOpenGridOptions: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val precision = state.gridSettings.decimalPrecision

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_object_panel"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        BuildStudioGridFrameBar(
            settings = state.gridSettings,
            referenceCandidates = state.referenceCandidates(),
            selectedReferenceLocalId = state.referenceLocalId,
            enabled = true,
            onSelectFrame = state::selectCoordinateFrame,
            onToggleSnap = state::toggleSnap,
            onSelectReferenceLocalId = state::selectReferenceLocalId,
            onOpenGridOptions = onOpenGridOptions,
        )

        if (prim == null) {
            return
        }

        // Position section with frame-aware +/- nudges and editable X/Y/Z fields
        OfflineVec3TransformSection(
            title = stringResource(R.string.offline_build_studio_position_section),
            value = prim.position,
            precision = precision,
            key = prim.localId to state.revision,
            tagPrefix = "offline_build_pos",
            onApply = { next -> val _ = state.updatePosition(prim.localId, next) },
            onNudge = { axis, dir -> val _ = state.nudgePosition(prim.localId, axis, dir) },
        )

        // Rotation (Euler degrees) section
        val euler = prim.rotation.toEulerDegrees()
        OfflineVec3TransformSection(
            title = stringResource(R.string.world_build_studio_rotation_section),
            value = euler,
            precision = precision,
            key = prim.localId to state.revision,
            tagPrefix = "offline_build_rot",
            onApply = { next -> val _ = state.updateRotationEuler(prim.localId, next) },
            onNudge = null,
        )

        // Scale section + stretch toggles
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OfflineVec3TransformSection(
                title = stringResource(R.string.world_build_studio_size_section),
                value = prim.scale,
                precision = precision,
                key = prim.localId to state.revision,
                tagPrefix = "offline_build_scale",
                onApply = { next -> val _ = state.updateScale(prim.localId, next) },
                onNudge = null,
            )
            BuildStudioSizeStretchToggles(
                stretchBothSides = state.gridSettings.stretchBothSides,
                stretchTextures = state.gridSettings.stretchTextures,
                enabled = true,
                onToggleBothSides = state::toggleStretchBothSides,
                onToggleStretchTextures = state::toggleStretchTextures,
            )
        }

        // Basic shape parameters section
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_tab_shape))
                val activePreset = OfflinePrimShapePreset.fromParams(prim.params)
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    OfflinePrimShapePreset.entries.forEach { preset ->
                        ThemedChip(
                            selected = activePreset == preset,
                            onClick = { val _ = state.updateShapePreset(prim.localId, preset) },
                            label = { Text(stringResource(preset.labelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_shape_${preset.testTagSuffix}"),
                        )
                    }
                }

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_hollow),
                    value = prim.params.profileHollow,
                    valueRange = 0f..0.95f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(profileHollow = v) }
                    },
                    testTagPrefix = "offline_build_shape_hollow",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_twist),
                    value = prim.params.twist,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(twist = v) }
                    },
                    testTagPrefix = "offline_build_shape_twist",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_taper_x),
                    value = prim.params.taperX,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(taperX = v) }
                    },
                    testTagPrefix = "offline_build_shape_taper_x",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_taper_y),
                    value = prim.params.taperY,
                    valueRange = -1f..1f,
                    valueFormatter = { LocaleFormatters.formatTrimmedDecimal(it.toDouble(), 2) },
                    onValueChange = { v ->
                        val _ = state.updatePrimParams(prim.localId) { it.copy(taperY = v) }
                    },
                    testTagPrefix = "offline_build_shape_taper_y",
                )
            }
        }
    }
}

@Composable
private fun OfflineVec3TransformSection(
    title: String,
    value: Vec3,
    precision: Int,
    key: Any,
    tagPrefix: String,
    onApply: (Vec3) -> Unit,
    onNudge: ((TransformAxis, Int) -> Unit)?,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var xText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.x.toDouble(), precision))
    }
    var yText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.y.toDouble(), precision))
    }
    var zText by remember(key, precision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(value.z.toDouble(), precision))
    }

    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedSectionTitle(title)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedTextField(
                    value = xText,
                    onValueChange = { xText = it },
                    label = { Text("X") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_x"),
                )
                ThemedTextField(
                    value = yText,
                    onValueChange = { yText = it },
                    label = { Text("Y") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_y"),
                )
                ThemedTextField(
                    value = zText,
                    onValueChange = { zText = it },
                    label = { Text("Z") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_z"),
                )
            }

            if (onNudge != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TransformAxis.entries.forEach { axis ->
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedIconButton(
                                onClick = { onNudge(axis, -1) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("${tagPrefix}_nudge_${axis.name.lowercase()}_minus"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Remove,
                                    contentDescription = "-${axis.name}",
                                )
                            }
                            ThemedIconButton(
                                onClick = { onNudge(axis, +1) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("${tagPrefix}_nudge_${axis.name.lowercase()}_plus"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Add,
                                    contentDescription = "+${axis.name}",
                                )
                            }
                        }
                    }
                }
            }

            ThemedButton(
                onClick = {
                    val nx = LocaleFormatters.parseDecimalFloat(xText) ?: value.x
                    val ny = LocaleFormatters.parseDecimalFloat(yText) ?: value.y
                    val nz = LocaleFormatters.parseDecimalFloat(zText) ?: value.z
                    onApply(Vec3(nx, ny, nz))
                },
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${tagPrefix}_apply"),
            ) {
                Text(stringResource(R.string.world_build_studio_apply_transform))
            }
        }
    }
}

@Composable
private fun OfflineBuildTexturePanel(
    state: OfflineBuildStudioState,
    prim: SimObject?,
) {
    val density = LocalLinkpointLook.current.densityTokens
    if (prim == null) {
        return
    }
    val faceCount = prim.resolvedFaceCount()
    val face = state.inspectFaceAppearance(prim)
    val rotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(face.rotation)

    var repeatUText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.repeatU.toDouble(), 3))
    }
    var repeatVText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.repeatV.toDouble(), 3))
    }
    var offsetUText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.offsetU.toDouble(), 3))
    }
    var offsetVText by remember(prim.localId, state.selectedFaceIndex, state.revision) {
        mutableStateOf(LocaleFormatters.formatTrimmedDecimal(face.offsetV.toDouble(), 3))
    }
    var bumpMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_texture_panel"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        // Face selector
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("offline_build_face_selector"),
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                selected = state.selectedFaceIndex < 0,
                onClick = { state.selectFace(OfflineBuildStudioState.ALL_FACES_INDEX) },
                label = { Text(stringResource(R.string.world_build_studio_all_faces)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_face_all"),
            )
            for (idx in 0 until faceCount) {
                ThemedChip(
                    selected = state.selectedFaceIndex == idx,
                    onClick = { state.selectFace(idx) },
                    label = { Text(stringResource(R.string.world_build_studio_face_indexed, idx)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_face_$idx"),
                )
            }
        }

        // Tint RGBA + Glow + Fullbright
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_red),
                    value = face.color.getOrElse(0) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { r ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(r, it.color[1], it.color[2], it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_r",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_green),
                    value = face.color.getOrElse(1) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { g ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], g, it.color[2], it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_g",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_pbr_blue),
                    value = face.color.getOrElse(2) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { b ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], it.color[1], b, it.color[3]))
                        }
                    },
                    testTagPrefix = "offline_build_tint_b",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.offline_build_studio_alpha),
                    value = face.color.getOrElse(3) { 1f },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { a ->
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(color = floatArrayOf(it.color[0], it.color[1], it.color[2], a))
                        }
                    },
                    testTagPrefix = "offline_build_tint_a",
                )
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_glow),
                    value = face.glow,
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    onValueChange = { g ->
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(glow = g) }
                    },
                    testTagPrefix = "offline_build_glow",
                )
                ThemedSwitchRow(
                    title = stringResource(R.string.world_build_studio_fullbright),
                    checked = face.fullbright,
                    onCheckedChange = { fb ->
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(fullbright = fb) }
                    },
                    modifier = Modifier.testTag("offline_build_fullbright"),
                )
            }
        }

        // Repeat U/V, Offset U/V, Rotation
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedTextField(
                        value = repeatUText,
                        onValueChange = { repeatUText = it },
                        label = { Text(stringResource(R.string.world_build_studio_repeat_u)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("offline_build_repeat_u"),
                    )
                    ThemedTextField(
                        value = repeatVText,
                        onValueChange = { repeatVText = it },
                        label = { Text(stringResource(R.string.world_build_studio_repeat_v)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("offline_build_repeat_v"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedTextField(
                        value = offsetUText,
                        onValueChange = { offsetUText = it },
                        label = { Text(stringResource(R.string.world_build_studio_offset_u)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("offline_build_offset_u"),
                    )
                    ThemedTextField(
                        value = offsetVText,
                        onValueChange = { offsetVText = it },
                        label = { Text(stringResource(R.string.world_build_studio_offset_v)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("offline_build_offset_v"),
                    )
                }
                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_rotation),
                    value = rotDeg,
                    valueRange = -180f..180f,
                    unit = SliderValueUnit.DEGREES,
                    onValueChange = { deg ->
                        val rad = BuildStudioTextureLogic.degreesToRadians(deg)
                        val _ = state.updateFaceAppearance(prim.localId) { it.copy(rotation = rad) }
                    },
                    testTagPrefix = "offline_build_tex_rotation",
                )
                ThemedButton(
                    onClick = {
                        val ru = LocaleFormatters.parseDecimalFloat(repeatUText) ?: face.repeatU
                        val rv = LocaleFormatters.parseDecimalFloat(repeatVText) ?: face.repeatV
                        val ou = (LocaleFormatters.parseDecimalFloat(offsetUText) ?: face.offsetU).coerceIn(-1f, 1f)
                        val ov = (LocaleFormatters.parseDecimalFloat(offsetVText) ?: face.offsetV).coerceIn(-1f, 1f)
                        val _ = state.updateFaceAppearance(prim.localId) {
                            it.copy(repeatU = ru, repeatV = rv, offsetU = ou, offsetV = ov)
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_texture_apply"),
                ) {
                    Text(stringResource(R.string.world_build_studio_apply_texture_color))
                }
            }
        }

        // Mapping, Shininess, Bumpiness (reusing BuildStudioTextureLogic enums)
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedSectionTitle(stringResource(R.string.world_build_studio_mapping))
                val activeMapping = LegacyMappingOption.fromWireValue(face.texGen) ?: LegacyMappingOption.DEFAULT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LegacyMappingOption.entries.forEach { option ->
                        ThemedChip(
                            selected = activeMapping == option,
                            onClick = {
                                val _ = state.updateFaceAppearance(prim.localId) {
                                    it.copy(texGen = option.wireValue)
                                }
                            },
                            label = { Text(stringResource(option.labelRes)) },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_mapping_${option.testTagSuffix}"),
                        )
                    }
                }

                ThemedSectionTitle(stringResource(R.string.world_build_studio_shininess))
                val activeShininess = LegacyShininessOption.fromWireValue(face.shininess)
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                ) {
                    LegacyShininessOption.entries.forEach { option ->
                        ThemedChip(
                            selected = activeShininess == option,
                            onClick = {
                                val _ = state.updateFaceAppearance(prim.localId) {
                                    it.copy(shininess = option.wireValue)
                                }
                            },
                            label = { Text(stringResource(option.labelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_build_shininess_${option.testTagSuffix}"),
                        )
                    }
                }

                ThemedSectionTitle(stringResource(R.string.world_build_studio_bumpiness))
                val activeBump = LegacyBumpinessOption.fromWireValue(face.bumpiness)
                val bumpLabel = activeBump?.let { stringResource(it.labelRes) }
                    ?: stringResource(R.string.world_build_studio_bumpiness_custom, face.bumpiness)
                Box(modifier = Modifier.fillMaxWidth()) {
                    ThemedButton(
                        onClick = { bumpMenuExpanded = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_bumpiness_selector"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = bumpLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.Filled.ArrowDropDown,
                                contentDescription = null,
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = bumpMenuExpanded,
                        onDismissRequest = { bumpMenuExpanded = false },
                    ) {
                        LegacyBumpinessOption.entries.forEach { option ->
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(option.labelRes)) },
                                onClick = {
                                    val _ = state.updateFaceAppearance(prim.localId) {
                                        it.copy(bumpiness = option.wireValue)
                                    }
                                    bumpMenuExpanded = false
                                },
                                modifier = Modifier.testTag("offline_build_bumpiness_${option.testTagSuffix}"),
                            )
                        }
                    }
                }
            }
        }
    }
}
