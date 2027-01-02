package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.DragEvent
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import androidx.core.view.DragAndDropPermissionsCompat
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.InboundShareResult
import app.linkpoint.viewer.InboundShareStager
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.StagedShareImageBatchResult
import app.linkpoint.viewer.StagedShareImageResult
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext

/** Classification of supported external cross-app drag payloads. */
enum class ExternalDragKind {
    IMAGE,
    TEXT,
    URI_LIST,
}

/** Parsed outcome of an external `text/plain` or `text/uri-list` drop. */
sealed interface ExternalTextDropResult {
    data class Slurl(
        val slurl: String,
        val fullText: String,
    ) : ExternalTextDropResult

    data class PlainText(
        val text: String,
    ) : ExternalTextDropResult

    data object EmptyOrUnsupported : ExternalTextDropResult
}

/** Outcome of staging one or more external image URIs from an Android drop event. */
sealed interface ExternalImageStageOutcome {
    data class SingleReady(
        val filePath: String,
        val displayName: String,
        val byteSize: Long,
    ) : ExternalImageStageOutcome

    data class BatchReady(
        val batchDirPath: String,
        val items: List<PendingInboundUpload.StagedImageItem>,
        val truncatedCount: Int = 0,
        val oversizedCount: Int = 0,
    ) : ExternalImageStageOutcome

    data class TooLarge(
        val maxMb: Int = InboundShareParser.MAX_SHARED_IMAGE_MB,
    ) : ExternalImageStageOutcome

    data class InvalidUri(
        val reason: String,
    ) : ExternalImageStageOutcome

    data object Unreadable : ExternalImageStageOutcome
}

/**
 * Shared coordinator for cross-app Android drag-and-drop onto the 3D viewport and Chat.
 *
 * Enforces:
 * - MIME filtering (`application/vnd.linkpoint.inventory-item`, image MIME types, `text/plain`, `text/uri-list`)
 * - Strictly synchronous `ActivityCompat.requestDragAndDropPermissions` during `onDrop` only
 * - Guaranteed `DragAndDropPermissionsCompat.release()` in a `finally` block around `InboundShareStager` reads
 * - `InboundShareParser` 20 MB per-file and 10-item batch limits plus own-package URI rejection
 */
object ExternalDragCoordinator {

    const val MIME_TYPE_TEXT_PLAIN: String = "text/plain"
    const val MIME_TYPE_TEXT_URI_LIST: String = "text/uri-list"

    /**
     * Pure JVM-testable MIME classifier for external drags.
     * Returns `null` for internal inventory drags (which must stay on [InventoryDragPayload] routing)
     * and for unsupported MIME types (such as audio, video, or 3D mesh files).
     */
    fun classifyMimeTypes(mimeTypes: Set<String>): ExternalDragKind? {
        if (mimeTypes.isEmpty()) return null
        val normalized = mimeTypes.mapTo(HashSet(mimeTypes.size)) { it.trim().lowercase(Locale.US) }
        if (InventoryDragPayload.MIME_TYPE_INVENTORY_ITEM.lowercase(Locale.US) in normalized) {
            return null
        }
        if (normalized.any { it.startsWith("image/") }) {
            return ExternalDragKind.IMAGE
        }
        if (MIME_TYPE_TEXT_URI_LIST in normalized) {
            return ExternalDragKind.URI_LIST
        }
        if (MIME_TYPE_TEXT_PLAIN in normalized) {
            return ExternalDragKind.TEXT
        }
        return null
    }

    /**
     * Predicate for Compose `.dragAndDropTarget(shouldStartDragAndDrop = ...)` accepting both
     * internal Linkpoint inventory drags and supported external cross-app drags.
     */
    fun hasSupportedDragMimeType(event: DragAndDropEvent): Boolean {
        val mimes = event.mimeTypes()
        return InventoryDragPayload.MIME_TYPE_INVENTORY_ITEM in mimes || classifyMimeTypes(mimes) != null
    }

