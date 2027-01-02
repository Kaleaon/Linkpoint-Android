package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveHeadStyleTitleCasing
import app.linkpoint.viewer.theme.resolveHeadStyleTitleTypography
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineScope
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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
    onUpdateSitTargetGhostPreview: (app.linkpoint.core.scene.SitTargetGhostPreview?) -> Unit = {},
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit = {},
    onUpdateSoundRadiusPreview: (app.linkpoint.core.scene.SoundRadiusPreviewOverride?) -> Unit = {},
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
            sectionState = sectionState,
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
            onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
            onUpdateParticlePreview = onUpdateParticlePreview,
            onUpdateSoundRadiusPreview = onUpdateSoundRadiusPreview,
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
                BuildStudioTab.SOUND -> stringResource(BuildStudioR.string.world_build_studio_tab_sound)
                BuildStudioTab.ALIGN -> stringResource(BuildStudioR.string.world_build_studio_tab_align)
                BuildStudioTab.ARRAY -> stringResource(BuildStudioR.string.world_build_studio_tab_array)
                BuildStudioTab.SIT_TARGET -> stringResource(BuildStudioR.string.world_build_studio_tab_sit_target)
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
internal fun OfflineBuildStudioShapeTabSection(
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
    sectionState: BuildStudioSectionState,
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
        sectionState = sectionState,
    )
}
