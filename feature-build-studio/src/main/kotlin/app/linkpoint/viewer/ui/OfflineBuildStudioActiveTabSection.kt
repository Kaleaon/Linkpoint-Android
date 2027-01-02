package app.linkpoint.viewer.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun OfflineBuildStudioActiveTabSection(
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
    sectionState: BuildStudioSectionState,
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
    onUpdateSitTargetGhostPreview: (app.linkpoint.core.scene.SitTargetGhostPreview?) -> Unit = {},
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit,
    onUpdateSoundRadiusPreview: (app.linkpoint.core.scene.SoundRadiusPreviewOverride?) -> Unit = {},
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
            sectionState = sectionState,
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
                sectionState = sectionState,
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
                sectionState = sectionState,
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
                sectionState = sectionState,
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
                sectionState = sectionState,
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
                sectionState = sectionState,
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
                sectionState = sectionState,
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

        BuildStudioTab.SOUND -> if (selectedPrim != null) {
            BuildStudioSoundTab(
                backend = backend,
                selectedObject = selectedPrim,
                inspectInfo = state.inspectInfoFor(selectedPrim.localId),
                assetDisplayNames = assetDisplayNames,
                onUpdateSoundRadiusPreview = onUpdateSoundRadiusPreview,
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
            sectionState = sectionState,
        )

        BuildStudioTab.ARRAY -> OfflineBuildStudioArrayTabHost(
            backend = backend,
            selectedPrim = selectedPrim,
            onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
            onStatus = setStatus,
        )

        BuildStudioTab.SIT_TARGET -> if (selectedPrim != null) {
            OfflineBuildStudioSitTargetTabHost(
                state = state,
                backend = backend,
                selectedPrim = selectedPrim,
                propsMap = propsMap,
                onUpdateSitTargetGhostPreview = onUpdateSitTargetGhostPreview,
                onStatus = setStatus,
            )
        }
    }
}
