package app.linkpoint.viewer.ui

import android.content.res.Resources
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import java.util.UUID

internal fun executeBuildStudioAlign(
    session: ViewerSession,
    resources: Resources,
    effectiveSelectedIds: List<Long>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    activeGroupId: UUID?,
    mode: AlignMode,
    axis: AlignAxis,
    edge: AlignEdge,
    anchorToRoot: Boolean,
    disconnectedMsg: String,
    batchPositionHistory: BuildBatchPositionHistory,
    onReject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onBatchApplied: (Map<Long, Vec3>) -> Unit,
) {
    val result = PrimAlignSolver.solve(
        scene = session.scene,
        selectedLocalIds = effectiveSelectedIds,
        mode = mode,
        axis = axis,
        edge = edge,
        anchorToLastRoot = anchorToRoot,
        isMovable = { root ->
            val props = root.fullId?.let { propsMap[it] }
            val locked = ObjectPermissionsLogic.isObjectLocked(props?.ownerMask ?: 0L)
            val modifiable = ObjectPermissionsLogic.canModifyObject(
                props,
                session.selfId,
                activeGroupId,
            )
            !locked && modifiable
        },
    )
    if (result.moves.isEmpty()) {
        if (result.skippedLockedCount > 0 && result.eligibleLinksetCount == 0) {
            onReject()
            onStatus(
                resources.getQuantityString(
                    R.plurals.world_build_align_all_locked,
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                true,
            )
        } else if (result.skippedLockedCount > 0) {
            onStatus(
                resources.getQuantityString(
                    R.plurals.world_build_align_already_aligned_with_skipped,
                    result.skippedLockedCount,
                    result.skippedLockedCount,
                ),
                false,
            )
        } else {
            onStatus(resources.getString(R.string.world_build_align_already_aligned), false)
        }
        return
    }
    val updates = result.moves.map { move ->
        Messages.ObjectTransformUpdate(
            localId = move.localId,
            position = move.targetPosition,
        )
    }
    if (!runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = {
                onReject()
                onStatus(it, true)
            },
        ) {
            session.editObjectTransformsBatch(updates)
        }
    ) {
        return
    }
    val beforeMap = result.moves.associate { it.localId to it.previousPosition }
    val afterMap = result.moves.associate { it.localId to it.targetPosition }
    val axisDescriptor = formatAlignAxisDescriptor(resources, mode, axis, edge)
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

internal fun replayBuildStudioBatchHistory(
    isRedo: Boolean,
    isConnected: Boolean,
    session: ViewerSession,
    resources: Resources,
    disconnectedMsg: String,
    batchPositionHistory: BuildBatchPositionHistory,
    onReject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onApplied: (Map<Long, Vec3>) -> Unit,
) {
    if (!isConnected) {
        onReject()
        onStatus(disconnectedMsg, true)
        return
    }
    val transition = (if (isRedo) batchPositionHistory.redo() else batchPositionHistory.undo()) ?: return
    val targetPositions = if (isRedo) transition.afterPositions else transition.beforePositions
    val updates = targetPositions.map { (id, pos) ->
        Messages.ObjectTransformUpdate(localId = id, position = pos)
    }
    if (runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = {
                onReject()
                onStatus(it, true)
            },
        ) {
            session.editObjectTransformsBatch(updates)
        }
    ) {
        onApplied(targetPositions)
        val pluralRes = if (isRedo) {
            R.plurals.world_build_align_redo_applied
        } else {
            R.plurals.world_build_align_undo_applied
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

internal data class BuildUndoRedoUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val preferBatchUndo: Boolean,
    val preferBatchRedo: Boolean,
    val undoContentDesc: String,
    val redoContentDesc: String,
)

internal fun resolveBuildUndoRedoUiState(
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
): BuildUndoRedoUiState {
    val preferBatchUndo = canUndoBatch && (activeTab == BuildStudioTab.ALIGN || lastEditWasBatch || !canUndoBuild)
    val preferBatchRedo = canRedoBatch && (activeTab == BuildStudioTab.ALIGN || lastEditWasBatch || !canRedoBuild)
    val alignLabel = resources.getString(R.string.world_build_align_edit_kind)
    val undoContentDesc = when {
        preferBatchUndo -> resources.getString(R.string.world_build_undo_kind_cd, alignLabel)
        nextUndoKindLabel != null -> resources.getString(R.string.world_build_undo_kind_cd, nextUndoKindLabel)
        else -> resources.getString(R.string.shell_undo_action)
    }
    val redoContentDesc = when {
        preferBatchRedo -> resources.getString(R.string.world_build_redo_kind_cd, alignLabel)
        nextRedoKindLabel != null -> resources.getString(R.string.world_build_redo_kind_cd, nextRedoKindLabel)
        else -> resources.getString(R.string.shell_redo_action)
    }
    return BuildUndoRedoUiState(
        canUndo = canUndoBatch || (hasSelectedObject && canUndoBuild),
        canRedo = canRedoBatch || (hasSelectedObject && canRedoBuild),
        preferBatchUndo = preferBatchUndo,
        preferBatchRedo = preferBatchRedo,
        undoContentDesc = undoContentDesc,
        redoContentDesc = redoContentDesc,
    )
}
