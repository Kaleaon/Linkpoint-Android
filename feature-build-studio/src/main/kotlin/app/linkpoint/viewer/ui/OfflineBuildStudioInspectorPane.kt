package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveHeadStyleTitleCasing
import app.linkpoint.viewer.theme.resolveHeadStyleTitleTypography
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun OfflineBuildStudioInspectorPane(
    modifier: Modifier,
    ownVerticalScroll: Boolean,
    inspectorScrollState: ScrollState,
    state: OfflineBuildStudioState,
    hasUnsavedChanges: Boolean,
    showRecoverAction: Boolean,
    backend: OfflineSceneBuildBackend,
    prims: List<SimObject>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    selectedPrim: SimObject?,
    selectedInspectInfo: ObjectInspectInfo?,
    posSizeDecimals: Int,
    rotDecimals: Int,
    objectEditGuard: OfflineBuildStudioObjectEditGuard,
    promotedRoots: List<SimObject>,
    anchorRootId: Long?,
    undoRedoUi: OfflineBuildUndoRedoUiState,
    assetDisplayNames: Map<UUID, String>,
    offlineMaterialEnv: BuildMaterialEnvironment.Offline,
    swatchSession: BuildStudioMaterialSwatchSession,
    snack: SnackbarHostState,
    outboxStore: OfflineOutboxStore?,
    normalizedAccountScope: String?,
    hasSelectedAccount: Boolean,
    isProjectBusy: Boolean,
    isExportingCollada: Boolean,
    activeTab: BuildStudioTab,
    onActiveTabChange: (BuildStudioTab) -> Unit,
    createPreset: OfflinePrimShapePreset,
    onCreatePresetChange: (OfflinePrimShapePreset) -> Unit,
    showWeightBreakdown: Boolean,
    onShowWeightBreakdownChange: (Boolean) -> Unit,
    showBudgetControls: Boolean,
    onShowBudgetControlsChange: (Boolean) -> Unit,
    customBudgetInput: String,
    onCustomBudgetInputChange: (String) -> Unit,
    statusBanner: BuildStudioStatus?,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    copiedShape: BuildShapeClipboard,
    onCopiedShapeChange: (BuildShapeClipboard) -> Unit,
    activeTransformClipboard: BuildTransformClipboard,
    onTransformClipboardChange: (BuildTransformClipboard) -> Unit,
    defaultCreationPermissions: DefaultCreationPermissions = state.defaultCreationPermissions,
    onUpdateDefaultCreationPermissions: ((DefaultCreationPermissions) -> DefaultCreationPermissions) -> Unit = { transform ->
        state.updateDefaultCreationPermissions(transform(state.defaultCreationPermissions))
    },
    onFocusCamera: (Vec3, Float) -> Unit,
    onShowLinearArray: () -> Unit,
    onShowColladaExportDialog: () -> Unit,
    openQueueOutboxDialog: () -> Unit,
    onOpenFloorplanEditor: () -> Unit = {},
    onRequestOpenPfs: (Boolean) -> Unit,
    onRequestSavePfs: () -> Unit,
    onRequestRecoverPfs: (Boolean) -> Unit,
    onOpenAssetPicker: (Int, String, Long, Int, OfflineAssetPickerSlot) -> Unit,
    onStartFaceDropper: () -> Unit,
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit = {},
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit = {},
    onEditScript: (SimObject, TaskInventoryItem) -> Unit = { _, _ -> },
    onViewNotecard: (SimObject, TaskInventoryItem) -> Unit = { _, _ -> },
    resolveSubObjectMeshForPrim: (SimObject) -> Pair<PrimMesh?, Boolean> = { null to false },
) {
    val density = LocalLinkpointLook.current.densityTokens
    val resources = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val runGuardedAction = objectEditGuard.runGuardedAction
    val setStatus: (String, Boolean) -> Unit = { msg, isError ->
        onStatusBannerChange(BuildStudioStatus(message = msg, isError = isError))
    }

    Column(
        modifier = modifier
            .then(if (ownVerticalScroll) Modifier.verticalScroll(inspectorScrollState) else Modifier)
            .testTag("offline_build_inspector_pane"),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        OfflineBuildStudioHeaderCard(
            state = state,
            hasUnsavedChanges = hasUnsavedChanges,
            showRecoverAction = showRecoverAction,
            prims = prims,
            undoRedoUi = undoRedoUi,
            snack = snack,
            outboxStore = outboxStore,
            normalizedAccountScope = normalizedAccountScope,
            hasSelectedAccount = hasSelectedAccount,
            isProjectBusy = isProjectBusy,
            isExportingCollada = isExportingCollada,
            createPreset = createPreset,
            onCreatePresetChange = onCreatePresetChange,
            showWeightBreakdown = showWeightBreakdown,
            onShowWeightBreakdownChange = onShowWeightBreakdownChange,
            showBudgetControls = showBudgetControls,
            onShowBudgetControlsChange = onShowBudgetControlsChange,
            customBudgetInput = customBudgetInput,
            onCustomBudgetInputChange = onCustomBudgetInputChange,
            onStatusBannerChange = onStatusBannerChange,
            onFocusCamera = onFocusCamera,
            onShowLinearArray = onShowLinearArray,
            onShowColladaExportDialog = onShowColladaExportDialog,
            openQueueOutboxDialog = openQueueOutboxDialog,
            onRequestOpenPfs = onRequestOpenPfs,
            onRequestSavePfs = onRequestSavePfs,
            onRequestRecoverPfs = onRequestRecoverPfs,
            runGuardedAction = runGuardedAction,
            resources = resources,
            scope = scope,
        )

        statusBanner?.let { banner ->
            ThemedInlineStatusBanner(
                message = banner.message,
                tone = if (banner.isError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_status_banner"),
            )
        }

        OfflineBuildStudioOutlinerSection(
            state = state,
            backend = backend,
            prims = prims,
            runGuardedAction = runGuardedAction,
            onFocusCamera = onFocusCamera,
            onStatusBannerChange = onStatusBannerChange,
            resources = resources,
        )

        OfflineBuildStudioEditLinkedBarHost(
            state = state,
            selectedPrim = selectedPrim,
            runGuardedAction = runGuardedAction,
        )

        OfflineBuildStudioSubTabBar(
            activeTab = activeTab,
            onActiveTabChange = onActiveTabChange,
            runGuardedAction = runGuardedAction,
        )

        ThemedHorizontalDivider()

        OfflineBuildStudioActiveTabSection(
            state = state,
            backend = backend,
            propsMap = propsMap,
            selectedPrim = selectedPrim,
            selectedInspectInfo = selectedInspectInfo,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
            objectEditGuard = objectEditGuard,
            promotedRoots = promotedRoots,
            anchorRootId = anchorRootId,
            assetDisplayNames = assetDisplayNames,
            offlineMaterialEnv = offlineMaterialEnv,
            swatchSession = swatchSession,
            hasSelectedAccount = hasSelectedAccount,
            isProjectBusy = isProjectBusy,
            activeTab = activeTab,
            onActiveTabChange = onActiveTabChange,
            onStatusBannerChange = onStatusBannerChange,
            setStatus = setStatus,
            copiedFace = copiedFace,
            onCopiedFaceChange = onCopiedFaceChange,
            copiedShape = copiedShape,
            onCopiedShapeChange = onCopiedShapeChange,
            activeTransformClipboard = activeTransformClipboard,
            onTransformClipboardChange = onTransformClipboardChange,
            defaultCreationPermissions = defaultCreationPermissions,
            onUpdateDefaultCreationPermissions = onUpdateDefaultCreationPermissions,
            openQueueOutboxDialog = openQueueOutboxDialog,
            onOpenFloorplanEditor = onOpenFloorplanEditor,
            onOpenAssetPicker = onOpenAssetPicker,
            onStartFaceDropper = onStartFaceDropper,
            onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
            onUpdateParticlePreview = onUpdateParticlePreview,
            onEditScript = onEditScript,
            onViewNotecard = onViewNotecard,
            resolveSubObjectMeshForPrim = resolveSubObjectMeshForPrim,
            resources = resources,
        )
    }
}

@Composable
private fun OfflineBuildStudioHeaderCard(
    state: OfflineBuildStudioState,
    hasUnsavedChanges: Boolean,
    showRecoverAction: Boolean,
    prims: List<SimObject>,
    undoRedoUi: OfflineBuildUndoRedoUiState,
    snack: SnackbarHostState,
    outboxStore: OfflineOutboxStore?,
    normalizedAccountScope: String?,
    hasSelectedAccount: Boolean,
    isProjectBusy: Boolean,
    isExportingCollada: Boolean,
    createPreset: OfflinePrimShapePreset,
    onCreatePresetChange: (OfflinePrimShapePreset) -> Unit,
    showWeightBreakdown: Boolean,
    onShowWeightBreakdownChange: (Boolean) -> Unit,
    showBudgetControls: Boolean,
    onShowBudgetControlsChange: (Boolean) -> Unit,
    customBudgetInput: String,
    onCustomBudgetInputChange: (String) -> Unit,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    onFocusCamera: (Vec3, Float) -> Unit,
    onShowLinearArray: () -> Unit,
    onShowColladaExportDialog: () -> Unit,
    openQueueOutboxDialog: () -> Unit,
    onRequestOpenPfs: (Boolean) -> Unit,
    onRequestSavePfs: () -> Unit,
    onRequestRecoverPfs: (Boolean) -> Unit,
    runGuardedAction: (() -> Unit) -> Unit,
    resources: Resources,
    scope: CoroutineScope,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.BuildTools,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        val pack = LocalLinkpointLayout.current
                        val rawTitle = stringResource(BuildStudioR.string.offline_build_studio_title)
                        val titleStyle = resolveHeadStyleTitleTypography(pack, MaterialTheme.typography)
                        val formattedTitle = resolveHeadStyleTitleCasing(pack).format(rawTitle)
                        Text(
                            text = formattedTitle,
                            style = titleStyle,
                            fontWeight = titleStyle.fontWeight ?: FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.linkpointHeaderTitleSemantics(
                                rawTitle = rawTitle,
                                formattedTitle = formattedTitle,
                            ),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.offline_build_studio_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedUndoRedoHeaderActions(
                    canUndo = undoRedoUi.canUndo,
                    canRedo = undoRedoUi.canRedo,
                    onUndo = {
                        runGuardedAction {
                            snack.currentSnackbarData?.dismiss()
                            val entry = state.undo()
                            if (entry != null) {
                                onStatusBannerChange(
                                    BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = false),
                                        isError = false,
                                    ),
                                )
                            }
                        }
                    },
                    onRedo = {
                        runGuardedAction {
                            snack.currentSnackbarData?.dismiss()
                            val entry = state.redo()
                            if (entry != null) {
                                onStatusBannerChange(
                                    BuildStudioStatus(
                                        message = formatOfflineHistoryStatus(resources, entry, isRedo = true),
                                        isError = false,
                                    ),
                                )
                            }
                        }
                    },
                    undoTestTag = "offline_build_undo_button",
                    redoTestTag = "offline_build_redo_button",
                    undoContentDescription = undoRedoUi.undoContentDesc,
                    redoContentDescription = undoRedoUi.redoContentDesc,
                )
            }

            if (LocalLinkpointLayout.current.look.head == HeadStyle.RULE) {
                ArtDecoRuleHeaderDivider(
                    modifier = Modifier.testTag("offline_build_studio_art_deco_divider"),
                )
            }

            Text(
                text = viewerPluralStringResource(
                    "offline_build_studio_prim_count",
                    "%1\$d prim · %2\$d selected",
                    "%1\$d prims · %2\$d selected",
                    prims.size,
                    prims.size,
                    state.selectedLocalIds.size,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.primary,
                modifier = Modifier.testTag("offline_build_prim_count"),
            )

            OfflineBuildStudioAdvisoryLiSection(
                state = state,
                showWeightBreakdown = showWeightBreakdown,
                onShowWeightBreakdownChange = onShowWeightBreakdownChange,
                showBudgetControls = showBudgetControls,
                onShowBudgetControlsChange = onShowBudgetControlsChange,
                customBudgetInput = customBudgetInput,
                onCustomBudgetInputChange = onCustomBudgetInputChange,
            )

            OfflineBuildStudioLifecycleToolbar(
                state = state,
                prims = prims,
                isExportingCollada = isExportingCollada,
                createPreset = createPreset,
                onCreatePresetChange = onCreatePresetChange,
                onFocusCamera = onFocusCamera,
                onStatusBannerChange = onStatusBannerChange,
                onShowLinearArray = onShowLinearArray,
                onShowColladaExportDialog = onShowColladaExportDialog,
                runGuardedAction = runGuardedAction,
            )

            ThemedHorizontalDivider()

            OfflineBuildStudioProjectToolbar(
                state = state,
                prims = prims,
                hasUnsavedChanges = hasUnsavedChanges,
                showRecoverAction = showRecoverAction,
                outboxStore = outboxStore,
                normalizedAccountScope = normalizedAccountScope,
                hasSelectedAccount = hasSelectedAccount,
                isProjectBusy = isProjectBusy,
                isExportingCollada = isExportingCollada,
                openQueueOutboxDialog = openQueueOutboxDialog,
                onRequestOpenPfs = onRequestOpenPfs,
                onRequestSavePfs = onRequestSavePfs,
                onRequestRecoverPfs = onRequestRecoverPfs,
            )

            ThemedHorizontalDivider()

            OfflineBuildStudioDeleteRow(
                state = state,
                snack = snack,
                onStatusBannerChange = onStatusBannerChange,
                runGuardedAction = runGuardedAction,
                resources = resources,
                scope = scope,
            )
        }
    }
}

