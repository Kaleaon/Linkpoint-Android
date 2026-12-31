package app.linkpoint.viewer.ui

import android.content.res.Resources
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.feature.buildstudio.R as BuildStudioR
fun executeBuildStudioAlign(
    backend: BuildMutationBackend,
    resources: Resources,
    effectiveSelectedIds: List<Long>,
    mode: AlignMode,
    axis: AlignAxis,
    edge: AlignEdge,
    anchorToRoot: Boolean,
    batchPositionHistory: BuildBatchPositionHistory,
    onReject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onBatchApplied: (Map<Long, Vec3>) -> Unit,
) {
    val axisDescriptor = formatAlignAxisDescriptor(resources, mode, axis, edge)
    val result = backend.applyAlign(
        selectedLocalIds = effectiveSelectedIds,
        mode = mode,
        axis = axis,
        edge = edge,
        anchorToLastRoot = anchorToRoot,
        label = axisDescriptor,
        onError = {
            onReject()
            onStatus(it, true)
        },
    ) ?: return
    if (result.moves.isEmpty()) {
        if (result.skippedLockedCount > 0 && result.eligibleLinksetCount == 0) {
            onReject()
            onStatus(
                resources.getQuantityString(
                    ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALL_LOCKED),
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                true,
            )
        } else if (result.skippedLockedCount > 0) {
            onStatus(
                resources.getQuantityString(
                    ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALREADY_ALIGNED_WITH_SKIPPED),
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                false,
            )
        } else {
            onStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_ALIGN_ALREADY_ALIGNED)), false)
        }
        return
    }
    val beforeMap = result.moves.associate { it.localId to it.previousPosition }
    val afterMap = result.moves.associate { it.localId to it.targetPosition }
    batchPositionHistory.record(
        BuildBatchPositionTransition(
            label = axisDescriptor,
            beforePositions = beforeMap,
            afterPositions = afterMap,
        ),
    )
    onBatchApplied(afterMap)
    val message = formatAlignResultMessage(
        resources = resources,
        mode = mode,
        movedCount = result.moves.size,
        skippedCount = result.skippedLockedCount,
        axisDescriptor = axisDescriptor,
    )
    onStatus(message, false)
}

fun replayBuildStudioBatchHistory(
    isRedo: Boolean,
    backend: BuildMutationBackend,
    resources: Resources,
    batchPositionHistory: BuildBatchPositionHistory,
    onReject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onApplied: (Map<Long, Vec3>) -> Unit,
) {
    if (!backend.canMutate) {
        onReject()
        onStatus(backend.disconnectedMessage, true)
        return
    }
    val transition = (if (isRedo) batchPositionHistory.redo() else batchPositionHistory.undo()) ?: return
    val targetPositions = if (isRedo) transition.afterPositions else transition.beforePositions
    val updates = targetPositions.map { (id, pos) ->
        BuildTransformUpdate(localId = id, position = pos)
    }
    if (backend.editObjectTransformsBatch(
            updates = updates,
            label = transition.label,
            onError = {
                onReject()
                onStatus(it, true)
            },
        )
    ) {
        onApplied(targetPositions)
        val pluralRes = if (isRedo) {
            ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_REDO_APPLIED)
        } else {
            ViewerResourceBridge.pluralRes(ViewerHostPluralKey.WORLD_BUILD_ALIGN_UNDO_APPLIED)
        }
        onStatus(resources.getQuantityString(pluralRes, updates.size, updates.size), false)
    } else {
        if (isRedo) {
            val _ = batchPositionHistory.undo()
        } else {
            val _ = batchPositionHistory.redo()
        }
    }
}

data class BuildUndoRedoUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val preferBatchUndo: Boolean,
    val preferBatchRedo: Boolean,
    val preferBatchCreationUndo: Boolean = false,
    val undoContentDesc: String,
    val redoContentDesc: String,
)

fun resolveBuildUndoRedoUiState(
    resources: Resources,
    activeTab: BuildStudioTab,
    hasSelectedObject: Boolean,
    canUndoBuild: Boolean,
    canRedoBuild: Boolean,
    canUndoBatch: Boolean,
    canRedoBatch: Boolean,
    lastEditWasBatch: Boolean,
    nextUndoKindLabel: String?,
    nextRedoKindLabel: String?,
    canUndoBatchCreation: Boolean = false,
): BuildUndoRedoUiState {
    val preferBatchCreationUndo = canUndoBatchCreation && (activeTab == BuildStudioTab.ARRAY || (!canUndoBatch && !canUndoBuild))
    val preferBatchUndo = !preferBatchCreationUndo && canUndoBatch && (activeTab == BuildStudioTab.ALIGN || lastEditWasBatch || !canUndoBuild)
    val preferBatchRedo = canRedoBatch && (activeTab == BuildStudioTab.ALIGN || lastEditWasBatch || !canRedoBuild)
    val alignLabel = resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_ALIGN_EDIT_KIND))
    val arrayLabel = resources.getString(BuildStudioR.string.world_build_studio_tab_array)
    val undoContentDesc = when {
        preferBatchCreationUndo -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_UNDO_KIND_CD), arrayLabel)
        preferBatchUndo -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_UNDO_KIND_CD), alignLabel)
        nextUndoKindLabel != null -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_UNDO_KIND_CD), nextUndoKindLabel)
        else -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_UNDO_ACTION))
    }
    val redoContentDesc = when {
        preferBatchRedo -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_REDO_KIND_CD), alignLabel)
        nextRedoKindLabel != null -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_REDO_KIND_CD), nextRedoKindLabel)
        else -> resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_REDO_ACTION))
    }
    return BuildUndoRedoUiState(
        canUndo = canUndoBatchCreation || canUndoBatch || (hasSelectedObject && canUndoBuild),
        canRedo = canRedoBatch || (hasSelectedObject && canRedoBuild),
        preferBatchUndo = preferBatchUndo,
        preferBatchRedo = preferBatchRedo,
        preferBatchCreationUndo = preferBatchCreationUndo,
        undoContentDesc = undoContentDesc,
        redoContentDesc = redoContentDesc,
    )
}
