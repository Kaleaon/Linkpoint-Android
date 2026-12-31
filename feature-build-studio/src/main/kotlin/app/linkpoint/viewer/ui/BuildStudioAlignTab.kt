package app.linkpoint.viewer.ui

import android.content.res.Resources
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.uistate.R as UiStateR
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
                    BuildStudioR.plurals.world_build_align_all_locked,
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                true,
            )
        } else if (result.skippedLockedCount > 0) {
            onStatus(
                resources.getQuantityString(
                    BuildStudioR.plurals.world_build_align_already_aligned_with_skipped,
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                false,
            )
        } else {
            onStatus(resources.getString(BuildStudioR.string.world_build_align_already_aligned), false)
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
            BuildStudioR.plurals.world_build_align_redo_applied
        } else {
            BuildStudioR.plurals.world_build_align_undo_applied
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
    val alignLabel = resources.getString(UiStateR.string.world_build_align_edit_kind)
    val arrayLabel = resources.getString(BuildStudioR.string.world_build_studio_tab_array)
    val undoContentDesc = when {
        preferBatchCreationUndo -> resources.getString(BuildStudioR.string.world_build_undo_kind_cd, arrayLabel)
        preferBatchUndo -> resources.getString(BuildStudioR.string.world_build_undo_kind_cd, alignLabel)
        nextUndoKindLabel != null -> resources.getString(BuildStudioR.string.world_build_undo_kind_cd, nextUndoKindLabel)
        else -> resources.getString(UiComponentsR.string.shell_undo_action)
    }
    val redoContentDesc = when {
        preferBatchRedo -> resources.getString(BuildStudioR.string.world_build_redo_kind_cd, alignLabel)
        nextRedoKindLabel != null -> resources.getString(BuildStudioR.string.world_build_redo_kind_cd, nextRedoKindLabel)
        else -> resources.getString(UiStateR.string.shell_redo_action)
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
