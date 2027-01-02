package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Result of sequentially streaming, inspecting, and encoding a single URI for the bulk queue. */
data class BulkUriIngestionOutcome(
    val item: BulkUploadItem,
    val thumbnail: Bitmap?,
)

/**
 * Stream-inspect and encode a single [uri] for the multi-asset bulk queue using strict
 * [BoundedInputStream] / [AssetUploadLogic.readStreamBounded] caps. Unsupported, oversized,
 * 3D mesh, or invalid files return a [BulkUploadItemStatus.SKIPPED] item with a clear reason
 * so valid items in the batch are never blocked.
 */
suspend fun ingestBulkUriToItem(
    ctx: Context,
    audioTranscoder: AudioUploadTranscoder,
    bvhOptions: BvhEncodeOptions,
    itemId: Int,
    uri: Uri,
    preferredKind: UploadAssetKind? = null,
    overrideDisplayName: String? = null,
    stagedFilePath: String? = null,
    spoolPayload: ((itemId: Int, payloadBytes: ByteArray) -> BulkSpoolWriteResult)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    imageEncodeOptions: J2kEncodeOptions = J2kEncodeOptions(),
): BulkUriIngestionOutcome = withContext(Dispatchers.IO) {
    val metadata = queryPickedUriMetadata(
        contentResolver = ctx.contentResolver,
        uri = uri,
        overrideDisplayName = overrideDisplayName,
    )
    val resolvedName = metadata.displayName
    val defaultAssetName = resolvedName.substringBeforeLast('.').ifBlank { resolvedName }.take(63)
    val reportedSize = metadata.reportedSizeBytes

    fun skippedItem(reason: String, kind: UploadAssetKind? = null): BulkUriIngestionOutcome = buildBulkSkippedOutcome(
        itemId = itemId,
        sourceUri = uri.toString(),
        stagedFilePath = stagedFilePath,
        fileName = resolvedName,
        assetName = defaultAssetName,
        reason = reason,
        kind = kind,
    )

    fun buildReadyOutcome(
        kind: UploadAssetKind,
        inspection: AssetInspection,
        encodedPayload: ByteArray,
        thumbnail: Bitmap?,
    ): BulkUriIngestionOutcome = buildBulkReadyOutcome(
        ctx = ctx,
        itemId = itemId,
        sourceUri = uri.toString(),
        stagedFilePath = stagedFilePath,
        fileName = resolvedName,
        assetName = defaultAssetName,
        kind = kind,
        inspection = inspection,
        encodedPayload = encodedPayload,
        thumbnail = thumbnail,
        spoolPayload = spoolPayload,
    )

    var resolvedKindForError: UploadAssetKind? = preferredKind
    try {
        val headerBytes = ctx.contentResolver.openInputStream(uri)?.use { stream ->
            AssetUploadLogic.readHeaderBytes(stream, maxHeaderBytes = AssetUploadLogic.HEADER_SNIFF_MAX_BYTES)
        } ?: ByteArray(0)
        if (headerBytes.isEmpty()) {
            return@withContext skippedItem(ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")))
        }

        val detectedKind = if (preferredKind == UploadAssetKind.IMAGE) {
            UploadAssetKind.IMAGE
        } else {
            AssetUploadLogic.detectKindOrNull(resolvedName, headerBytes)
        }
        resolvedKindForError = detectedKind

        if (detectedKind == null) {
            return@withContext skippedItem(ctx.getString(FeatureWorldToolsR.string.upload_bulk_unsupported_format))
        }
        if (detectedKind == UploadAssetKind.MESH) {
            return@withContext skippedItem(
                reason = ctx.getString(FeatureWorldToolsR.string.upload_bulk_mesh_not_supported),
                kind = UploadAssetKind.MESH,
            )
        }

        val maxBytes = AssetUploadLogic.maxIngestionBytes(detectedKind, deviceTier)
        if (reportedSize != null && reportedSize > maxBytes) {
            return@withContext skippedItem(
                reason = AssetUploadLogic.formatTooLargeError(detectedKind, maxBytes),
                kind = detectedKind,
            )
        }

        when (detectedKind) {
            UploadAssetKind.IMAGE -> {
                val (info, preview) = decodeAndEncodeImageFromUri(
                    contentResolver = ctx.contentResolver,
                    uri = uri,
                    fileName = resolvedName,
                    headerBytes = headerBytes,
                    reportedByteSize = reportedSize,
                    maxBytes = maxBytes,
                    options = imageEncodeOptions,
                    emptyFileError = ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")),
                    openImageError = { name -> ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_open_image_file", "Could not open image file \\\"%1\$s\\\"."), name) },
                    decodeImageError = { name -> ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_decode_image_file", "Could not decode image file \\\"%1\$s\\\"."), name) },
                )
                val thumb = preview?.let { bmp ->
                    val maxThumbPx = 96
                    if (bmp.width > maxThumbPx || bmp.height > maxThumbPx) {
                        val scale = minOf(maxThumbPx.toFloat() / bmp.width, maxThumbPx.toFloat() / bmp.height)
                        val tw = (bmp.width * scale).toInt().coerceAtLeast(1)
                        val th = (bmp.height * scale).toInt().coerceAtLeast(1)
                        bmp.scale(tw, th).also {
                            if (it !== bmp && !bmp.isRecycled) bmp.recycle()
                        }
                    } else {
                        bmp
                    }
                }
                val encoded = info.encodedJ2cBytes
                if (encoded == null || encoded.isEmpty()) {
                    if (thumb != null && !thumb.isRecycled) thumb.recycle()
                    return@withContext skippedItem(
                        reason = ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_empty_payload", "Encoded payload is empty; re-select the asset file.")),
                        kind = UploadAssetKind.IMAGE,
                    )
                }
                buildReadyOutcome(
                    kind = UploadAssetKind.IMAGE,
                    inspection = info,
                    encodedPayload = encoded,
                    thumbnail = thumb,
                )
            }

            UploadAssetKind.SOUND -> {
                val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                } ?: BoundedReadResult.Empty
                val rawBytes = when (readResult) {
                    BoundedReadResult.Empty ->
                        return@withContext skippedItem(ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")), UploadAssetKind.SOUND)

                    is BoundedReadResult.TooLarge ->
                        return@withContext skippedItem(AssetUploadLogic.formatTooLargeError(UploadAssetKind.SOUND, readResult.maxBytes), UploadAssetKind.SOUND)

                    is BoundedReadResult.Success -> readResult.bytes
                }
                transcodeAndSpoolSoundBytes(
                    ctx = ctx,
                    audioTranscoder = audioTranscoder,
                    rawBytes = rawBytes,
                    fileName = resolvedName,
                    skippedItem = ::skippedItem,
                    buildReadyOutcome = { inspection, encoded ->
                        buildReadyOutcome(
                            kind = UploadAssetKind.SOUND,
                            inspection = inspection,
                            encodedPayload = encoded,
                            thumbnail = null,
                        )
                    },
                )
            }

            UploadAssetKind.ANIMATION -> {
                val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                } ?: BoundedReadResult.Empty
                val rawBytes = when (readResult) {
                    BoundedReadResult.Empty ->
                        return@withContext skippedItem(ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")), UploadAssetKind.ANIMATION)

                    is BoundedReadResult.TooLarge ->
                        return@withContext skippedItem(AssetUploadLogic.formatTooLargeError(UploadAssetKind.ANIMATION, readResult.maxBytes), UploadAssetKind.ANIMATION)

                    is BoundedReadResult.Success -> readResult.bytes
                }
                val info = withContext(Dispatchers.Default) {
                    AssetUploadLogic.inspectAnimation(rawBytes, resolvedName, bvhOptions)
                }
                val encoded = info.encodedAnimBytes
                val issueMsg = info.warningIssue?.formatLocalized(ctx) ?: info.warning
                if (encoded == null || encoded.isEmpty() || issueMsg != null) {
                    return@withContext skippedItem(
                        reason = issueMsg ?: ctx.getString(FeatureWorldToolsR.string.upload_bulk_unsupported_format),
                        kind = UploadAssetKind.ANIMATION,
                    )
                }
                buildReadyOutcome(
                    kind = UploadAssetKind.ANIMATION,
                    inspection = info,
                    encodedPayload = encoded,
                    thumbnail = null,
                )
            }

            UploadAssetKind.MATERIAL -> {
                val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                } ?: BoundedReadResult.Empty
                val rawBytes = when (readResult) {
                    BoundedReadResult.Empty ->
                        return@withContext skippedItem(ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")), UploadAssetKind.MATERIAL)

                    is BoundedReadResult.TooLarge ->
                        return@withContext skippedItem(AssetUploadLogic.formatTooLargeError(UploadAssetKind.MATERIAL, readResult.maxBytes), UploadAssetKind.MATERIAL)

                    is BoundedReadResult.Success -> readResult.bytes
                }
                val parsed = withContext(Dispatchers.Default) {
                    runCatching { AssetUploadLogic.inspectMaterial(rawBytes) }
                }
                parsed.fold(
                    onSuccess = { info ->
                        buildReadyOutcome(
                            kind = UploadAssetKind.MATERIAL,
                            inspection = info,
                            encodedPayload = rawBytes,
                            thumbnail = null,
                        )
                    },
                    onFailure = { err ->
                        skippedItem(
                            reason = err.toUserFacingError(ctx, ViewerResourceBridge.stringResByName("commerce_upload_error_invalid_material_json", "Invalid glTF PBR material JSON.")),
                            kind = UploadAssetKind.MATERIAL,
                        )
                    },
                )
            }

            UploadAssetKind.TEXT -> {
                val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                } ?: BoundedReadResult.Empty
                val rawBytes = when (readResult) {
                    BoundedReadResult.Empty ->
                        return@withContext skippedItem(ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")), UploadAssetKind.TEXT)

                    is BoundedReadResult.TooLarge ->
                        return@withContext skippedItem(AssetUploadLogic.formatTooLargeError(UploadAssetKind.TEXT, readResult.maxBytes), UploadAssetKind.TEXT)

                    is BoundedReadResult.Success -> readResult.bytes
                }
                val info = withContext(Dispatchers.Default) {
                    AssetUploadLogic.inspectText(rawBytes, resolvedName)
                }
                val payload = if (info.isScript) rawBytes else NotecardParser.ensureLindenNotecard(rawBytes)
                buildReadyOutcome(
                    kind = UploadAssetKind.TEXT,
                    inspection = info,
                    encodedPayload = payload,
                    thumbnail = null,
                )
            }

            UploadAssetKind.MESH -> skippedItem(ctx.getString(FeatureWorldToolsR.string.upload_bulk_mesh_not_supported), UploadAssetKind.MESH)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (tooLarge: AssetTooLargeStreamException) {
        val errKind = resolvedKindForError ?: UploadAssetKind.IMAGE
        skippedItem(AssetUploadLogic.formatTooLargeError(errKind, tooLarge.maxBytes), resolvedKindForError)
    } catch (err: Exception) {
        skippedItem(
            err.toUserFacingError(ctx, ViewerResourceBridge.stringResByName("commerce_upload_error_load_selected_asset", "Failed to load selected asset.")),
            resolvedKindForError,
        )
    }
}