@Composable
private fun OfflineBuildStudioAdvisoryLiSection(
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
private fun OfflineBuildStudioLifecycleToolbar(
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
private fun OfflineBuildStudioProjectToolbar(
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
private fun OfflineBuildStudioDeleteRow(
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
private fun OfflineBuildStudioOutlinerSection(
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

@Composable
private fun OfflineBuildStudioSubTabBar(
    activeTab: BuildStudioTab,
    onActiveTabChange: (BuildStudioTab) -> Unit,
    runGuardedAction: (() -> Unit) -> Unit,
) {
    ThemedSegmentedSelector(
        options = BuildStudioTab.entries.map { tab ->
            val tabLabel = when (tab) {
                BuildStudioTab.CREATE -> stringResource(BuildStudioR.string.world_build_studio_tab_create)
                BuildStudioTab.OBJECT -> stringResource(BuildStudioR.string.world_build_studio_tab_object)
                BuildStudioTab.PERMISSIONS -> stringResource(BuildStudioR.string.world_build_studio_tab_perms)
                BuildStudioTab.SHAPE -> stringResource(BuildStudioR.string.world_build_studio_tab_shape)
                BuildStudioTab.TEXTURE -> viewerStringResource("world_build_studio_tab_texture", "Texture")
                BuildStudioTab.CONTENTS -> viewerStringResource("world_build_studio_tab_contents", "Contents")
                BuildStudioTab.FEATURES -> stringResource(BuildStudioR.string.world_build_studio_tab_features)
                BuildStudioTab.PARTICLES -> stringResource(BuildStudioR.string.world_build_studio_tab_particles)
                BuildStudioTab.ALIGN -> stringResource(BuildStudioR.string.world_build_studio_tab_align)
                BuildStudioTab.ARRAY -> stringResource(BuildStudioR.string.world_build_studio_tab_array)
            }
            ThemedSegmentedOption(
                value = tab,
                label = tabLabel,
                testTag = "offline_build_tab_${tab.name.lowercase()}",
            )
        },
        selectedValue = activeTab,
        onSelect = { tab -> if (tab != activeTab) runGuardedAction { onActiveTabChange(tab) } },
        scrollable = true,
        compact = true,
        rowTestTag = "offline_build_subtabs",
    )
}

@Composable
private fun OfflineBuildStudioActiveTabSection(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    propsMap: Map<UUID, ObjectInspectInfo>,
    selectedPrim: SimObject?,
    selectedInspectInfo: ObjectInspectInfo?,
    posSizeDecimals: Int,
    rotDecimals: Int,
    objectEditGuard: OfflineBuildStudioObjectEditGuard,
    promotedRoots: List<SimObject>,
    anchorRootId: Long?,
    assetDisplayNames: Map<UUID, String>,
    offlineMaterialEnv: BuildMaterialEnvironment.Offline,
    swatchSession: BuildStudioMaterialSwatchSession,
    hasSelectedAccount: Boolean,
    isProjectBusy: Boolean,
    activeTab: BuildStudioTab,
    onActiveTabChange: (BuildStudioTab) -> Unit,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    setStatus: (String, Boolean) -> Unit,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    copiedShape: BuildShapeClipboard,
    onCopiedShapeChange: (BuildShapeClipboard) -> Unit,
    activeTransformClipboard: BuildTransformClipboard,
    onTransformClipboardChange: (BuildTransformClipboard) -> Unit,
    defaultCreationPermissions: DefaultCreationPermissions,
    onUpdateDefaultCreationPermissions: ((DefaultCreationPermissions) -> DefaultCreationPermissions) -> Unit,
    openQueueOutboxDialog: () -> Unit,
    onOpenFloorplanEditor: () -> Unit,
    onOpenAssetPicker: (Int, String, Long, Int, OfflineAssetPickerSlot) -> Unit,
    onStartFaceDropper: () -> Unit,
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit,
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit,
    onEditScript: (SimObject, TaskInventoryItem) -> Unit,
    onViewNotecard: (SimObject, TaskInventoryItem) -> Unit,
    resolveSubObjectMeshForPrim: (SimObject) -> Pair<PrimMesh?, Boolean>,
    resources: Resources,
) {
    val runGuardedAction = objectEditGuard.runGuardedAction
    val foliageSelection = remember { FoliageRezzerSelectionState() }
    when (activeTab) {
        BuildStudioTab.CREATE -> BuildStudioCreateTab(
            backend = backend,
            selectedObject = selectedPrim,
            rlvaAllowsRez = true,
            multiSelectEnabled = state.multiSelectEnabled,
            canLink = state.selectedLocalIds.size >= 2,
            effectiveSelectedIds = state.selectedLocalIds.toList(),
            rootLocalId = state.primarySelectedId,
            onToggleMultiSelect = { enabled -> state.toggleMultiSelect(enabled) },
            onClearMultiSelect = {
                state.primarySelectedId?.let { state.selectPrim(it) }
            },
            onLinkSelected = {
                val distinct = state.selectedLocalIds.distinct()
                if (distinct.size >= 2) {
                    state.selectPrim(distinct.last())
                }
            },
            onRequestDelete = {
                runGuardedAction {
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
                }
            },
            onOpenRezStudioPlan = openQueueOutboxDialog,
            onOpenFloorplanEditor = onOpenFloorplanEditor,
            canQueueOfflineBuild = !isProjectBusy && hasSelectedAccount,
            gridSettings = state.gridSettings,
            onUpdateGridSettings = { transform ->
                state.updateGridSettings(transform(state.gridSettings))
            },
            defaultCreationPermissions = defaultCreationPermissions,
            onUpdateDefaultCreationPermissions = onUpdateDefaultCreationPermissions,
            foliageSelection = foliageSelection,
            selectionModes = BuildStudioSelectionModes(
                boxSelectEnabled = state.boxSelectEnabled,
                onToggleBoxSelect = { enabled -> state.toggleBoxSelect(enabled) },
                copySelectionEnabled = state.copySelectionEnabled,
                copySelectionKeepTool = state.copySelectionKeepTool,
                copySelectionCenterCopy = state.copySelectionCenterCopy,
                copySelectionRotateCopy = state.copySelectionRotateCopy,
                onToggleCopySelection = { enabled -> state.toggleCopySelection(enabled) },
                onToggleCopySelectionKeepTool = { enabled -> state.toggleCopySelectionKeepTool(enabled) },
                onToggleCopySelectionCenterCopy = { enabled -> state.toggleCopySelectionCenterCopy(enabled) },
                onToggleCopySelectionRotateCopy = { enabled -> state.toggleCopySelectionRotateCopy(enabled) },
            ),
            onStatus = setStatus,
        )

        BuildStudioTab.OBJECT -> if (selectedPrim != null && objectEditGuard.transformFields != null) {
            val offlineExtendedFields = remember(selectedPrim.localId, state.revision) {
                createBuildStudioExtendedFields(
                    restoredSnapshot = null,
                    baselineObject = selectedPrim,
                    inspectInfo = selectedInspectInfo,
                )
            }
            BuildStudioObjectTab(
                backend = backend,
                selectedObject = selectedPrim,
                liveSelectedObject = selectedPrim,
                effectiveSelectedIds = state.selectedLocalIds.toList(),
                propsMap = propsMap,
                inspectInfo = selectedInspectInfo,
                gridSettings = state.gridSettings,
                posSizeDecimals = posSizeDecimals,
                rotDecimals = rotDecimals,
                isChildPrim = selectedPrim.parentId != 0L,
                isObjectLocked = state.isPrimLocked(selectedPrim.localId),
                transformFields = objectEditGuard.transformFields,
                extendedFields = offlineExtendedFields,
                onSelectTab = { tab -> if (tab != activeTab) runGuardedAction { onActiveTabChange(tab) } },
                onRecordEditTransition = { _, _, _ -> },
                onStatus = setStatus,
                host = null,
                onUpdateGridSettings = { transform ->
                    state.updateGridSettings(transform(state.gridSettings))
                },
                onBufferedMetadataDirtyChange = objectEditGuard.onBufferedMetadataDirtyChange,
                transformClipboard = activeTransformClipboard,
                onTransformClipboardChange = onTransformClipboardChange,
                resetRevision = objectEditGuard.discardRevision,
                selectedReferenceLocalId = state.referenceLocalId,
                onSelectReferenceLocalId = { state.selectReferenceLocalId(it) },
            )
        }

        BuildStudioTab.PERMISSIONS -> if (selectedPrim != null) {
            BuildStudioPermissionsTab(
                backend = backend,
                selectedObject = selectedPrim,
                inspectInfo = selectedInspectInfo,
                groups = emptyList(),
                knownNames = emptyMap(),
                onOpenGroupPicker = {},
                onOpenDeedConfirm = {},
                onStatus = setStatus,
            )
        }

        BuildStudioTab.SHAPE -> if (selectedPrim != null) {
            OfflineBuildStudioShapeTabSection(
                state = state,
                backend = backend,
                selectedPrim = selectedPrim,
                objectEditGuard = objectEditGuard,
                copiedShape = copiedShape,
                onCopiedShapeChange = onCopiedShapeChange,
                assetDisplayNames = assetDisplayNames,
                onOpenAssetPicker = onOpenAssetPicker,
                setStatus = setStatus,
                resolveSubObjectMeshForPrim = resolveSubObjectMeshForPrim,
                resources = resources,
            )
        }

        BuildStudioTab.TEXTURE -> if (selectedPrim != null) {
            val offlineExtendedFields = remember(selectedPrim.localId, state.revision) {
                createBuildStudioExtendedFields(
                    restoredSnapshot = null,
                    baselineObject = selectedPrim,
                    inspectInfo = selectedInspectInfo,
                )
            }
            BuildStudioTextureTab(
                backend = backend,
                swatchSession = swatchSession,
                selectedObject = selectedPrim,
                effectiveSelectedIds = state.selectedLocalIds.toList(),
                isTextureTabActive = activeTab == BuildStudioTab.TEXTURE,
                initialFaceIndex = state.selectedFaceIndex,
                onFaceIndexChange = { state.selectFace(it) },
                extendedFields = offlineExtendedFields,
                historyRevision = state.revision.toInt(),
                copiedFace = copiedFace,
                onCopiedFaceChange = { onCopiedFaceChange(it) },
                capabilities = emptyMap(),
                assetDisplayNames = assetDisplayNames,
                canModifyObject = !state.isPrimLocked(selectedPrim.localId),
                readOnlyMsg = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object."),
                onOpenAssetPicker = { assetType, title, _ ->
                    onOpenAssetPicker(
                        assetType,
                        title,
                        selectedPrim.localId,
                        state.selectedFaceIndex,
                        OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                    )
                },
                onOpenSlottedAssetPicker = { assetType, title, slot, _ ->
                    onOpenAssetPicker(
                        assetType,
                        title,
                        selectedPrim.localId,
                        state.selectedFaceIndex,
                        slot,
                    )
                },
                onRecordTextureEdit = { _, _ -> },
                onStartFaceDropper = { onStartFaceDropper() },
                onStatus = setStatus,
                onClose = {},
                materialEnv = offlineMaterialEnv,
                onSceneVersionRefresh = { state.notifySceneVersionChanged() },
                onBufferedEditsDirtyChange = objectEditGuard.onBufferedTextureDirtyChange,
                onBufferedMediaDirtyChange = objectEditGuard.onBufferedMediaDirtyChange,
                onGuardAction = runGuardedAction,
                resetRevision = objectEditGuard.discardRevision,
            )
        }

        BuildStudioTab.CONTENTS -> if (selectedPrim != null) {
            val offlineItems = state.taskInventoryFor(selectedPrim.localId)
            BuildStudioContentsTab(
                backend = backend,
                selectedObject = selectedPrim,
                inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                items = offlineItems,
                loadState = TaskInventoryLoadState.Loaded(offlineItems),
                scriptStatusMap = emptyMap(),
                onEditScript = { item -> onEditScript(selectedPrim, item) },
                onViewNotecard = { item -> onViewNotecard(selectedPrim, item) },
                onRequestDeleteItem = { item ->
                    val objId = selectedPrim.fullId ?: return@BuildStudioContentsTab
                    if (backend.removeTaskInventoryItem(selectedPrim.localId, objId, item.itemId) {
                            setStatus(it, true)
                        }
                    ) {
                        setStatus(
                            resources.getString(BuildStudioR.string.world_build_studio_status_removed_item, item.name),
                            false,
                        )
                    }
                },
                onStatus = setStatus,
            )
        }

        BuildStudioTab.FEATURES -> if (selectedPrim != null) {
            BuildStudioFeaturesTab(
                backend = backend,
                selectedObject = selectedPrim,
                inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                assetDisplayNames = assetDisplayNames,
                capabilities = emptyMap(),
                onOpenAssetPicker = { assetType, title, _ ->
                    onOpenAssetPicker(
                        assetType,
                        title,
                        selectedPrim.localId,
                        state.selectedFaceIndex,
                        OfflineAssetPickerSlot.LIGHT_PROJECTOR,
                    )
                },
                onStatus = setStatus,
            )
        }

        BuildStudioTab.PARTICLES -> if (selectedPrim != null) {
            BuildStudioParticlesTab(
                backend = backend,
                selectedObject = selectedPrim,
                inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                assetDisplayNames = assetDisplayNames,
                onOpenAssetPicker = { assetType, title, _ ->
                    onOpenAssetPicker(
                        assetType,
                        title,
                        selectedPrim.localId,
                        state.selectedFaceIndex,
                        OfflineAssetPickerSlot.PARTICLE_TEXTURE,
                    )
                },
                onUpdateParticlePreview = onUpdateParticlePreview,
                onStatus = setStatus,
            )
        }

        BuildStudioTab.ALIGN -> BuildStudioAlignTab(
            promotedRoots = promotedRoots,
            anchorRootId = anchorRootId,
            isConnected = backend.canMutate,
            onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                val descriptor = formatAlignAxisDescriptor(resources, mode, axis, edge)
                val outcome = backend.applyAlign(
                    selectedLocalIds = state.selectedLocalIds.toList(),
                    mode = mode,
                    axis = axis,
                    edge = edge,
                    anchorToLastRoot = anchorToRoot,
                    onError = { setStatus(it, true) },
                )
                onStatusBannerChange(
                    if (outcome.moves.isEmpty()) {
                        if (outcome.skippedLockedCount > 0 && outcome.eligibleLinksetCount == 0) {
                            BuildStudioStatus(
                                message = resources.getQuantityString(
                                    ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALL_LOCKED),
                                    outcome.skippedLockedCount,
                                    outcome.skippedLockedCount,
                                ),
                                isError = true,
                            )
                        } else if (outcome.skippedLockedCount > 0) {
                            BuildStudioStatus(
                                message = resources.getQuantityString(
                                    ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALREADY_ALIGNED_WITH_SKIPPED),
                                    outcome.skippedLockedCount,
                                    outcome.skippedLockedCount,
                                ),
                                isError = false,
                            )
                        } else {
                            BuildStudioStatus(
                                message = resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_ALIGN_ALREADY_ALIGNED)),
                                isError = false,
                            )
                        }
                    } else {
                        BuildStudioStatus(
                            message = formatAlignResultMessage(
                                resources = resources,
                                mode = mode,
                                movedCount = outcome.moves.size,
                                skippedCount = outcome.skippedLockedCount,
                                axisDescriptor = descriptor,
                            ),
                            isError = false,
                        )
                    },
                )
            },
        )

        BuildStudioTab.ARRAY -> OfflineBuildStudioArrayTabHost(
            backend = backend,
            selectedPrim = selectedPrim,
            onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
            onStatus = setStatus,
        )
    }
}

