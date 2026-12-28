package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import android.os.StatFs
import android.os.storage.StorageManager
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.viewer.R
import java.io.File
import java.io.FileNotFoundException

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

internal fun formatOfflineHistoryStatus(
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

internal fun formatOfflineColladaExportSuccess(
    resources: Resources,
    format: OfflineColladaExportFormat,
    summary: OfflineColladaExportSummary,
): String {
    val baseMessage = when (format) {
        OfflineColladaExportFormat.SINGLE_DAE -> resources.getQuantityString(
            R.plurals.offline_build_collada_exported_dae,
            summary.primCount,
            summary.primCount,
            summary.triangleCount,
        )

        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> resources.getQuantityString(
            R.plurals.offline_build_collada_exported_lod_zip,
            summary.primCount,
            summary.primCount,
            summary.fileCount,
        )
    }
    if (summary.warnings.isEmpty()) return baseMessage
    val warningSuffix = resources.getQuantityString(
        R.plurals.offline_build_collada_warnings_suffix,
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

internal fun queryColladaExportAllocatableSpaceBytes(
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

internal fun formatOfflineColladaExportError(
    resources: Resources,
    error: Throwable,
): String = when (error) {
    is PrimToColladaExporter.FaceLimitExceededException -> resources.getString(
        R.string.offline_build_collada_face_limit_error,
        error.primName,
        error.faceCount,
        error.maxFaces,
    )

    is InsufficientColladaStorageException -> resources.getString(
        R.string.offline_build_collada_insufficient_storage_error,
        AssetCacheManager.formatBytes(error.requiredBytes),
        AssetCacheManager.formatBytes(error.availableBytes),
    )

    is FileNotFoundException -> resources.getString(
        R.string.offline_build_collada_export_failed,
        resources.getString(R.string.shell_saf_open_destination_failed),
    )

    else -> resources.getString(
        R.string.offline_build_collada_export_failed,
        resources.getString(R.string.shell_dest_unknown_error),
    )
}