/**
 * Inspect, transcode, and spool in-memory audio [rawBytes] (such as a Waveform Sound Studio
 * [app.linkpoint.core.audio.SplitSoundChunk]) directly into the bulk upload queue without staging
 * raw WAV files to disk. Enforces [AssetUploadLogic.maxIngestionBytes] and [spoolPayload] budgets.
 */
suspend fun ingestBulkSoundBytesToItem(
    ctx: Context,
    audioTranscoder: AudioUploadTranscoder,
    itemId: Int,
    rawBytes: ByteArray,
    fileName: String,
    sourceUri: String = "",
    stagedFilePath: String? = null,
    spoolPayload: ((itemId: Int, payloadBytes: ByteArray) -> BulkSpoolWriteResult)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): BulkUriIngestionOutcome = withContext(Dispatchers.IO) {
    val resolvedName = fileName.ifBlank { "asset_$itemId.wav" }
    val defaultAssetName = resolvedName.substringBeforeLast('.').ifBlank { resolvedName }.take(63)

    fun skippedItem(reason: String, kind: UploadAssetKind? = UploadAssetKind.SOUND): BulkUriIngestionOutcome = buildBulkSkippedOutcome(
        itemId = itemId,
        sourceUri = sourceUri,
        stagedFilePath = stagedFilePath,
        fileName = resolvedName,
        assetName = defaultAssetName,
        reason = reason,
        kind = kind,
    )

    if (rawBytes.isEmpty()) {
        return@withContext skippedItem(
            ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_selected_file_empty", "Selected file is empty or unreadable.")),
            UploadAssetKind.SOUND,
        )
    }

    val maxBytes = AssetUploadLogic.maxIngestionBytes(UploadAssetKind.SOUND, deviceTier)
    if (rawBytes.size.toLong() > maxBytes) {
        return@withContext skippedItem(
            AssetUploadLogic.formatTooLargeError(UploadAssetKind.SOUND, maxBytes),
            UploadAssetKind.SOUND,
        )
    }

    try {
        transcodeAndSpoolSoundBytes(
            ctx = ctx,
            audioTranscoder = audioTranscoder,
            rawBytes = rawBytes,
            fileName = resolvedName,
            skippedItem = ::skippedItem,
            buildReadyOutcome = { inspection, encoded ->
                buildBulkReadyOutcome(
                    ctx = ctx,
                    itemId = itemId,
                    sourceUri = sourceUri,
                    stagedFilePath = stagedFilePath,
                    fileName = resolvedName,
                    assetName = defaultAssetName,
                    kind = UploadAssetKind.SOUND,
                    inspection = inspection,
                    encodedPayload = encoded,
                    thumbnail = null,
                    spoolPayload = spoolPayload,
                )
            },
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        skippedItem(
            err.toUserFacingError(ctx, ViewerResourceBridge.stringResByName("commerce_upload_error_load_selected_asset", "Failed to load selected asset.")),
            UploadAssetKind.SOUND,
        )
    }
}

private suspend fun transcodeAndSpoolSoundBytes(
    ctx: Context,
    audioTranscoder: AudioUploadTranscoder,
    rawBytes: ByteArray,
    fileName: String,
    skippedItem: (reason: String, kind: UploadAssetKind?) -> BulkUriIngestionOutcome,
    buildReadyOutcome: (inspection: AssetInspection, encodedPayload: ByteArray) -> BulkUriIngestionOutcome,
): BulkUriIngestionOutcome {
    val outcome = transcodeAndInspectSound(ctx, audioTranscoder, rawBytes, fileName)
    val encoded = outcome.inspection.encodedVorbisBytes
    val issueMsg = outcome.parseError
        ?: outcome.inspection.warningIssue?.formatLocalized(ctx)
        ?: outcome.inspection.warning
    if (encoded == null || encoded.isEmpty() || issueMsg != null) {
        return skippedItem(
            issueMsg ?: ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_audio_transcode_failed", "Audio transcoding to Ogg Vorbis failed.")),
            UploadAssetKind.SOUND,
        )
    }
    return buildReadyOutcome(outcome.inspection, encoded)
}

private fun buildBulkSkippedOutcome(
    itemId: Int,
    sourceUri: String,
    stagedFilePath: String?,
    fileName: String,
    assetName: String,
    reason: String,
    kind: UploadAssetKind?,
): BulkUriIngestionOutcome = BulkUriIngestionOutcome(
    item = BulkUploadItem(
        id = itemId,
        sourceUri = sourceUri,
        stagedFilePath = stagedFilePath,
        fileName = fileName,
        assetName = assetName,
        kind = kind,
        status = BulkUploadItemStatus.SKIPPED,
        skipReason = reason,
    ),
    thumbnail = null,
)

private fun buildBulkReadyOutcome(
    ctx: Context,
    itemId: Int,
    sourceUri: String,
    stagedFilePath: String?,
    fileName: String,
    assetName: String,
    kind: UploadAssetKind,
    inspection: AssetInspection,
    encodedPayload: ByteArray,
    thumbnail: Bitmap?,
    spoolPayload: ((itemId: Int, payloadBytes: ByteArray) -> BulkSpoolWriteResult)?,
): BulkUriIngestionOutcome {
    if (spoolPayload == null) {
        return BulkUriIngestionOutcome(
            item = BulkUploadItem(
                id = itemId,
                sourceUri = sourceUri,
                stagedFilePath = stagedFilePath,
                encodedByteSize = encodedPayload.size.toLong(),
                fileName = fileName,
                assetName = assetName,
                kind = kind,
                status = BulkUploadItemStatus.READY,
                inspection = inspection,
                payloadBytes = encodedPayload,
            ),
            thumbnail = thumbnail,
        )
    }
    return when (val writeResult = spoolPayload(itemId, encodedPayload)) {
        is BulkSpoolWriteResult.Written -> BulkUriIngestionOutcome(
            item = BulkUploadItem(
                id = itemId,
                sourceUri = sourceUri,
                stagedFilePath = stagedFilePath,
                spooledPayloadPath = writeResult.file.absolutePath,
                encodedByteSize = writeResult.byteSize,
                fileName = fileName,
                assetName = assetName,
                kind = kind,
                status = BulkUploadItemStatus.READY,
                inspection = AssetUploadLogic.stripEncodedBytes(inspection),
                payloadBytes = null,
            ),
            thumbnail = thumbnail,
        )

        is BulkSpoolWriteResult.BudgetExceeded -> {
            if (thumbnail != null && !thumbnail.isRecycled) thumbnail.recycle()
            val limitLabel = AssetUploadLogic.formatByteSize(
                writeResult.maxSpoolBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
            buildBulkSkippedOutcome(
                itemId = itemId,
                sourceUri = sourceUri,
                stagedFilePath = stagedFilePath,
                fileName = fileName,
                assetName = assetName,
                reason = ctx.getString(FeatureWorldToolsR.string.upload_bulk_spool_budget_exceeded, limitLabel),
                kind = kind,
            )
        }

        is BulkSpoolWriteResult.LowFreeSpace -> {
            if (thumbnail != null && !thumbnail.isRecycled) thumbnail.recycle()
            buildBulkSkippedOutcome(
                itemId = itemId,
                sourceUri = sourceUri,
                stagedFilePath = stagedFilePath,
                fileName = fileName,
                assetName = assetName,
                reason = ctx.getString(FeatureWorldToolsR.string.upload_bulk_spool_low_storage),
                kind = kind,
            )
        }

        is BulkSpoolWriteResult.Error -> {
            if (thumbnail != null && !thumbnail.isRecycled) thumbnail.recycle()
            buildBulkSkippedOutcome(
                itemId = itemId,
                sourceUri = sourceUri,
                stagedFilePath = stagedFilePath,
                fileName = fileName,
                assetName = assetName,
                reason = writeResult.cause?.toUserFacingError(ctx, ViewerResourceBridge.stringResByName("commerce_upload_error_load_selected_asset", "Failed to load selected asset."))
                    ?: ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_load_selected_asset", "Failed to load selected asset.")),
                kind = kind,
            )
        }
    }
}

/**
 * Returns the explicit batch `nextOwnerMask` when the user manually edited the permission chips,
 * or `null` when untouched so each queued item resolves its own category defaults.
 */
fun resolveBulkBatchNextOwnerMask(
    permManuallyEdited: Boolean,
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
): Int? = if (permManuallyEdited) {
    AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer)
} else {
    null
}

/** Request a step-1 `NewFileAgentInventory` upload fee quote for a single compatible [BulkUploadItem]. */
suspend fun requestQuoteForBulkItem(
    host: ViewerHost,
    ctx: Context,
    item: BulkUploadItem,
    description: String,
    targetFolderId: UUID?,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = requestQuoteForBulkItem(
    session = host.session,
    defaultAssetName = ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_default_asset_name", "Uploaded Asset")),
    meshNotSupportedMsg = ctx.getString(FeatureWorldToolsR.string.upload_bulk_mesh_not_supported),
    item = item,
    description = description,
    targetFolderId = targetFolderId,
    nextOwnerMask = nextOwnerMask,
)

suspend fun requestQuoteForBulkItem(
    session: ViewerSession,
    defaultAssetName: String,
    meshNotSupportedMsg: String,
    item: BulkUploadItem,
    description: String,
    targetFolderId: UUID?,
    nextOwnerMask: Int? = null,
): AssetUploadQuote {
    val cleanName = item.assetName
        .ifBlank { defaultAssetName }
        .take(63)
    val cleanDesc = description.take(127)
    return when (item.kind) {
        UploadAssetKind.IMAGE -> session.requestTextureUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )

        UploadAssetKind.ANIMATION -> session.requestAnimationUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )

        UploadAssetKind.SOUND -> session.requestSoundUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )

        UploadAssetKind.MATERIAL -> session.requestMaterialUploadQuote(
            name = cleanName,
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )

        UploadAssetKind.TEXT -> {
            val textInfo = item.inspection as? AssetInspection.Text
            if (textInfo?.isScript == true) {
                session.requestScriptUploadQuote(
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = nextOwnerMask,
                )
            } else {
                session.requestNotecardUploadQuote(
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = nextOwnerMask,
                )
            }
        }

        UploadAssetKind.MESH, null -> error(meshNotSupportedMsg)
    }
}

