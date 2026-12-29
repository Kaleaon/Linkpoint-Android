package app.linkpoint.viewer.ui

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.compose.foundation.layout.size
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.StudioBuildManifestProvenance
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.data.OfflineOutboxStore
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * The offline-outbox build staging helpers and studio-plan zip sniffing, extracted verbatim from
 * RezStudioPlanWizardDialog.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
internal enum class OfflineOutboxBuildStagingFailureReason {
    INSUFFICIENT_FREE_SPACE,
    QUOTA_EXCEEDED,
    IO_ERROR,
}

internal class OfflineOutboxBuildStagingException(
    val reason: OfflineOutboxBuildStagingFailureReason,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

internal fun allocatableSpaceBytesForStaging(context: Context, dir: File): Long {
    var target: File? = dir
    while (target != null && !target.exists()) target = target.parentFile
    val resolved = target ?: context.filesDir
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

private fun defaultStagingFreeSpaceBytes(dir: File): Long {
    var target: File? = dir
    while (target != null && !target.exists()) target = target.parentFile
    return target?.usableSpace?.coerceAtLeast(0L) ?: 0L
}

private fun directoryTotalBytes(root: File): Long {
    if (!root.isDirectory) return 0L
    var total = 0L
    val stack = ArrayDeque<File>()
    stack.addLast(root)
    while (stack.isNotEmpty()) {
        val dir = stack.removeLast()
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                stack.addLast(child)
            } else if (child.isFile) {
                total += child.length().coerceAtLeast(0L)
            }
        }
    }
    return total
}

private class BoundedStagingOutputStream(
    private val delegate: OutputStream,
    private val existingBytes: Long,
    private val maxTotalBytes: Long,
    private val availableFreeBytes: Long,
    private val minFreeSpaceBytes: Long,
) : OutputStream() {
    var writtenBytes: Long = 0L
        private set

    override fun write(b: Int) {
        checkBudget(1L)
        delegate.write(b)
        writtenBytes += 1L
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        checkBudget(len.toLong())
        delegate.write(b, off, len)
        writtenBytes += len.toLong()
    }

    override fun flush() {
        delegate.flush()
    }

    override fun close() {
        delegate.close()
    }

    private fun checkBudget(nextChunkBytes: Long) {
        val projectedWritten = writtenBytes + nextChunkBytes
        if (maxTotalBytes > 0L && existingBytes + projectedWritten > maxTotalBytes) {
            throw OfflineOutboxBuildStagingException(
                reason = OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED,
                message = "Staged offline studio builds exceed tier quota ($maxTotalBytes bytes)",
            )
        }
        if (minFreeSpaceBytes > 0L && availableFreeBytes - projectedWritten < minFreeSpaceBytes) {
            throw OfflineOutboxBuildStagingException(
                reason = OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE,
                message = "Insufficient free disk space to stage offline studio build " +
                    "(available=$availableFreeBytes, minFree=$minFreeSpaceBytes)",
            )
        }
    }
}

internal fun prepareBoundedOfflineOutboxArchiveWriter(
    filesDir: File,
    project: PrimforgeProject,
    outboxStore: OfflineOutboxStore? = null,
    maxTotalBytes: Long = DeviceTierDefaults.STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
    minFreeSpaceBytes: Long = DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
    freeSpaceProvider: (File) -> Long = ::defaultStagingFreeSpaceBytes,
): (FileOutputStream) -> Unit {
    val outboxRoot = File(filesDir, "offline_outbox")
    val existingBytes = outboxStore?.totalStagedBuildBytesOnDisk() ?: directoryTotalBytes(outboxRoot)
    val availableBytes = freeSpaceProvider(outboxRoot).coerceAtLeast(0L)
    if (minFreeSpaceBytes > 0L && availableBytes < minFreeSpaceBytes) {
        throw OfflineOutboxBuildStagingException(
            reason = OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE,
            message = "Insufficient free disk space to stage offline studio build " +
                "(available=$availableBytes, required>=$minFreeSpaceBytes)",
        )
    }
    if (maxTotalBytes > 0L && existingBytes >= maxTotalBytes) {
        throw OfflineOutboxBuildStagingException(
            reason = OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED,
            message = "Staged offline studio builds already reached tier quota " +
                "(used=$existingBytes, limit=$maxTotalBytes)",
        )
    }
    return { out ->
        val bounded = BoundedStagingOutputStream(
            delegate = out,
            existingBytes = existingBytes,
            maxTotalBytes = maxTotalBytes,
            availableFreeBytes = availableBytes,
            minFreeSpaceBytes = minFreeSpaceBytes,
        )
        val _ = PrimforgeProjectCodec.write(project, bounded)
        bounded.flush()
    }
}

internal fun stageOfflineOutboxBuild(
    filesDir: File,
    accountScope: String,
    project: PrimforgeProject,
    enqueueId: String = UUID.randomUUID().toString(),
    outboxStore: OfflineOutboxStore? = null,
    maxTotalBytes: Long = DeviceTierDefaults.STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
    minFreeSpaceBytes: Long = DeviceTierDefaults.DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
    freeSpaceProvider: (File) -> Long = ::defaultStagingFreeSpaceBytes,
): File {
    val outboxRoot = File(filesDir, "offline_outbox")
    val writeBounded = prepareBoundedOfflineOutboxArchiveWriter(
        filesDir = filesDir,
        project = project,
        outboxStore = outboxStore,
        maxTotalBytes = maxTotalBytes,
        minFreeSpaceBytes = minFreeSpaceBytes,
        freeSpaceProvider = freeSpaceProvider,
    )
    return if (outboxStore != null) {
        outboxStore.stageStudioBuild(
            accountScope = accountScope,
            projectId = project.manifest.projectId,
            enqueueId = enqueueId,
            writeArchive = writeBounded,
        )
    } else {
        OfflineOutboxStore.stageStudioBuildInRoot(
            rootDir = outboxRoot,
            accountScope = accountScope,
            projectId = project.manifest.projectId,
            enqueueId = enqueueId,
            writeArchive = writeBounded,
        )
    }
}

internal data class StudioPlanQuoteRequestKey(
    val project: PrimforgeProject?,
    val provenance: StudioBuildManifestProvenance,
    val regionIdentity: String,
    val uploadLocalTextures: Boolean,
    val hasModifyMaterialParamsCapability: Boolean,
    val hasRenderMaterialsCapability: Boolean,
    val connectionState: ConnectionState,
    val unpromotedAssetCount: Int,
)

internal sealed interface StudioPlanOrOxpRead {
    data class Pfs(val project: PrimforgeProject) : StudioPlanOrOxpRead
    data class Oxp(val archive: OxpArchive, val displayName: String) : StudioPlanOrOxpRead
}

internal fun peekZipMagicHeader(stream: BufferedInputStream): ByteArray {
    stream.mark(4)
    val header = ByteArray(4)
    var offset = 0
    while (offset < header.size) {
        val read = stream.read(header, offset, header.size - offset)
        if (read < 0) break
        offset += read
    }
    stream.reset()
    return if (offset == header.size) header else header.copyOf(offset)
}

internal fun looksLikePfsZipStream(input: InputStream): Boolean {
    return runCatching {
        ZipInputStream(input).use { zis ->
            var scanned = 0
            while (scanned < 64) {
                val entry = zis.nextEntry ?: break
                scanned++
                val normalized = entry.name.trimStart('/').lowercase()
                if (normalized == "manifest.json" || normalized.endsWith("/manifest.json")) {
                    return@use true
                }
                zis.closeEntry()
            }
            false
        }
    }.getOrDefault(false)
}
