package app.linkpoint.viewer.ui

import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import app.linkpoint.viewer.uistate.R as UiStateR
import android.content.Context
import android.content.res.Resources
import android.os.StatFs
import android.os.storage.StorageManager
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.PrimToColladaExporter
import java.io.File
import java.io.FileNotFoundException

data class OfflineBuildUndoRedoUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val undoContentDesc: String,
    val redoContentDesc: String,
)

fun resolveOfflineBuildUndoRedoUiState(
    resources: Resources,
    nextUndoEntry: OfflineSceneHistoryEntry?,
    nextRedoEntry: OfflineSceneHistoryEntry?,
): OfflineBuildUndoRedoUiState {
    val undoContentDesc = if (nextUndoEntry != null) {
        resources.getString(
            BuildStudioR.string.world_build_undo_kind_cd,
            resources.getString(nextUndoEntry.kind.labelRes),
        )
    } else {
        resources.getString(UiComponentsR.string.shell_undo_action)
    }
    val redoContentDesc = if (nextRedoEntry != null) {
        resources.getString(
            BuildStudioR.string.world_build_redo_kind_cd,
            resources.getString(nextRedoEntry.kind.labelRes),
        )
    } else {
        resources.getString(UiStateR.string.shell_redo_action)
    }
    return OfflineBuildUndoRedoUiState(
        canUndo = nextUndoEntry != null,
        canRedo = nextRedoEntry != null,
        undoContentDesc = undoContentDesc,
        redoContentDesc = redoContentDesc,
    )
}

fun formatOfflineHistoryStatus(
    resources: Resources,
    entry: OfflineSceneHistoryEntry,
    isRedo: Boolean,
): String {
    val kindLabel = resources.getString(entry.kind.labelRes)
    val count = entry.affectedPrimCount
    val pluralRes = if (isRedo) {
        BuildStudioR.plurals.offline_build_history_redo_applied
    } else {
        BuildStudioR.plurals.offline_build_history_undo_applied
    }
    return resources.getQuantityString(pluralRes, count, kindLabel, count)
}

fun formatOfflineColladaExportSuccess(
    resources: Resources,
    format: OfflineColladaExportFormat,
    summary: OfflineColladaExportSummary,
): String {
    val baseMessage = when (format) {
        OfflineColladaExportFormat.SINGLE_DAE -> resources.getQuantityString(
            BuildStudioR.plurals.offline_build_collada_exported_dae,
            summary.primCount,
            summary.primCount,
            summary.triangleCount,
        )

        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> resources.getQuantityString(
            BuildStudioR.plurals.offline_build_collada_exported_lod_zip,
            summary.primCount,
            summary.primCount,
            summary.fileCount,
        )
    }
    if (summary.warnings.isEmpty()) return baseMessage
    val warningSuffix = resources.getQuantityString(
        BuildStudioR.plurals.offline_build_collada_warnings_suffix,
        summary.warnings.size,
        summary.warnings.size,
    )
    val details = summary.warnings.filter { it.isNotBlank() }
    return if (details.isEmpty()) {
        baseMessage + warningSuffix
    } else {
        baseMessage + warningSuffix + "\n" + details.joinToString("\n")
    }
}

fun queryColladaExportAllocatableSpaceBytes(
    context: Context,
    dir: File,
): Long {
    var target: File? = dir
    while (target != null && !target.exists()) target = target.parentFile
    val resolved = target ?: context.cacheDir
    val androidReported = runCatching {
        val sm = context.getSystemService(StorageManager::class.java)
        if (sm != null) {
            sm.getAllocatableBytes(sm.getUuidForPath(resolved))
        } else {
            StatFs(resolved.absolutePath).availableBytes
        }
    }.getOrElse {
        runCatching { StatFs(resolved.absolutePath).availableBytes }.getOrDefault(0L)
    }
    return if (androidReported > 0L) androidReported else resolved.usableSpace.coerceAtLeast(0L)
}

fun formatOfflineColladaExportError(
    resources: Resources,
    error: Throwable,
): String = when (error) {
    is PrimToColladaExporter.FaceLimitExceededException -> resources.getString(
        BuildStudioR.string.offline_build_collada_face_limit_error,
        error.primName,
        error.faceCount,
        error.maxFaces,
    )

    is InsufficientColladaStorageException -> resources.getString(
        BuildStudioR.string.offline_build_collada_insufficient_storage_error,
        AssetCacheManager.formatBytes(error.requiredBytes),
        AssetCacheManager.formatBytes(error.availableBytes),
    )

    is FileNotFoundException -> resources.getString(
        BuildStudioR.string.offline_build_collada_export_failed,
        resources.getString(BuildStudioR.string.shell_saf_open_destination_failed),
    )

    else -> resources.getString(
        BuildStudioR.string.offline_build_collada_export_failed,
        resources.getString(BuildStudioR.string.shell_dest_unknown_error),
    )
}