/** Outcome of a sequential bulk upload execution pass. */
data class BulkUploadRunResult(
    val succeededItemIds: List<Int>,
    val failedItemErrors: Map<Int, String>,
    val touchedFolderIds: Set<UUID>,
    val requotedCount: Int,
)

const val BULK_UPLOAD_CONCURRENCY_STANDARD: Int = 4
const val BULK_UPLOAD_CONCURRENCY_CONSTRAINED: Int = 2

fun bulkUploadConcurrencyForTier(tier: DeviceTier): Int = if (tier == DeviceTier.CONSTRAINED) {
    BULK_UPLOAD_CONCURRENCY_CONSTRAINED
} else {
    BULK_UPLOAD_CONCURRENCY_STANDARD
}

/**
 * Pure, JVM-testable step-1 server fee quote fetcher running up to [maxConcurrency] quotes in
 * parallel via a [Semaphore], guarding shared state and callbacks with a [Mutex], and preserving
 * input order in the returned [BatchUploadQuoteState.Quoted].
 */
suspend fun fetchBatchQuotes(
    targets: List<BulkUploadItem>,
    requestQuote: suspend (BulkUploadItem) -> AssetUploadQuote,
    maxConcurrency: Int = BULK_UPLOAD_CONCURRENCY_STANDARD,
    onItemQuoting: (Int) -> Unit = {},
    onItemQuoted: (Int, AssetUploadQuote, Int, Int) -> Unit = { _, _, _, _ -> },
): BatchUploadQuoteState.Quoted {
    val permits = maxConcurrency.coerceAtLeast(1)
    val semaphore = Semaphore(permits)
    val mutex = Mutex()
    val results = arrayOfNulls<AssetUploadQuote>(targets.size)
    var completedCount = 0

    coroutineScope {
        val jobs = targets.mapIndexed { index, item ->
            launch {
                semaphore.withPermit {
                    mutex.withLock {
                        onItemQuoting(item.id)
                    }
                    val quote = requestQuote(item)
                    mutex.withLock {
                        results[index] = quote
                        completedCount++
                        onItemQuoted(item.id, quote, completedCount, targets.size)
                    }
                }
            }
        }
        jobs.joinAll()
    }

    val collectedQuotes = LinkedHashMap<Int, AssetUploadQuote>(targets.size)
    var totalFee = 0
    for (index in targets.indices) {
        val quote = requireNotNull(results[index]) { "Missing quote for target index $index" }
        collectedQuotes[targets[index].id] = quote
        require(quote.uploadPrice >= 0) { "Invalid upload fee." }
        totalFee = Math.addExact(totalFee, quote.uploadPrice)
    }
    return BatchUploadQuoteState.Quoted(
        itemQuotes = collectedQuotes,
        totalPriceLinden = totalFee,
        compatibleCount = targets.size,
    )
}

/**
 * Request step-1 server fee quotes with bounded concurrency for [targets] and return a
 * [BatchUploadQuoteState.Quoted] or throw on error (re-throwing [CancellationException]).
 */
suspend fun fetchBatchQuotesSequentially(
    host: ViewerHost,
    ctx: Context,
    targets: List<BulkUploadItem>,
    description: String,
    targetFolderId: UUID?,
    nextOwnerMask: Int? = null,
    onItemQuoting: (Int) -> Unit,
    onItemQuoted: (Int, AssetUploadQuote, Int, Int) -> Unit,
    maxConcurrency: Int = bulkUploadConcurrencyForTier(host.deviceTierState.value),
): BatchUploadQuoteState.Quoted {
    if (host.session.balance.value == null) {
        host.session.refreshBalance()
    }
    return fetchBatchQuotes(
        targets = targets,
        requestQuote = { item ->
            requestQuoteForBulkItem(
                host = host,
                ctx = ctx,
                item = item,
                description = description,
                targetFolderId = targetFolderId,
                nextOwnerMask = nextOwnerMask,
            )
        },
        maxConcurrency = maxConcurrency,
        onItemQuoting = onItemQuoting,
        onItemQuoted = onItemQuoted,
    )
}