    /** Unwraps a [Context] chain to locate the hosting [Activity] for `requestDragAndDropPermissions`. */
    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }

    /**
     * Requests temporary OS URI read permissions synchronously during `onDrop`.
     * Must NEVER be called during `onEntered` or `onMoved`.
     */
    fun requestDropPermissions(
        context: Context,
        dragEvent: DragEvent,
    ): DragAndDropPermissionsCompat? {
        val activity = findActivity(context) ?: return null
        return runCatching {
            ActivityCompat.requestDragAndDropPermissions(activity, dragEvent)
        }.getOrNull()
    }

    /** Extracts raw URI strings from [clipData] synchronously during `onDrop`. */
    fun extractImageUriStrings(clipData: ClipData?): List<String> {
        if (clipData == null || clipData.itemCount <= 0) return emptyList()
        val uris = ArrayList<String>(clipData.itemCount)
        for (i in 0 until clipData.itemCount) {
            val uriString = clipData.getItemAt(i)?.uri?.toString()?.trim()
            if (!uriString.isNullOrEmpty()) {
                val _ = uris.add(uriString)
            }
        }
        return uris
    }

    /**
     * Extracts plain text or URI-list text from [clipData] synchronously during `onDrop` without
     * opening `content://` streams. For `text/uri-list` (RFC 2483), comment lines starting with
     * `#` are stripped.
     */
    fun extractTextPayload(
        clipData: ClipData?,
        isUriList: Boolean,
    ): String? {
        if (clipData == null || clipData.itemCount <= 0) return null
        val parts = ArrayList<String>(clipData.itemCount)
        for (i in 0 until clipData.itemCount) {
            val item = clipData.getItemAt(i) ?: continue
            val raw = item.text?.toString()
                ?: item.uri?.toString()
                ?: continue
            val cleaned = if (isUriList) {
                sanitizeUriListText(raw)
            } else {
                raw.trim()
            }
            if (cleaned.isNotEmpty()) {
                val _ = parts.add(cleaned)
            }
        }
        return parts.joinToString("\n").trim().takeIf { it.isNotEmpty() }
    }

    /** Strips RFC 2483 `#` comment lines and blank lines from a `text/uri-list` payload. */
    fun sanitizeUriListText(raw: String): String = raw
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .joinToString("\n")

    /** Pure JVM-testable validation of dropped external text or URI-list content via [InboundShareParser]. */
    fun parseExternalTextDrop(
        rawText: String?,
        isUriList: Boolean,
        ownPackageName: String? = null,
    ): ExternalTextDropResult {
        val candidate = rawText?.let { if (isUriList) sanitizeUriListText(it) else it.trim() }.orEmpty()
        if (candidate.isEmpty()) return ExternalTextDropResult.EmptyOrUnsupported
        val parsed = InboundShareParser.parseSend(
            mimeType = MIME_TYPE_TEXT_PLAIN,
            streamUriString = null,
            sharedText = candidate,
            ownPackageName = ownPackageName,
        )
        return when (parsed) {
            is InboundShareResult.SharedSlurl -> ExternalTextDropResult.Slurl(
                slurl = parsed.slurl,
                fullText = parsed.fullText,
            )

            is InboundShareResult.SharedText -> ExternalTextDropResult.PlainText(
                text = parsed.text,
            )

            else -> ExternalTextDropResult.EmptyOrUnsupported
        }
    }

    /** Pure JVM-testable validation of dropped external image URI strings via [InboundShareParser]. */
    fun parseExternalImageDrop(
        uriStrings: List<String?>,
        ownPackageName: String? = null,
    ): InboundShareResult {
        if (uriStrings.isEmpty()) {
            return InboundShareResult.InvalidUri(
                rawUri = null,
                reason = "Dropped image clip is missing a content URI.",
            )
        }
        return if (uriStrings.size == 1) {
            InboundShareParser.parseSend(
                mimeType = "image/*",
                streamUriString = uriStrings[0],
                sharedText = null,
                ownPackageName = ownPackageName,
            )
        } else {
            InboundShareParser.parseSendMultiple(
                mimeType = "image/*",
                streamUriStrings = uriStrings,
                maxBatchCount = InboundShareParser.MAX_SHARED_IMAGE_BATCH_COUNT,
                ownPackageName = ownPackageName,
            )
        }
    }

    /**
     * Stages validated external `content://` image URIs into internal cache on `Dispatchers.IO`,
     * releasing [releasePermissions] unconditionally in a `finally` block so Android temporary
     * drag-and-drop URI grants never leak.
     */
    suspend fun stageExternalImageDrop(
        context: Context,
        host: ViewerHost,
        uriStrings: List<String>,
        permissions: DragAndDropPermissionsCompat?,
    ): ExternalImageStageOutcome = stageExternalImageDropWithHooks(
        uriStrings = uriStrings,
        ownPackageName = context.applicationContext.packageName,
        releasePermissions = { permissions?.release() },
        stageSingle = { uriString ->
            val uri = runCatching { uriString.toUri() }.getOrNull()
                ?: return@stageExternalImageDropWithHooks StagedShareImageResult.Error("Invalid URI")
            withContext(Dispatchers.IO) {
                InboundShareStager.stageSharedUri(
                    context = context.applicationContext,
                    uri = uri,
                    maxBytes = InboundShareParser.MAX_SHARED_IMAGE_BYTES,
                )
            }
        },
        stageBatch = { validUriStrings ->
            val uris: List<Uri> = validUriStrings.mapNotNull { raw -> runCatching { raw.toUri() }.getOrNull() }
            val tierDefaults = DeviceTierDefaults.forTier(host.deviceTier)
            val activeUpload = host.pendingInboundUpload.value
            val keepFilePath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
            val keepDirPath = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
            withContext(Dispatchers.IO) {
                InboundShareStager.stageSharedUris(
                    context = context.applicationContext,
                    uris = uris,
                    maxBytes = InboundShareParser.MAX_SHARED_IMAGE_BYTES,
                    maxTotalBatchBytes = tierDefaults.inboundShareBatchMaxBytes,
                    keepFilePath = keepFilePath,
                    keepDirPath = keepDirPath,
                    checkCancelled = { coroutineContext.ensureActive() },
                )
            }
        },
        deleteBatchDir = { dirPath ->
            withContext(NonCancellable + Dispatchers.IO) {
                val _ = InboundShareStager.deleteBatchDirectory(dirPath)
            }
        },
    )

    /**
     * Testable core for [stageExternalImageDrop] that enforces [InboundShareParser] validation,
     * guarantees [releasePermissions] runs in `finally` on every exit path, and deletes partial
     * staged directories if staging is cancelled before handoff.
     */
    internal suspend fun stageExternalImageDropWithHooks(
        uriStrings: List<String>,
        ownPackageName: String?,
        releasePermissions: () -> Unit,
        stageSingle: suspend (String) -> StagedShareImageResult,
        stageBatch: suspend (List<String>) -> StagedShareImageBatchResult,
        deleteBatchDir: suspend (String) -> Unit = { path -> val _ = InboundShareStager.deleteBatchDirectory(path) },
    ): ExternalImageStageOutcome {
        var stagedBatchDirToClean: String? = null
        var stagedSingleFileToClean: File? = null
        var handedOff = false
        try {
            return when (val parsed = parseExternalImageDrop(uriStrings, ownPackageName)) {
                is InboundShareResult.SharedImage -> {
                    when (val staged = stageSingle(parsed.uriString)) {
                        is StagedShareImageResult.Ready -> {
                            stagedSingleFileToClean = staged.file
                            coroutineContext.ensureActive()
                            handedOff = true
                            ExternalImageStageOutcome.SingleReady(
                                filePath = staged.file.absolutePath,
                                displayName = staged.displayName,
                                byteSize = staged.byteSize,
                            )
                        }

                        is StagedShareImageResult.TooLarge -> ExternalImageStageOutcome.TooLarge()

                        is StagedShareImageResult.Error -> ExternalImageStageOutcome.Unreadable
                    }
                }

                is InboundShareResult.SharedImageBatch -> {
                    val batch = stageBatch(parsed.uriStrings)
                    stagedBatchDirToClean = batch.batchDir.absolutePath
                    coroutineContext.ensureActive()
                    if (batch.readyItems.isNotEmpty()) {
                        handedOff = true
                        ExternalImageStageOutcome.BatchReady(
                            batchDirPath = batch.batchDir.absolutePath,
                            items = batch.readyItems.map { item ->
                                PendingInboundUpload.StagedImageItem(
                                    filePath = item.file.absolutePath,
                                    displayName = item.displayName,
                                )
                            },
                            truncatedCount = parsed.truncatedCount,
                            oversizedCount = batch.oversizedCount,
                        )
                    } else if (batch.oversizedCount > 0) {
                        ExternalImageStageOutcome.TooLarge()
                    } else {
                        ExternalImageStageOutcome.Unreadable
                    }
                }

                is InboundShareResult.InvalidUri -> ExternalImageStageOutcome.InvalidUri(parsed.reason)

                else -> ExternalImageStageOutcome.Unreadable
            }
        } finally {
            val _ = runCatching { releasePermissions() }
            if (!handedOff) {
                stagedSingleFileToClean?.let { file ->
                    val _ = runCatching { file.delete() }
                }
                stagedBatchDirToClean?.let { dirPath ->
                    val _ = runCatching { deleteBatchDir(dirPath) }
                }
            }
        }
    }
}
