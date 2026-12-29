package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import android.os.StatFs
import android.os.storage.StorageManager
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.PrimToColladaExporter
import java.io.File
import java.io.FileNotFoundException
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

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
            ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_UNDO_KIND_CD),
            resources.getString(nextUndoEntry.kind.labelRes),
        )
    } else {
        resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_UNDO_ACTION))
    }
    val redoContentDesc = if (nextRedoEntry != null) {
        resources.getString(
            ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_REDO_KIND_CD),
            resources.getString(nextRedoEntry.kind.labelRes),
        )
    } else {
        resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_REDO_ACTION))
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
        ViewerResourceBridge.pluralResByName("offline_build_history_redo_applied", "Redid %1\$s (%2\$d prim)", "Redid %1\$s (%2\$d prims)")
    } else {
        ViewerResourceBridge.pluralResByName("offline_build_history_undo_applied", "Undid %1\$s (%2\$d prim)", "Undid %1\$s (%2\$d prims)")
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
            ViewerResourceBridge.pluralResByName("offline_build_collada_exported_dae", "Exported %1\$d prim to COLLADA (.dae) · tris: %2\$d", "Exported %1\$d prims to COLLADA (.dae) · tris: %2\$d"),
            summary.primCount,
            summary.primCount,
            summary.triangleCount,
        )

        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("offline_build_collada_exported_lod_zip", "Exported %1\$d prim to LOD + physics .zip · files: %2\$d", "Exported %1\$d prims to LOD + physics .zip · files: %2\$d"),
            summary.primCount,
            summary.primCount,
            summary.fileCount,
        )
    }
    if (summary.warnings.isEmpty()) return baseMessage
    val warningSuffix = resources.getQuantityString(
        ViewerResourceBridge.pluralResByName("offline_build_collada_warnings_suffix", "· %1\$d warning", "· %1\$d warnings"),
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
        ViewerResourceBridge.stringResByName("offline_build_collada_face_limit_error", "%1\$s exceeds the %3\$d-face limit (face count: %2\$d). Choose Split meshes or Remap excess to export."),
        error.primName,
        error.faceCount,
        error.maxFaces,
    )

    is InsufficientColladaStorageException -> resources.getString(
        ViewerResourceBridge.stringResByName("offline_build_collada_insufficient_storage_error", "Not enough free storage to export COLLADA (needs at least %1\$s free, %2\$s available). Free up device space or clear app caches and try again."),
        AssetCacheManager.formatBytes(error.requiredBytes),
        AssetCacheManager.formatBytes(error.availableBytes),
    )

    is FileNotFoundException -> resources.getString(
        ViewerResourceBridge.stringResByName("offline_build_collada_export_failed", "COLLADA export failed: %1\$s"),
        resources.getString(ViewerResourceBridge.stringResByName("shell_saf_open_destination_failed", "Unable to open destination file")),
    )

    else -> resources.getString(
        ViewerResourceBridge.stringResByName("offline_build_collada_export_failed", "COLLADA export failed: %1\$s"),
        resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DEST_UNKNOWN_ERROR)),
    )
}