@Composable
private fun OfflineBuildStudioShapeTabSection(
    state: OfflineBuildStudioState,
    backend: OfflineSceneBuildBackend,
    selectedPrim: SimObject,
    objectEditGuard: OfflineBuildStudioObjectEditGuard,
    copiedShape: BuildShapeClipboard,
    onCopiedShapeChange: (BuildShapeClipboard) -> Unit,
    assetDisplayNames: Map<UUID, String>,
    onOpenAssetPicker: (Int, String, Long, Int, OfflineAssetPickerSlot) -> Unit,
    setStatus: (String, Boolean) -> Unit,
    resolveSubObjectMeshForPrim: (SimObject) -> Pair<PrimMesh?, Boolean>,
    resources: Resources,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val runGuardedAction = objectEditGuard.runGuardedAction
    var offlineShapeParams by remember(selectedPrim.localId, state.revision, objectEditGuard.discardRevision) {
        mutableStateOf(selectedPrim.params)
    }
    var offlineSculptInfo by remember(selectedPrim.localId, state.revision, objectEditGuard.discardRevision) {
        mutableStateOf(selectedPrim.sculpt)
    }
    val isPrimLocked = state.isPrimLocked(selectedPrim.localId)
    val existingEditableMesh = state.editableMeshFor(selectedPrim.localId)
    val isEditingThisPrim = state.subObjectEditLocalId == selectedPrim.localId && existingEditableMesh != null
    val (resolvedSubObjectMesh, isRiggedMesh) = remember(selectedPrim, state.revision) {
        resolveSubObjectMeshForPrim(selectedPrim)
    }
    val isRiggedBlocked = isRiggedMesh || selectedPrim.isAnimesh
    var showParametricConvertDialog by remember(selectedPrim.localId) { mutableStateOf(false) }

    val performConvertToEditableMesh: () -> Unit = {
        runGuardedAction {
            when (
                val result = state.convertToEditableMesh(
                    localId = selectedPrim.localId,
                    resolvedMesh = resolvedSubObjectMesh,
                    isRiggedMesh = isRiggedBlocked,
                )
            ) {
                is ConvertEditableMeshResult.Converted,
                is ConvertEditableMeshResult.AlreadyEditable,
                -> {
                    setStatus(
                        resources.getString(BuildStudioR.string.offline_build_sub_object_banner_converted),
                        false,
                    )
                }

                ConvertEditableMeshResult.Locked -> {
                    setStatus(
                        resources.getString(BuildStudioR.string.offline_build_sub_object_banner_locked),
                        true,
                    )
                }

                ConvertEditableMeshResult.RiggedUnsupported -> {
                    setStatus(
                        resources.getString(BuildStudioR.string.offline_build_sub_object_banner_rigged),
                        true,
                    )
                }

                is ConvertEditableMeshResult.UnsupportedGeometry -> {
                    val msg = result.reasonRes?.let(resources::getString)
                        ?: result.reason.ifBlank {
                            resources.getString(
                                ViewerResourceBridge.stringResByName(
                                    "offline_build_sub_object_unsupported_geometry",
                                    "Unsupported mesh geometry",
                                ),
                            )
                        }
                    setStatus(msg, true)
                }

                ConvertEditableMeshResult.MissingPrim -> Unit
            }
        }
    }

    if (showParametricConvertDialog) {
        ThemedDialog(
            title = stringResource(BuildStudioR.string.offline_build_sub_object_convert_dialog_title),
            onDismissRequest = { showParametricConvertDialog = false },
            dismissButton = {
                ThemedButton(
                    onClick = { showParametricConvertDialog = false },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_sub_object_convert_cancel_btn"),
                ) {
                    Text(viewerStringResource("action_cancel", "Cancel"))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showParametricConvertDialog = false
                        performConvertToEditableMesh()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_sub_object_convert_confirm_btn"),
                ) {
                    Text(stringResource(BuildStudioR.string.offline_build_sub_object_convert_confirm))
                }
            },
        ) {
            Text(
                text = stringResource(BuildStudioR.string.offline_build_sub_object_convert_dialog_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_sub_object_section"),
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.offline_build_sub_object_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            when {
                isPrimLocked -> {
                    ThemedInlineStatusBanner(
                        message = stringResource(BuildStudioR.string.offline_build_sub_object_banner_locked),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("offline_build_sub_object_locked_banner"),
                    )
                }

                isRiggedBlocked -> {
                    ThemedInlineStatusBanner(
                        message = stringResource(BuildStudioR.string.offline_build_sub_object_banner_rigged),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("offline_build_sub_object_rigged_banner"),
                    )
                }

                existingEditableMesh == null -> {
                    // ui-audio-modal-intentional: suppresses tap audio when opening conversion dialog while keeping tap audio on direct sculpt conversion
                    ThemedButton(
                        onClick = {
                            if (selectedPrim.sculpt == null) {
                                showParametricConvertDialog = true
                            } else {
                                performConvertToEditableMesh()
                            }
                        },
                        playInteractionSound = selectedPrim.sculpt != null,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_sub_object_convert_btn"),
                    ) {
                        Text(stringResource(BuildStudioR.string.offline_build_sub_object_convert_action))
                    }
                }

                else -> {
                    ThemedInlineStatusBanner(
                        message = stringResource(BuildStudioR.string.offline_build_sub_object_banner_converted),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("offline_build_sub_object_converted_banner"),
                    )
                    ThemedButton(
                        onClick = {
                            if (isEditingThisPrim) {
                                state.exitSubObjectEditMode()
                            } else {
                                val _ = state.enterSubObjectEditMode(selectedPrim.localId)
                            }
                        },
                        variant = if (isEditingThisPrim) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.TONAL
                        },
                        selected = isEditingThisPrim,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_sub_object_mode_toggle_btn"),
                    ) {
                        Text(
                            stringResource(
                                if (isEditingThisPrim) {
                                    BuildStudioR.string.offline_build_sub_object_edit_exit
                                } else {
                                    BuildStudioR.string.offline_build_sub_object_edit_enter
                                },
                            ),
                        )
                    }
                    if (isEditingThisPrim) {
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup()
                                .testTag("offline_build_sub_object_mode_row"),
                        ) {
                            val modeEntries = listOf(
                                Triple(
                                    SubObjectEditMode.VERTEX,
                                    ViewerResourceBridge.stringResByName("offline_build_sub_object_mode_vertex", "Vertex"),
                                    "offline_build_sub_object_mode_vertex",
                                ),
                                Triple(
                                    SubObjectEditMode.EDGE,
                                    ViewerResourceBridge.stringResByName("offline_build_sub_object_mode_edge", "Edge"),
                                    "offline_build_sub_object_mode_edge",
                                ),
                                Triple(
                                    SubObjectEditMode.TRIANGLE,
                                    ViewerResourceBridge.stringResByName("offline_build_sub_object_mode_triangle", "Triangle"),
                                    "offline_build_sub_object_mode_triangle",
                                ),
                            )
                            for ((mode, labelRes, tag) in modeEntries) {
                                ThemedChip(
                                    selected = state.subObjectEditMode == mode,
                                    onClick = { state.setSubObjectEditMode(mode) },
                                    label = { Text(stringResource(labelRes)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag(tag),
                                )
                            }
                        }
                        Text(
                            text = viewerStringResource(
                                "offline_build_sub_object_selection_summary",
                                "Selected: %1\$d · V:%2\$d E:%3\$d T:%4\$d",
                                state.selectedSubObjectIds.size,
                                existingEditableMesh.vertexCount,
                                existingEditableMesh.edgeCount,
                                existingEditableMesh.triangleCount,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = innerCs.onSurfaceVariant,
                            modifier = Modifier.testTag("offline_build_sub_object_selection_summary"),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.offline_build_sub_object_selection_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = innerCs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    BuildStudioShapeTab(
        backend = backend,
        selectedObject = selectedPrim,
        shapeParams = offlineShapeParams,
        onShapeParamsChange = { offlineShapeParams = it },
        sculptInfo = offlineSculptInfo,
        onSculptInfoChange = { offlineSculptInfo = it },
        shapeClipboard = copiedShape,
        onShapeClipboardChange = { onCopiedShapeChange(it) },
        canModifyObject = !isPrimLocked && existingEditableMesh == null,
        assetDisplayNames = assetDisplayNames,
        historyRevision = state.revision.toInt(),
        onOpenAssetPicker = { assetType, title, _ ->
            onOpenAssetPicker(
                assetType,
                title,
                selectedPrim.localId,
                state.selectedFaceIndex,
                OfflineAssetPickerSlot.SCULPT_MAP,
            )
        },
        onRecordShapeEdit = { _, _ -> objectEditGuard.onBufferedShapeDirtyChange(false) },
        onStatus = setStatus,
        onBufferedEditsDirtyChange = objectEditGuard.onBufferedShapeDirtyChange,
        resetRevision = objectEditGuard.discardRevision,
    )
}
