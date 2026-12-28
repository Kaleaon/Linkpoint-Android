package app.linkpoint.viewer.data

import app.linkpoint.core.scene.StudioBuildConflictResolution
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal data class StagedBuildPaths(
    val scope: String,
    val buildsDir: File,
    val target: File,
    val temp: File,
)

internal data class StagingLease(
    val scope: String,
    val tempCanonicalPath: String?,
    val targetCanonicalPath: String?,
)

private val SAFE_STAGED_BUILD_SEGMENT_REGEX = Regex("[^A-Za-z0-9._-]")

internal fun resolveStagedBuildPaths(
    rootDir: File,
    accountScope: String,
    projectId: String,
    enqueueId: String,
): StagedBuildPaths {
    val scope = OfflineOutboxStore.sanitizeScope(accountScope)
    val buildsDir = File(File(rootDir, scope), OfflineOutboxStore.BUILDS_DIR_NAME)
    val safeProjectId = projectId
        .trim()
        .replace(SAFE_STAGED_BUILD_SEGMENT_REGEX, "_")
        .take(48)
        .ifBlank { "studio_build" }
    val safeEnqueueId = enqueueId
        .trim()
        .replace(SAFE_STAGED_BUILD_SEGMENT_REGEX, "_")
        .take(64)
        .ifBlank { UUID.randomUUID().toString() }
    val target = File(buildsDir, "${safeProjectId}_$safeEnqueueId.pfs")
    val temp = File(buildsDir, "${target.name}.tmp")
    return StagedBuildPaths(
        scope = scope,
        buildsDir = buildsDir,
        target = target,
        temp = temp,
    )
}

internal fun writeStagedArchiveFiles(
    buildsDir: File,
    target: File,
    temp: File,
    writeArchive: (FileOutputStream) -> Unit,
) {
    if (!buildsDir.exists() && !buildsDir.mkdirs() && !buildsDir.isDirectory) {
        throw IllegalStateException("Unable to create offline outbox builds directory '${buildsDir.absolutePath}'")
    }
    try {
        FileOutputStream(temp).use { out ->
            writeArchive(out)
            out.flush()
            out.fd.sync()
        }
        try {
            val _ = Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            val _ = Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    } catch (t: Throwable) {
        val _ = runCatching { temp.delete() }
        throw t
    }
}

internal fun stageStudioBuildInRootImpl(
    rootDir: File,
    accountScope: String,
    projectId: String,
    enqueueId: String,
    writeArchive: (FileOutputStream) -> Unit,
): File {
    val paths = resolveStagedBuildPaths(
        rootDir = rootDir,
        accountScope = accountScope,
        projectId = projectId,
        enqueueId = enqueueId,
    )
    writeStagedArchiveFiles(
        buildsDir = paths.buildsDir,
        target = paths.target,
        temp = paths.temp,
        writeArchive = writeArchive,
    )
    return paths.target
}

internal fun OfflineOutboxStore.stageStudioBuildImpl(
    accountScope: String,
    projectId: String,
    enqueueId: String,
    writeArchive: (FileOutputStream) -> Unit,
): File {
    val paths = resolveStagedBuildPaths(
        rootDir = stagingRootDir,
        accountScope = accountScope,
        projectId = projectId,
        enqueueId = enqueueId,
    )
    var succeeded = false
    val lease = registerStagingLease(scope = paths.scope, tempFile = paths.temp, targetFile = paths.target)
    try {
        writeStagedArchiveFiles(
            buildsDir = paths.buildsDir,
            target = paths.target,
            temp = paths.temp,
            writeArchive = writeArchive,
        )
        succeeded = true
        return paths.target
    } finally {
        if (!succeeded) {
            val _ = runCatching { paths.temp.delete() }
            val _ = runCatching { paths.target.delete() }
        }
        releaseStagingLease(lease = lease, pruneIfEmpty = !succeeded)
    }
}

internal fun OfflineOutboxStore.stageAndEnqueueStudioBuildImpl(
    accountScope: String,
    projectId: String,
    projectName: String,
    enqueueId: String,
    targetRegionName: String?,
    targetRegionHandle: Long?,
    targetParcelName: String?,
    uploadBundledAssets: Boolean,
    approvedUploadFeeLinden: Int?,
    conflictResolution: StudioBuildConflictResolution,
    manifestProvenanceToken: String?,
    allowInPlaceUpdates: Boolean,
    replaceExistingItemId: String?,
    writeArchive: (FileOutputStream) -> Unit,
): OfflineOutboxResult<OfflineOutboxItem> {
    val scope = OfflineOutboxStore.sanitizeScope(accountScope)
    val cleanProjectId = projectId.trim()
    if (scope.isEmpty() || cleanProjectId.isEmpty()) {
        return OfflineOutboxResult.Error(OfflineOutboxError.INVALID_TARGET)
    }
    val cleanName = projectName.trim().ifBlank { cleanProjectId }
    val paths = resolveStagedBuildPaths(
        rootDir = stagingRootDir,
        accountScope = scope,
        projectId = cleanProjectId,
        enqueueId = enqueueId,
    )
    val payload = OfflineOutboxPayload.DeferredStudioBuildSync(
        projectId = cleanProjectId,
        projectName = cleanName,
        pfsFilePath = paths.target.absolutePath,
        targetRegionName = targetRegionName?.trim()?.takeIf { it.isNotEmpty() },
        targetRegionHandle = targetRegionHandle?.takeIf { it != 0L },
        targetParcelName = targetParcelName?.trim()?.takeIf { it.isNotEmpty() },
        uploadBundledAssets = uploadBundledAssets,
        approvedUploadFeeLinden = approvedUploadFeeLinden?.coerceAtLeast(0),
        conflictResolution = conflictResolution,
        manifestProvenanceToken = manifestProvenanceToken?.trim()?.takeIf { it.isNotEmpty() },
        allowInPlaceUpdates = allowInPlaceUpdates,
    )
    var committed = false
    val lease = registerStagingLease(scope = scope, tempFile = paths.temp, targetFile = paths.target)
    val result: OfflineOutboxResult<OfflineOutboxItem>
    try {
        writeStagedArchiveFiles(
            buildsDir = paths.buildsDir,
            target = paths.target,
            temp = paths.temp,
            writeArchive = writeArchive,
        )
        result = enqueueItemForStaging(
            scope = scope,
            payload = payload,
            replaceExistingItemId = replaceExistingItemId?.trim()?.takeIf { it.isNotEmpty() },
        )
        if (result is OfflineOutboxResult.Ok) {
            committed = true
        }
    } finally {
        if (!committed) {
            val _ = runCatching { paths.temp.delete() }
            val _ = runCatching { paths.target.delete() }
        }
        releaseStagingLease(lease = lease, pruneIfEmpty = !committed)
    }
    if (result is OfflineOutboxResult.Ok) {
        enforceGlobalByteCapForStaging(protectedScope = scope, protectedItemId = result.value.id)
    }
    return result
}
