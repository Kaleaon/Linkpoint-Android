package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.InboundShareStager
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Result of sequentially streaming, inspecting, and encoding a single URI for the bulk queue. */
internal data class BulkUriIngestionOutcome(
    val item: BulkUploadItem,
    val thumbnail: Bitmap?,
)

/**
 * Stream-inspect and encode a single [uri] for the multi-asset bulk queue using strict
 * [BoundedInputStream] / [AssetUploadLogic.readStreamBounded] caps. Unsupported, oversized,
 * 3D mesh, or invalid files return a [BulkUploadItemStatus.SKIPPED] item with a clear reason
 * so valid items in the batch are never blocked.
 */
internal suspend fun ingestBulkUriToItem(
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

    fun skippedItem(reason: String, kind: UploadAssetKind? = null): BulkUriIngestionOutcome = BulkUriIngestionOutcome(
        item = BulkUploadItem(
            id = itemId,
            sourceUri = uri.toString(),
            stagedFilePath = stagedFilePath,
            fileName = resolvedName,
            assetName = defaultAssetName,
            kind = kind,
            status = BulkUploadItemStatus.SKIPPED,
            skipReason = reason,
        ),
        thumbnail = null,
    )

    fun buildReadyOutcome(
        kind: UploadAssetKind,
        inspection: AssetInspection,
        encodedPayload: ByteArray,
        thumbnail: Bitmap?,
    ): BulkUriIngestionOutcome {
        val spooler = spoolPayload
        if (spooler == null) {
            return BulkUriIngestionOutcome(
                item = BulkUploadItem(
                    id = itemId,
                    sourceUri = uri.toString(),
                    stagedFilePath = stagedFilePath,
                    encodedByteSize = encodedPayload.size.toLong(),
                    fileName = resolvedName,
                    assetName = defaultAssetName,
                    kind = kind,
                    status = BulkUploadItemStatus.READY,
                    inspection = inspection,
                    payloadBytes = encodedPayload,
                ),
                thumbnail = thumbnail,
            )
        }
        return when (val writeResult = spooler(itemId, encodedPayload)) {
            is BulkSpoolWriteResult.Written -> BulkUriIngestionOutcome(
                item = BulkUploadItem(
                    id = itemId,
                    sourceUri = uri.toString(),
                    stagedFilePath = stagedFilePath,
                    spooledPayloadPath = writeResult.file.absolutePath,
                    encodedByteSize = writeResult.byteSize,
                    fileName = resolvedName,
                    assetName = defaultAssetName,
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
                skippedItem(
                    reason = ctx.getString(R.string.upload_bulk_spool_budget_exceeded, limitLabel),
                    kind = kind,
                )
            }

            is BulkSpoolWriteResult.LowFreeSpace -> {
                if (thumbnail != null && !thumbnail.isRecycled) thumbnail.recycle()
                skippedItem(
                    reason = ctx.getString(R.string.upload_bulk_spool_low_storage),
                    kind = kind,
                )
            }

            is BulkSpoolWriteResult.Error -> {
                if (thumbnail != null && !thumbnail.isRecycled) thumbnail.recycle()
                skippedItem(
                    reason = writeResult.message?.takeIf { it.isNotBlank() }
                        ?: ctx.getString(R.string.commerce_upload_error_load_selected_asset),
                    kind = kind,
                )
            }
        }
    }

    var resolvedKindForError: UploadAssetKind? = preferredKind
    try {
        val headerBytes = ctx.contentResolver.openInputStream(uri)?.use { stream ->
            AssetUploadLogic.readHeaderBytes(stream, maxHeaderBytes = AssetUploadLogic.HEADER_SNIFF_MAX_BYTES)
        } ?: ByteArray(0)
        if (headerBytes.isEmpty()) {
            return@withContext skippedItem(ctx.getString(R.string.commerce_upload_error_selected_file_empty))
        }

        val detectedKind = if (preferredKind == UploadAssetKind.IMAGE) {
            UploadAssetKind.IMAGE
        } else {
            AssetUploadLogic.detectKindOrNull(resolvedName, headerBytes)
        }
        resolvedKindForError = detectedKind

        if (detectedKind == null) {
            return@withContext skippedItem(ctx.getString(R.string.upload_bulk_unsupported_format))
        }
        if (detectedKind == UploadAssetKind.MESH) {
            return@withContext skippedItem(
                reason = ctx.getString(R.string.upload_bulk_mesh_not_supported),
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
                    emptyFileError = ctx.getString(R.string.commerce_upload_error_selected_file_empty),
                    openImageError = { name -> ctx.getString(R.string.commerce_upload_error_open_image_file, name) },
                    decodeImageError = { name -> ctx.getString(R.string.commerce_upload_error_decode_image_file, name) },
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
                        reason = ctx.getString(R.string.commerce_upload_error_empty_payload),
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
                        return@withContext skippedItem(ctx.getString(R.string.commerce_upload_error_selected_file_empty), UploadAssetKind.SOUND)

                    is BoundedReadResult.TooLarge ->
                        return@withContext skippedItem(AssetUploadLogic.formatTooLargeError(UploadAssetKind.SOUND, readResult.maxBytes), UploadAssetKind.SOUND)

                    is BoundedReadResult.Success -> readResult.bytes
                }
                val outcome = transcodeAndInspectSound(ctx, audioTranscoder, rawBytes, resolvedName)
                val encoded = outcome.inspection.encodedVorbisBytes
                val issueMsg = outcome.parseError
                    ?: outcome.inspection.warningIssue?.formatLocalized(ctx)
                    ?: outcome.inspection.warning
                if (encoded == null || encoded.isEmpty() || issueMsg != null) {
                    return@withContext skippedItem(
                        reason = issueMsg ?: ctx.getString(R.string.commerce_upload_error_audio_transcode_failed),
                        kind = UploadAssetKind.SOUND,
                    )
                }
                buildReadyOutcome(
                    kind = UploadAssetKind.SOUND,
                    inspection = outcome.inspection,
                    encodedPayload = encoded,
                    thumbnail = null,
                )
            }

            UploadAssetKind.ANIMATION -> {
                val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                } ?: BoundedReadResult.Empty
                val rawBytes = when (readResult) {
                    BoundedReadResult.Empty ->
                        return@withContext skippedItem(ctx.getString(R.string.commerce_upload_error_selected_file_empty), UploadAssetKind.ANIMATION)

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
                        reason = issueMsg ?: ctx.getString(R.string.upload_bulk_unsupported_format),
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
                        return@withContext skippedItem(ctx.getString(R.string.commerce_upload_error_selected_file_empty), UploadAssetKind.MATERIAL)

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
                            reason = err.message ?: ctx.getString(R.string.commerce_upload_error_invalid_material_json),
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
                        return@withContext skippedItem(ctx.getString(R.string.commerce_upload_error_selected_file_empty), UploadAssetKind.TEXT)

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

            UploadAssetKind.MESH -> skippedItem(ctx.getString(R.string.upload_bulk_mesh_not_supported), UploadAssetKind.MESH)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (tooLarge: AssetTooLargeStreamException) {
        val errKind = resolvedKindForError ?: UploadAssetKind.IMAGE
        skippedItem(AssetUploadLogic.formatTooLargeError(errKind, tooLarge.maxBytes), resolvedKindForError)
    } catch (err: Exception) {
        skippedItem(
            err.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.commerce_upload_error_load_selected_asset),
            resolvedKindForError,
        )
    }
}

/**
 * Returns the explicit batch `nextOwnerMask` when the user manually edited the permission chips,
 * or `null` when untouched so each queued item resolves its own category defaults.
 */
internal fun resolveBulkBatchNextOwnerMask(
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
internal suspend fun requestQuoteForBulkItem(
    host: ViewerHost,
    ctx: Context,
    item: BulkUploadItem,
    description: String,
    targetFolderId: UUID?,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = requestQuoteForBulkItem(
    session = host.session,
    defaultAssetName = ctx.getString(R.string.commerce_upload_default_asset_name),
    meshNotSupportedMsg = ctx.getString(R.string.upload_bulk_mesh_not_supported),
    item = item,
    description = description,
    targetFolderId = targetFolderId,
    nextOwnerMask = nextOwnerMask,
)

internal suspend fun requestQuoteForBulkItem(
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
internal data class BulkUploadRunResult(
    val succeededItemIds: List<Int>,
    val failedItemErrors: Map<Int, String>,
    val touchedFolderIds: Set<UUID>,
    val requotedCount: Int,
)

internal const val BULK_UPLOAD_CONCURRENCY_STANDARD: Int = 4
internal const val BULK_UPLOAD_CONCURRENCY_CONSTRAINED: Int = 2

internal fun bulkUploadConcurrencyForTier(tier: DeviceTier): Int = if (tier == DeviceTier.CONSTRAINED) {
    BULK_UPLOAD_CONCURRENCY_CONSTRAINED
} else {
    BULK_UPLOAD_CONCURRENCY_STANDARD
}

/**
 * Pure, JVM-testable bulk upload runner supporting sequential (`maxConcurrency = 1`) and
 * bounded parallel execution.
 *
 * Uploads compatible items with up to [maxConcurrency] concurrent workers, acquiring each
 * semaphore permit before [loadPayload] so peak memory stays bounded, automatically re-quoting
 * once when a simulator one-time uploader URL expires
 * ([app.linkpoint.core.model.UploadQuoteExpiredException]), preserving completed items when a
 * sibling item fails so failed items can be retried alone, and ordering [BulkUploadRunResult.succeededItemIds]
 * by input position.
 */
internal object BulkUploadRunner {

    private fun isAuthorizedBulkRequote(approved: AssetUploadQuote, fresh: AssetUploadQuote): Boolean =
        fresh.uploadPrice in 0..approved.uploadPrice &&
            fresh.uploadScopeId == approved.uploadScopeId &&
            fresh.assetType == approved.assetType &&
            fresh.inventoryType == approved.inventoryType &&
            fresh.assetTypeCode == approved.assetTypeCode &&
            fresh.invTypeCode == approved.invTypeCode &&
            fresh.folderId == approved.folderId &&
            fresh.name == approved.name &&
            fresh.description == approved.description &&
            fresh.nextOwnerMask == approved.nextOwnerMask

    suspend fun runSequentialBulkUpload(
        items: List<BulkUploadItem>,
        initialQuotes: Map<Int, AssetUploadQuote>,
        requestFreshQuote: suspend (BulkUploadItem) -> AssetUploadQuote,
        confirmUpload: suspend (AssetUploadQuote, ByteArray) -> AssetUploadResult,
        loadPayload: suspend (BulkUploadItem) -> ByteArray? = { it.payloadBytes },
        onItemUpdated: (itemId: Int, status: BulkUploadItemStatus, quote: AssetUploadQuote?, assetId: UUID?, error: String?) -> Unit = { _, _, _, _, _ -> },
        onProgress: (completed: Int, total: Int, currentName: String?, succeeded: Int, failed: Int) -> Unit = { _, _, _, _, _ -> },
        onItemUploaded: (BulkUploadItem, AssetUploadResult) -> Unit = { _, _ -> },
        currentBalanceProvider: (() -> Int?)? = null,
        defaultFailureMessage: String = "Upload failed.",
        missingPayloadMessage: String = "Encoded payload is missing or empty.",
        missingQuoteMessage: String = "Upload quote is missing. Request a quote before uploading.",
        feeIncreasedMessage: String = "Upload fee changed after the quote expired. Re-quote to confirm the new fee.",
        insufficientBalanceMessage: String = "Insufficient L\$ balance for the updated upload fee.",
        maxConcurrency: Int = 1,
        quoteChangedMessage: String = "Upload quote changed. Request and confirm a new quote.",
    ): BulkUploadRunResult {
        val uploadable = items.filter { it.isUploadableNow }
        val total = uploadable.size
        val permits = maxConcurrency.coerceAtLeast(1)
        val semaphore = Semaphore(permits)
        val mutex = Mutex()
        val succeededByIndex = arrayOfNulls<Int>(total)
        val failedByIndex = arrayOfNulls<Pair<Int, String>>(total)
        val touchedFolders = linkedSetOf<UUID>()
        var completedCount = 0
        var succeededCount = 0
        var failedCount = 0
        var requotedCount = 0

        coroutineScope {
            val jobs = uploadable.mapIndexed { index, item ->
                launch {
                    semaphore.withPermit {
                        mutex.withLock {
                            onItemUpdated(
                                item.id,
                                BulkUploadItemStatus.UPLOADING,
                                initialQuotes[item.id] ?: item.quote,
                                null,
                                null,
                            )
                            onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                        }

                        try {
                            val payload = loadPayload(item)
                            if (payload == null || payload.isEmpty()) {
                                mutex.withLock {
                                    failedByIndex[index] = item.id to missingPayloadMessage
                                    failedCount++
                                    completedCount++
                                    onItemUpdated(
                                        item.id,
                                        BulkUploadItemStatus.FAILED,
                                        initialQuotes[item.id] ?: item.quote,
                                        null,
                                        missingPayloadMessage,
                                    )
                                    onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                                }
                                return@withPermit
                            }
                            // Only a quote in the confirmed batch authorizes sending asset bytes.
                            val approvedQuote = initialQuotes[item.id]
                            if (approvedQuote == null) {
                                mutex.withLock {
                                    failedByIndex[index] = item.id to quoteChangedMessage
                                    failedCount++
                                    completedCount++
                                    onItemUpdated(
                                        item.id,
                                        BulkUploadItemStatus.FAILED,
                                        null,
                                        null,
                                        quoteChangedMessage,
                                    )
                                    onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                                }
                                return@withPermit
                            }
                            var activeQuote = approvedQuote
                            val result = try {
                                confirmUpload(activeQuote, payload)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (err: Exception) {
                                if (AssetUploadLogic.isQuoteExpiredError(err)) {
                                    mutex.withLock {
                                        requotedCount++
                                    }
                                    val refreshedQuote = requestFreshQuote(item)
                                    if (!isAuthorizedBulkRequote(approvedQuote, refreshedQuote)) {
                                        mutex.withLock {
                                            val reason = if (refreshedQuote.uploadPrice < 0 || refreshedQuote.uploadPrice > approvedQuote.uploadPrice) {
                                                feeIncreasedMessage
                                            } else {
                                                quoteChangedMessage
                                            }
                                            failedByIndex[index] = item.id to reason
                                            failedCount++
                                            completedCount++
                                            onItemUpdated(
                                                item.id,
                                                BulkUploadItemStatus.FAILED,
                                                approvedQuote,
                                                null,
                                                reason,
                                            )
                                            onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                                        }
                                        return@withPermit
                                    }
                                    if (currentBalanceProvider != null) {
                                        val balanceValidation = AssetUploadLogic.validateUploadFeeBalance(
                                            quotedFeeLinden = refreshedQuote.uploadPrice,
                                            currentBalance = currentBalanceProvider(),
                                        )
                                        if (balanceValidation !is PaymentValidationResult.Valid) {
                                            mutex.withLock {
                                                failedByIndex[index] = item.id to insufficientBalanceMessage
                                                failedCount++
                                                completedCount++
                                                onItemUpdated(
                                                    item.id,
                                                    BulkUploadItemStatus.FAILED,
                                                    approvedQuote,
                                                    null,
                                                    insufficientBalanceMessage,
                                                )
                                                onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                                            }
                                            return@withPermit
                                        }
                                    }
                                    activeQuote = refreshedQuote
                                    mutex.withLock {
                                        onItemUpdated(item.id, BulkUploadItemStatus.UPLOADING, activeQuote, null, null)
                                    }
                                    confirmUpload(activeQuote, payload)
                                } else {
                                    throw err
                                }
                            }
                            // Server success is already billable: publish the receipt/status even
                            // if the parent is cancelled while waiting for the bookkeeping mutex.
                            withContext(NonCancellable) {
                                mutex.withLock {
                                    succeededByIndex[index] = item.id
                                    succeededCount++
                                    completedCount++
                                    val _ = touchedFolders.add(result.folderId)
                                    onItemUpdated(item.id, BulkUploadItemStatus.UPLOADED, activeQuote, result.assetId, null)
                                    try {
                                        onItemUploaded(item, result)
                                    } catch (_: Exception) {
                                        // A failed local receipt/cleanup is not a failed upload.
                                        // Never make a committed, charged item eligible for retry.
                                    }
                                    onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                                }
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            val message = err.message?.takeIf { it.isNotBlank() } ?: defaultFailureMessage
                            mutex.withLock {
                                // A post-commit UI/progress callback may fail after success was
                                // recorded. Do not overwrite the authoritative result.
                                if (succeededByIndex[index] != null) return@withLock
                                failedByIndex[index] = item.id to message
                                failedCount++
                                completedCount++
                                onItemUpdated(
                                    item.id,
                                    BulkUploadItemStatus.FAILED,
                                    initialQuotes[item.id] ?: item.quote,
                                    null,
                                    message,
                                )
                                onProgress(completedCount, total, item.assetName, succeededCount, failedCount)
                            }
                        }
                    }
                }
            }
            jobs.joinAll()
        }

        val orderedSucceededIds = ArrayList<Int>(succeededCount)
        val orderedFailedErrors = LinkedHashMap<Int, String>(failedCount)
        for (index in 0 until total) {
            succeededByIndex[index]?.let { val _ = orderedSucceededIds.add(it) }
            failedByIndex[index]?.let { (id, err) -> orderedFailedErrors[id] = err }
        }

        return BulkUploadRunResult(
            succeededItemIds = orderedSucceededIds,
            failedItemErrors = orderedFailedErrors,
            touchedFolderIds = touchedFolders,
            requotedCount = requotedCount,
        )
    }
}

/** Dual picker action bar matching the Bulk Upload Studio layout. */
@Composable
internal fun BulkUploadActionBar(
    busy: Boolean,
    onAddPhotos: () -> Unit,
    onAddFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedButton(
            onClick = onAddPhotos,
            enabled = !busy,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("bulk_add_photos_btn"),
        ) {
            Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.upload_bulk_add_photos),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onAddFiles,
            enabled = !busy,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("bulk_add_files_btn"),
        ) {
            Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.upload_bulk_add_files),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Compact vertical list of typed bulk upload items with thumbnails, inline rename, skip toggle, and warning rows. */
@Composable
internal fun BulkUploadQueueSection(
    items: List<BulkUploadItem>,
    thumbnails: Map<Int, Bitmap>,
    busy: Boolean,
    onRenameItem: (itemId: Int, newName: String) -> Unit,
    onToggleSkipItem: (itemId: Int) -> Unit,
    onRemoveItem: (itemId: Int) -> Unit,
    onClearQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val summary = remember(items) { AssetUploadLogic.summarizeBulkQueue(items) }
    var editingItemId by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val summaryText = if (summary.skippedCount > 0) {
                stringResource(
                    R.string.upload_bulk_queue_summary,
                    summary.compatibleCount,
                    summary.skippedCount,
                )
            } else {
                stringResource(
                    R.string.upload_bulk_queue_summary_compatible_only,
                    summary.compatibleCount,
                )
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .testTag("bulk_queue_summary"),
            )
            ThemedButton(
                onClick = {
                    editingItemId = null
                    onClearQueue()
                },
                enabled = !busy && items.isNotEmpty(),
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bulk_queue_clear_btn"),
            ) {
                Text(stringResource(R.string.upload_bulk_clear))
            }
        }

        ThemedSurface(
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainerLow,
            border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("bulk_queue_list"),
        ) {
            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.upload_bulk_empty_queue),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        BulkUploadQueueRow(
                            item = item,
                            thumbnail = thumbnails[item.id],
                            isEditing = editingItemId == item.id,
                            busy = busy,
                            onStartEdit = {
                                editingItemId = if (editingItemId == item.id) null else item.id
                            },
                            onFinishEdit = { editingItemId = null },
                            onRename = { onRenameItem(item.id, it) },
                            onToggleSkip = { onToggleSkipItem(item.id) },
                            onRemove = {
                                if (editingItemId == item.id) editingItemId = null
                                onRemoveItem(item.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BulkUploadQueueRow(
    item: BulkUploadItem,
    thumbnail: Bitmap?,
    isEditing: Boolean,
    busy: Boolean,
    onStartEdit: () -> Unit,
    onFinishEdit: () -> Unit,
    onRename: (String) -> Unit,
    onToggleSkip: () -> Unit,
    onRemove: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isSkipped = item.status == BulkUploadItemStatus.SKIPPED || item.skipReason != null || item.userSkipped
    val isFailed = item.status == BulkUploadItemStatus.FAILED
    val isUploaded = item.status == BulkUploadItemStatus.UPLOADED
    val canEdit = !busy && !isUploaded && item.skipReason == null && item.kind != null && item.kind != UploadAssetKind.MESH

    val rowBackground = when {
        isSkipped -> cs.themedSubtleContainerTint(ContainerTone.TERTIARY, alpha = 0.16f)
        isFailed -> cs.themedSubtleContainerTint(ContainerTone.ERROR, alpha = 0.18f)
        isUploaded -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY, alpha = 0.10f)
        else -> cs.surfaceContainerLow
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
            .testTag("bulk_queue_row_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            BulkQueueItemThumbnail(
                item = item,
                thumbnail = thumbnail,
                isSkipped = isSkipped,
                isFailed = isFailed,
                isUploaded = isUploaded,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
            ) {
                Text(
                    text = item.assetName.ifBlank { item.fileName },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = formatBulkItemSubtitle(ctx, item)
                val subtitleColor = when {
                    isSkipped -> cs.tertiary
                    isFailed -> cs.error
                    isUploaded -> lp.ok
                    else -> cs.onSurfaceVariant
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("bulk_queue_row_subtitle_${item.id}"),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canEdit) {
                    ThemedIconButton(
                        onClick = onStartEdit,
                        enabled = !busy,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("bulk_item_edit_${item.id}"),
                    ) {
                        Icon(
                            imageVector = if (isEditing) LinkpointIcons.Status.Confirm else LinkpointIcons.Action.Edit,
                            contentDescription = stringResource(R.string.upload_bulk_edit_cd, item.assetName),
                            tint = if (isEditing) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onRemove,
                    enabled = !busy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("bulk_item_remove_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.upload_bulk_remove_cd, item.assetName),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (isEditing && canEdit) {
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                content = {
                    ThemedTextField(
                        value = item.assetName,
                        onValueChange = { onRename(it.take(63)) },
                        label = { Text(stringResource(R.string.upload_bulk_edit_name_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_item_name_input_${item.id}"),
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = onToggleSkip,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_item_skip_toggle_${item.id}"),
                    ) {
                        Text(
                            if (item.userSkipped) {
                                stringResource(R.string.upload_bulk_include_item)
                            } else {
                                stringResource(R.string.upload_bulk_skip_item)
                            },
                        )
                    }
                    ThemedButton(
                        onClick = onFinishEdit,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_item_edit_done_${item.id}"),
                    ) {
                        Text(stringResource(R.string.upload_bulk_edit_done))
                    }
                },
            )
        }
    }
}

@Composable
private fun BulkQueueItemThumbnail(
    item: BulkUploadItem,
    thumbnail: Bitmap?,
    isSkipped: Boolean,
    isFailed: Boolean,
    isUploaded: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val shape = MaterialTheme.shapes.small
    val borderColor = when {
        isSkipped -> cs.tertiary
        isFailed -> cs.error
        isUploaded -> lp.ok
        else -> cs.outlineVariant
    }
    val boxBg = when {
        isSkipped -> cs.themedSubtleContainerTint(ContainerTone.TERTIARY)
        isFailed -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        else -> cs.surfaceContainerHigh
    }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = shape,
        containerColor = boxBg,
        border = LocalLinkpointLook.current.borderStroke(borderColor, 1.dp),
        useDefaultBorder = false,
        applySurfaceTreatment = false,
        modifier = Modifier.size(44.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isSkipped -> Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = cs.tertiary,
                    modifier = Modifier.size(22.dp),
                )

                isFailed -> Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = cs.error,
                    modifier = Modifier.size(22.dp),
                )

                thumbnail != null && !thumbnail.isRecycled -> {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = item.assetName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isUploaded) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = stringResource(R.string.upload_bulk_status_uploaded),
                            tint = lp.ok,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .size(16.dp),
                        )
                    }
                }

                else -> {
                    Icon(
                        imageVector = if (isUploaded) Icons.Filled.CheckCircle else bulkIconForKind(item.kind),
                        contentDescription = null,
                        tint = if (isUploaded) lp.ok else cs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun bulkIconForKind(kind: UploadAssetKind?): ImageVector = when (kind) {
    UploadAssetKind.IMAGE -> LinkpointIcons.Inventory.Texture
    UploadAssetKind.SOUND -> Icons.Filled.GraphicEq
    UploadAssetKind.ANIMATION -> LinkpointIcons.Avatar.Walk
    UploadAssetKind.MATERIAL -> LinkpointIcons.System.EffectsSparkle
    UploadAssetKind.TEXT -> LinkpointIcons.Inventory.Notecard
    UploadAssetKind.MESH, null -> LinkpointIcons.Status.Warning
}

internal fun formatBulkItemSubtitle(ctx: Context, item: BulkUploadItem): String {
    if (item.status == BulkUploadItemStatus.PREPARING) {
        return ctx.getString(R.string.upload_bulk_preparing)
    }
    if (item.skipReason != null) {
        return ctx.getString(R.string.upload_bulk_skipped_prefix, item.skipReason)
    }
    if (item.userSkipped || item.status == BulkUploadItemStatus.SKIPPED) {
        return ctx.getString(R.string.upload_bulk_skipped_prefix, ctx.getString(R.string.upload_bulk_user_skipped))
    }
    if (item.status == BulkUploadItemStatus.UPLOADING) {
        return ctx.getString(R.string.upload_bulk_status_uploading)
    }
    if (item.status == BulkUploadItemStatus.UPLOADED) {
        return ctx.getString(R.string.upload_bulk_status_uploaded)
    }
    if (item.status == BulkUploadItemStatus.FAILED) {
        val reason = item.errorMessage?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.commerce_upload_error_quote_failed)
        return ctx.getString(R.string.upload_bulk_status_failed, reason)
    }

    val kindLabel = item.kind?.shortLabelLocalized(ctx) ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER
    val detail = when (val info = item.inspection) {
        is AssetInspection.Image -> ctx.getString(
            R.string.upload_bulk_detail_image_j2c,
            info.encodedWidthPx,
            info.encodedHeightPx,
        )

        is AssetInspection.Sound -> {
            val dur = info.durationSec?.let { LocaleFormatters.formatDurationSeconds(it, decimals = 1) }
            if (dur != null) {
                ctx.getString(R.string.upload_bulk_detail_sound_ogg_duration, dur)
            } else {
                ctx.getString(R.string.upload_bulk_detail_sound_ogg)
            }
        }

        is AssetInspection.Animation -> {
            val dur = info.durationSec?.let { LocaleFormatters.formatDurationSeconds(it, decimals = 1) }
            if (dur != null) {
                ctx.getString(R.string.upload_bulk_detail_animation_duration, dur)
            } else {
                ctx.getString(R.string.upload_bulk_detail_animation)
            }
        }

        is AssetInspection.Material -> ctx.getString(R.string.upload_bulk_detail_material_gltf_pbr)

        is AssetInspection.Text -> when {
            info.isSluaScript -> ctx.getString(R.string.upload_bulk_detail_text_slua)
            info.isLslScript -> ctx.getString(R.string.upload_bulk_detail_text_lsl)
            else -> ctx.getString(R.string.upload_bulk_detail_text_notecard)
        }

        else -> AssetUploadLogic.UNKNOWN_PLACEHOLDER
    }
    val feeText = AssetUploadLogic.formatLindenOrPlaceholder(item.quote?.uploadPrice)
    return "$kindLabel · $detail · $feeText"
}

/** Shared Destination & Next Owner permissions card matching the approved Material 3 design. */
@Composable
internal fun BulkUploadSharedSettingsCard(
    initialFolderId: UUID?,
    currentFolderName: String?,
    useCurrentFolder: Boolean,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
    onToggleModify: () -> Unit,
    onToggleCopy: () -> Unit,
    onToggleTransfer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_shared_settings_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(R.string.upload_bulk_dest_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 8.dp,
                ) {
                    if (initialFolderId != null) {
                        val folderLabel = currentFolderName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.upload_folder_current)
                        ThemedHudChip(
                            label = stringResource(R.string.upload_bulk_dest_current, folderLabel),
                            selected = useCurrentFolder,
                            role = Role.RadioButton,
                            onClick = { onUseCurrentFolderChange(true) },
                            modifier = Modifier.testTag("bulk_dest_current"),
                        )
                    }
                    ThemedHudChip(
                        label = stringResource(R.string.upload_bulk_dest_default),
                        selected = !useCurrentFolder || initialFolderId == null,
                        role = Role.RadioButton,
                        onClick = { onUseCurrentFolderChange(false) },
                        modifier = Modifier.testTag("bulk_dest_default"),
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(R.string.upload_bulk_next_owner_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    ThemedHudChip(
                        label = stringResource(R.string.upload_perm_modify),
                        checked = permModify,
                        onClick = onToggleModify,
                        modifier = Modifier.testTag("bulk_perm_modify"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.upload_perm_copy),
                        checked = permCopy,
                        onClick = onToggleCopy,
                        modifier = Modifier.testTag("bulk_perm_copy"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.upload_perm_transfer),
                        checked = permTransfer,
                        onClick = onToggleTransfer,
                        modifier = Modifier.testTag("bulk_perm_transfer"),
                    )
                }
            }
        }
    }
}

/** Pinned sticky bottom tray displaying combined L$ fee, balance validation, progress, and single-tap bulk action. */
@Composable
internal fun BulkUploadBottomTray(
    items: List<BulkUploadItem>,
    batchQuoteState: BatchUploadQuoteState,
    balanceLinden: Int?,
    hasUploadCap: Boolean,
    preparing: Boolean,
    onQuoteOrConfirmUpload: () -> Unit,
    onRetryFailed: () -> Unit,
    onRefreshBalance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val summary = remember(items) { AssetUploadLogic.summarizeBulkQueue(items) }
    val quotedTotalFee: Int? = when (batchQuoteState) {
        is BatchUploadQuoteState.Quoted -> batchQuoteState.totalPriceLinden
        is BatchUploadQuoteState.Confirming -> batchQuoteState.totalPriceLinden
        else -> summary.totalQuotedFeeLinden
    }
    val shortfall = AssetUploadLogic.balanceShortfallForBatch(balanceLinden, quotedTotalFee)
    val needsBalanceForPaidBatch = quotedTotalFee != null && quotedTotalFee > 0 && balanceLinden == null
    val isBusy = preparing || batchQuoteState is BatchUploadQuoteState.Quoting || batchQuoteState is BatchUploadQuoteState.Uploading
    val canConfirmQuoted = quotedTotalFee != null &&
        AssetUploadLogic.validateUploadFeeBalance(quotedTotalFee, balanceLinden) is PaymentValidationResult.Valid

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_upload_bottom_tray"),
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerHigh,
        borderColor = when {
            shortfall > 0 || batchQuoteState is BatchUploadQuoteState.Failed -> cs.error
            quotedTotalFee != null -> lp.ok
            else -> cs.outlineVariant
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = stringResource(R.string.upload_bulk_total_fee_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = AssetUploadLogic.formatLindenOrPlaceholder(quotedTotalFee),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.Bold,
                        ),
                        color = if (shortfall > 0) cs.error else cs.onSurface,
                        modifier = Modifier.testTag("bulk_total_fee_text"),
                    )
                }
                Text(
                    text = pluralStringResource(
                        R.plurals.upload_bulk_fee_subtext,
                        summary.compatibleCount,
                        summary.compatibleCount,
                        AssetUploadLogic.formatLindenOrPlaceholder(balanceLinden),
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("bulk_fee_subtext"),
                )
            }

            if (batchQuoteState is BatchUploadQuoteState.Quoting) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth().testTag("bulk_quoting_progress"),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(
                        R.string.upload_bulk_quoting_progress,
                        batchQuoteState.completed,
                        batchQuoteState.total,
                    ),
                )
            } else if (batchQuoteState is BatchUploadQuoteState.Uploading) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth().testTag("bulk_uploading_progress"),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(
                        R.string.upload_bulk_uploading_progress,
                        batchQuoteState.completed,
                        batchQuoteState.total,
                        batchQuoteState.currentItemName.orEmpty(),
                    ),
                )
            }

            if (batchQuoteState is BatchUploadQuoteState.Failed) {
                Text(
                    text = batchQuoteState.reason.formatLocalized(),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("bulk_quote_error_text"),
                )
            }

            if (shortfall > 0 || needsBalanceForPaidBatch) {
                val msg = if (shortfall > 0) {
                    stringResource(
                        R.string.upload_quote_insufficient_balance,
                        AssetUploadLogic.formatLindenOrPlaceholder(shortfall),
                    )
                } else {
                    stringResource(R.string.upload_quote_balance_unavailable)
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    icon = null,
                    textStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("bulk_insufficient_balance_banner"),
                    trailingAction = {
                        ThemedButton(
                            onClick = onRefreshBalance,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bulk_refresh_balance_btn"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.commerce_upload_refresh_balance))
                        }
                    },
                )
            }

            if (summary.failedCount > 0 && !isBusy) {
                ThemedButton(
                    onClick = onRetryFailed,
                    enabled = hasUploadCap,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bulk_retry_failed_btn"),
                ) {
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        pluralStringResource(
                            R.plurals.upload_bulk_retry_failed,
                            summary.failedCount,
                            summary.failedCount,
                        ),
                    )
                }
            }

            val ctaLabel = when {
                quotedTotalFee != null && quotedTotalFee == 0 -> pluralStringResource(
                    R.plurals.upload_bulk_confirm_free,
                    summary.compatibleCount,
                    summary.compatibleCount,
                )

                quotedTotalFee != null -> pluralStringResource(
                    R.plurals.upload_bulk_confirm_paid,
                    summary.compatibleCount,
                    summary.compatibleCount,
                    AssetUploadLogic.formatLindenOrPlaceholder(quotedTotalFee),
                )

                else -> pluralStringResource(
                    R.plurals.upload_bulk_quote_and_upload,
                    summary.compatibleCount,
                    summary.compatibleCount,
                )
            }
            val primaryEnabled = !isBusy &&
                hasUploadCap &&
                summary.compatibleCount > 0 &&
                (quotedTotalFee == null || canConfirmQuoted)

            ThemedButton(
                onClick = onQuoteOrConfirmUpload,
                enabled = primaryEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bulk_confirm_upload_btn"),
            ) {
                Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = ctaLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full bulk upload studio body (dual picker bar, scrollable queue + shared settings + receipts,
 * and sticky combined fee bottom tray) extracted out of [AssetUploadScreen] to keep composables
 * modular and within size ceilings.
 */
@Composable
internal fun BulkUploadStudioPane(
    items: List<BulkUploadItem>,
    thumbnails: Map<Int, Bitmap>,
    batchQuoteState: BatchUploadQuoteState,
    balanceLinden: Int?,
    hasUploadCap: Boolean,
    bulkBusy: Boolean,
    bulkPreparing: Boolean,
    initialFolderId: UUID?,
    currentFolderDisplayName: String?,
    useCurrentFolder: Boolean,
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
    statusNotice: String?,
    receipts: List<UploadedAssetReceipt>,
    onAddPhotos: () -> Unit,
    onAddFiles: () -> Unit,
    onRenameItem: (Int, String) -> Unit,
    onToggleSkipItem: (Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    onToggleModify: () -> Unit,
    onToggleCopy: () -> Unit,
    onToggleTransfer: () -> Unit,
    onCopyReceiptUuid: (UUID) -> Unit,
    onQuoteOrConfirmUpload: () -> Unit,
    onRetryFailed: () -> Unit,
    onRefreshBalance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    Column(
        modifier = if (unifiedScroll) modifier.fillMaxWidth() else modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        BulkUploadActionBar(
            busy = bulkBusy,
            onAddPhotos = onAddPhotos,
            onAddFiles = onAddFiles,
        )

        Column(
            modifier = if (unifiedScroll) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            },
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            BulkUploadQueueSection(
                items = items,
                thumbnails = thumbnails,
                busy = bulkBusy,
                onRenameItem = onRenameItem,
                onToggleSkipItem = onToggleSkipItem,
                onRemoveItem = onRemoveItem,
                onClearQueue = onClearQueue,
            )

            BulkUploadSharedSettingsCard(
                initialFolderId = initialFolderId,
                currentFolderName = currentFolderDisplayName,
                useCurrentFolder = useCurrentFolder,
                onUseCurrentFolderChange = onUseCurrentFolderChange,
                permModify = permModify,
                permCopy = permCopy,
                permTransfer = permTransfer,
                onToggleModify = onToggleModify,
                onToggleCopy = onToggleCopy,
                onToggleTransfer = onToggleTransfer,
            )

            statusNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_status_notice"),
                )
            }

            if (receipts.isNotEmpty()) {
                UploadReceiptsCard(
                    receipts = receipts,
                    onCopyUuid = onCopyReceiptUuid,
                )
            }
        }

        BulkUploadBottomTray(
            items = items,
            batchQuoteState = batchQuoteState,
            balanceLinden = balanceLinden,
            hasUploadCap = hasUploadCap,
            preparing = bulkPreparing,
            onQuoteOrConfirmUpload = onQuoteOrConfirmUpload,
            onRetryFailed = onRetryFailed,
            onRefreshBalance = onRefreshBalance,
        )
    }
}

/**
 * Pure, JVM-testable step-1 server fee quote fetcher running up to [maxConcurrency] quotes in
 * parallel via a [Semaphore], guarding shared state and callbacks with a [Mutex], and preserving
 * input order in the returned [BatchUploadQuoteState.Quoted].
 */
internal suspend fun fetchBatchQuotes(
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
internal suspend fun fetchBatchQuotesSequentially(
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

/**
 * State & orchestration holder for multi-asset bulk uploads, extracted out of [AssetUploadScreen]
 * to keep composable size modular and easy to reason about.
 */
internal class BulkUploadController(
    private val host: ViewerHost,
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val audioTranscoder: AudioUploadTranscoder,
    private val maxQueueItems: Int = host.prefs.deviceTierDefaults.bulkUploadMaxQueueItems,
    private val maxSpoolBytes: Long = host.prefs.deviceTierDefaults.bulkUploadMaxSpoolBytes,
    private val minFreeSpaceBytes: Long = BulkUploadSpooler.DEFAULT_MIN_FREE_SPACE_BYTES,
    private val usableSpaceProvider: (File) -> Long = { dir -> InboundShareStager.allocatableSpaceBytes(ctx, dir) },
    private val confirmUpload: suspend (AssetUploadQuote, ByteArray) -> AssetUploadResult = { quote, payload ->
        host.session.confirmAssetUpload(
            quote = quote,
            payload = payload,
            syncFolder = false,
            refreshBalanceAfter = false,
        )
    },
    private val syncFolders: suspend (Collection<UUID>) -> Unit = { folderIds ->
        host.session.fetchInventoryFolders(folderIds)
    },
    private val refreshBalance: () -> Unit = { host.session.refreshBalance() },
) {
    var queue by mutableStateOf<List<BulkUploadItem>>(emptyList())
    var thumbnails by mutableStateOf<Map<Int, Bitmap>>(emptyMap())
    var nextItemId by mutableIntStateOf(1)
    var preparing by mutableStateOf(false)
    var quoteState by mutableStateOf<BatchUploadQuoteState>(BatchUploadQuoteState.Idle)
    var batchDirPath by mutableStateOf<String?>(null)
    var spoolDirPath by mutableStateOf<String?>(null)
        private set

    private val activeIngestJobs = mutableListOf<Job>()

    private fun ensureSpoolDir(): File {
        val existing = spoolDirPath?.let(::File)
        if (existing != null && existing.isDirectory) {
            return existing
        }
        val created = BulkUploadSpooler.createSessionDir(ctx.cacheDir)
        spoolDirPath = created.absolutePath
        host.activeBulkUploadSpoolDirPath = created.absolutePath
        return created
    }

    private fun deleteActiveSpoolDir() {
        val prevSpool = spoolDirPath
        spoolDirPath = null
        if (host.activeBulkUploadSpoolDirPath == prevSpool) {
            host.activeBulkUploadSpoolDirPath = null
        }
        if (!prevSpool.isNullOrBlank()) {
            val _ = BulkUploadSpooler.deleteSessionDir(prevSpool)
        }
    }

    private fun currentSpooledBytes(): Long = queue.sumOf { item ->
        if (!item.spooledPayloadPath.isNullOrBlank()) item.encodedByteSize else 0L
    }

    fun invalidateQuotes() {
        if (quoteState !is BatchUploadQuoteState.Idle) {
            quoteState = BatchUploadQuoteState.Idle
        }
        if (queue.any { it.quote != null && it.status != BulkUploadItemStatus.UPLOADED }) {
            queue = queue.map { item ->
                if (item.status == BulkUploadItemStatus.UPLOADED) {
                    item
                } else {
                    item.copy(
                        quote = null,
                        status = if (item.status == BulkUploadItemStatus.QUOTED || item.status == BulkUploadItemStatus.QUOTING) {
                            BulkUploadItemStatus.READY
                        } else {
                            item.status
                        },
                    )
                }
            }
        }
    }

    fun clear() {
        activeIngestJobs.forEach { it.cancel() }
        activeIngestJobs.clear()
        val prevDir = batchDirPath
        batchDirPath = null
        if (!prevDir.isNullOrBlank()) {
            val _ = InboundShareStager.deleteBatchDirectory(prevDir)
        }
        deleteActiveSpoolDir()
        thumbnails.values.forEach { bmp -> if (!bmp.isRecycled) bmp.recycle() }
        thumbnails = emptyMap()
        queue = emptyList()
        preparing = false
        quoteState = BatchUploadQuoteState.Idle
    }

    /** Release all active spool files, staged batch files, and thumbnails when the dialog is disposed. */
    fun dispose() {
        clear()
    }

    /**
     * Respond to [ViewerHost.trimMemory]:
     * - [MemoryTrimTier.NORMAL]: recycle thumbnails of uploaded/skipped items (and any orphaned entries).
     * - [MemoryTrimTier.AGGRESSIVE]: recycle all queued thumbnails while preserving spooled payload files.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        if (thumbnails.isEmpty()) return
        if (tier.isAggressive) {
            thumbnails.values.forEach { bmp -> if (!bmp.isRecycled) bmp.recycle() }
            thumbnails = emptyMap()
            return
        }
        val statusById = queue.associate { it.id to it.status }
        val retained = LinkedHashMap<Int, Bitmap>(thumbnails.size)
        for ((itemId, bmp) in thumbnails) {
            val status = statusById[itemId]
            val shouldEvict = status == null ||
                status == BulkUploadItemStatus.UPLOADED ||
                status == BulkUploadItemStatus.SKIPPED
            if (shouldEvict) {
                if (!bmp.isRecycled) bmp.recycle()
            } else {
                retained[itemId] = bmp
            }
        }
        thumbnails = retained
    }

    fun renameItem(itemId: Int, newName: String) {
        queue = queue.map { entry -> if (entry.id == itemId) entry.copy(assetName = newName) else entry }
        invalidateQuotes()
    }

    fun toggleSkipItem(itemId: Int) {
        queue = queue.map { entry ->
            if (entry.id == itemId && entry.skipReason == null) {
                val nextSkipped = !entry.userSkipped
                entry.copy(
                    userSkipped = nextSkipped,
                    status = if (nextSkipped) BulkUploadItemStatus.SKIPPED else BulkUploadItemStatus.READY,
                    quote = null,
                )
            } else {
                entry
            }
        }
        invalidateQuotes()
    }

    fun removeItem(itemId: Int) {
        val removed = queue.firstOrNull { it.id == itemId }
        removed?.stagedFilePath?.let { path -> val _ = runCatching { File(path).delete() } }
        val _ = BulkUploadSpooler.deletePayloadFile(removed?.spooledPayloadPath)
        thumbnails[itemId]?.let { bmp -> if (!bmp.isRecycled) bmp.recycle() }
        thumbnails = thumbnails - itemId
        queue = queue.filterNot { it.id == itemId }
        if (queue.isEmpty()) {
            deleteActiveSpoolDir()
        }
        invalidateQuotes()
    }

    fun enqueueUris(
        uris: List<Uri>,
        preferredKind: UploadAssetKind?,
        bvhOptions: BvhEncodeOptions,
        displayNames: List<String?> = emptyList(),
        stagedPaths: List<String?> = emptyList(),
        onBeforeEnqueue: () -> Unit = {},
    ) {
        if (uris.isEmpty()) return
        onBeforeEnqueue()
        invalidateQuotes()
        val activeCount = queue.count {
            it.status != BulkUploadItemStatus.UPLOADED && it.status != BulkUploadItemStatus.SKIPPED
        }
        val remainingSlots = (maxQueueItems - activeCount).coerceAtLeast(0)
        val startId = nextItemId
        nextItemId += uris.size
        val acceptedIndices = mutableListOf<Int>()
        val placeholders = uris.mapIndexed { idx, uri ->
            val itemId = startId + idx
            val providedName = displayNames.getOrNull(idx)?.takeIf { it.isNotBlank() }
            val fallbackName = providedName ?: defaultBulkAssetFileName(itemId)
            val stagedPath = stagedPaths.getOrNull(idx)
            if (idx < remainingSlots) {
                val _ = acceptedIndices.add(idx)
                BulkUploadItem(
                    id = itemId,
                    sourceUri = uri.toString(),
                    stagedFilePath = stagedPath,
                    fileName = fallbackName,
                    assetName = fallbackName.substringBeforeLast('.').ifBlank { fallbackName }.take(63),
                    status = BulkUploadItemStatus.PREPARING,
                )
            } else {
                if (!stagedPath.isNullOrBlank()) {
                    val _ = runCatching { File(stagedPath).delete() }
                }
                BulkUploadItem(
                    id = itemId,
                    sourceUri = uri.toString(),
                    stagedFilePath = null,
                    fileName = fallbackName,
                    assetName = fallbackName.substringBeforeLast('.').ifBlank { fallbackName }.take(63),
                    status = BulkUploadItemStatus.SKIPPED,
                    skipReason = ctx.getString(R.string.upload_bulk_queue_limit_reached, maxQueueItems),
                )
            }
        }
        queue = queue + placeholders
        if (acceptedIndices.isEmpty()) return

        val spoolDir = ensureSpoolDir()
        var jobRef: Job? = null
        val job = scope.launch {
            preparing = true
            try {
                for (idx in acceptedIndices) {
                    val itemId = startId + idx
                    if (queue.none { it.id == itemId }) continue
                    val spooledSoFar = currentSpooledBytes()
                    val outcome = ingestBulkUriToItem(
                        ctx = ctx,
                        audioTranscoder = audioTranscoder,
                        bvhOptions = bvhOptions,
                        itemId = itemId,
                        uri = uris[idx],
                        preferredKind = preferredKind,
                        overrideDisplayName = displayNames.getOrNull(idx),
                        stagedFilePath = stagedPaths.getOrNull(idx),
                        spoolPayload = { id, bytes ->
                            BulkUploadSpooler.writePayload(
                                spoolDir = spoolDir,
                                itemId = id,
                                payloadBytes = bytes,
                                currentSpooledBytes = spooledSoFar,
                                maxSpoolBytes = maxSpoolBytes,
                                minFreeSpaceBytes = minFreeSpaceBytes,
                                usableSpaceProvider = { usableSpaceProvider(spoolDir) },
                            )
                        },
                        deviceTier = host.deviceTierState.value,
                        imageEncodeOptions = J2kEncodeOptions(maxDimension = host.session.localTextures.maxDimension),
                    )
                    if (queue.any { it.id == itemId }) {
                        queue = queue.map { existing -> if (existing.id == itemId) outcome.item else existing }
                        outcome.thumbnail?.let { thumb -> thumbnails = thumbnails + (itemId to thumb) }
                    } else {
                        val _ = BulkUploadSpooler.deletePayloadFile(outcome.item.spooledPayloadPath)
                        outcome.thumbnail?.let { thumb -> if (!thumb.isRecycled) thumb.recycle() }
                    }
                }
            } finally {
                jobRef?.let { val _ = activeIngestJobs.remove(it) }
                preparing = activeIngestJobs.any { it.isActive }
            }
        }
        jobRef = job
        val _ = activeIngestJobs.add(job)
    }

    fun quoteAndConfirm(
        onlyFailed: Boolean,
        hasUploadCap: Boolean,
        isUploading: Boolean,
        assetDesc: String,
        targetFolderId: UUID?,
        resolvedDestLabel: String,
        permMask: Int? = null,
        balanceLinden: Int?,
        onStartUploading: () -> Unit,
        onFinishUploading: () -> Unit,
        onStatusNotice: (String?) -> Unit,
        onClearUploadError: () -> Unit,
        onReceiptAdded: (UploadedAssetReceipt) -> Unit,
    ) {
        if (!hasUploadCap || isUploading || preparing || quoteState is BatchUploadQuoteState.Quoting) return
        val targets = if (onlyFailed) {
            queue.filter { it.status == BulkUploadItemStatus.FAILED && it.isCompatible }
        } else {
            queue.filter { it.isUploadableNow }
        }
        if (targets.isEmpty()) return
        val targetIds = targets.map { it.id }.toSet()

        val maxConcurrency = bulkUploadConcurrencyForTier(host.deviceTierState.value)

        fun executeConfirmed(itemQuotes: Map<Int, AssetUploadQuote>) {
            // Real server quotes always carry a scope ID. Unbound synthetic quotes are only
            // supported by injected test upload collaborators; the live session rejects them.
            fun batchScopeIsCurrent(): Boolean = itemQuotes.values.all { quote ->
                quote.uploadScopeId == null || host.session.isAssetUploadQuoteCurrent(quote)
            }
            onClearUploadError()
            onStartUploading()
            val itemsToRun = queue.filter { it.id in targetIds && it.isUploadableNow }
            scope.launch {
                try {
                    val runResult = BulkUploadRunner.runSequentialBulkUpload(
                        items = itemsToRun,
                        initialQuotes = itemQuotes,
                        requestFreshQuote = { item ->
                            requestQuoteForBulkItem(host, ctx, item, assetDesc, targetFolderId, permMask)
                        },
                        confirmUpload = { quote, payload ->
                            confirmUpload(quote, payload)
                        },
                        loadPayload = { item ->
                            withContext(Dispatchers.IO) {
                                val spooledPath = item.spooledPayloadPath
                                if (!spooledPath.isNullOrBlank()) {
                                    BulkUploadSpooler.readPayload(spooledPath)
                                } else {
                                    item.payloadBytes
                                }
                            }
                        },
                        currentBalanceProvider = { host.session.balance.value ?: balanceLinden },
                        missingPayloadMessage = ctx.getString(R.string.upload_bulk_error_spool_missing),
                        missingQuoteMessage = ctx.getString(R.string.upload_bulk_error_quote_missing),
                        feeIncreasedMessage = ctx.getString(R.string.upload_bulk_error_fee_increased),
                        insufficientBalanceMessage = ctx.getString(R.string.upload_bulk_error_insufficient_balance),
                        maxConcurrency = maxConcurrency,
                        quoteChangedMessage = ctx.getString(R.string.commerce_upload_cta_get_fee_quote_first),
                        onItemUpdated = { itemId, newStatus, updatedQuote, assetId, errMsg ->
                            queue = queue.map { entry ->
                                if (entry.id == itemId) {
                                    entry.copy(
                                        status = newStatus,
                                        quote = updatedQuote ?: entry.quote,
                                        uploadedAssetId = assetId ?: entry.uploadedAssetId,
                                        errorMessage = errMsg,
                                    )
                                } else {
                                    entry
                                }
                            }
                        },
                        onProgress = { completed, total, currentName, succeeded, failed ->
                            quoteState = BatchUploadQuoteState.Uploading(
                                completed = completed,
                                total = total,
                                currentItemName = currentName,
                                succeededCount = succeeded,
                                failedCount = failed,
                            )
                        },
                        onItemUploaded = { uploadedItem, result ->
                            uploadedItem.stagedFilePath?.let { path -> val _ = runCatching { File(path).delete() } }
                            val _ = BulkUploadSpooler.deletePayloadFile(uploadedItem.spooledPayloadPath)
                            thumbnails[uploadedItem.id]?.let { bmp -> if (!bmp.isRecycled) bmp.recycle() }
                            thumbnails = thumbnails - uploadedItem.id
                            queue = queue.map { entry ->
                                if (entry.id == uploadedItem.id) {
                                    entry.copy(
                                        stagedFilePath = null,
                                        spooledPayloadPath = null,
                                        encodedByteSize = 0L,
                                        payloadBytes = null,
                                        inspection = entry.inspection?.let(AssetUploadLogic::stripEncodedBytes),
                                    )
                                } else {
                                    entry
                                }
                            }
                            if (batchScopeIsCurrent()) {
                                onReceiptAdded(
                                    UploadedAssetReceipt(
                                        kind = uploadedItem.kind ?: UploadAssetKind.IMAGE,
                                        name = uploadedItem.assetName,
                                        assetId = result.assetId,
                                        convertedFromCollada = false,
                                    ),
                                )
                            }
                        },
                    )
                    val foldersToSync = runResult.touchedFolderIds.filter { it != Messages.NULL_UUID }
                    if (foldersToSync.isNotEmpty() && batchScopeIsCurrent()) {
                        try {
                            syncFolders(foldersToSync)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                            // Keep optimistic inventory entries if batch folder sync transiently fails.
                        }
                    }
                    val summaryAfter = AssetUploadLogic.summarizeBulkQueue(queue)
                    quoteState = BatchUploadQuoteState.Completed(
                        succeededCount = runResult.succeededItemIds.size,
                        failedCount = runResult.failedItemErrors.size,
                        skippedCount = summaryAfter.skippedCount,
                    )
                    onStatusNotice(
                        ctx.getString(
                            R.string.upload_bulk_complete_notice,
                            runResult.succeededItemIds.size,
                            runResult.failedItemErrors.size,
                            summaryAfter.skippedCount,
                        ),
                    )
                    val noPendingUploadWork = summaryAfter.compatibleCount == 0 &&
                        summaryAfter.failedCount == 0 &&
                        summaryAfter.preparingCount == 0
                    if (noPendingUploadWork && queue.none { !it.stagedFilePath.isNullOrBlank() }) {
                        val dirToClean = batchDirPath
                        batchDirPath = null
                        if (!dirToClean.isNullOrBlank()) {
                            val _ = InboundShareStager.deleteBatchDirectory(dirToClean)
                        }
                    }
                    if (noPendingUploadWork && queue.none { !it.spooledPayloadPath.isNullOrBlank() }) {
                        deleteActiveSpoolDir()
                    }
                    if (batchScopeIsCurrent()) refreshBalance()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    quoteState = BatchUploadQuoteState.Failed(
                        message = err.message ?: ctx.getString(R.string.commerce_upload_error_quote_failed),
                        reason = UploadQuoteFailureReason.UploadFailed(err.message),
                    )
                } finally {
                    onFinishUploading()
                }
            }
        }

        fun openConfirmation(quoted: BatchUploadQuoteState.Quoted) {
            val currentBal = host.session.balance.value ?: balanceLinden
            if (AssetUploadLogic.validateUploadFeeBalance(quoted.totalPriceLinden, currentBal) !is PaymentValidationResult.Valid) {
                quoteState = quoted
                return
            }
            val targetItems = queue.filter { it.id in targetIds && it.isUploadableNow }
            val breakdown = AssetUploadLogic.formatBulkTypeBreakdown(targetItems) { it.shortLabelLocalized(ctx) }
            quoteState = BatchUploadQuoteState.Confirming(
                itemQuotes = quoted.itemQuotes,
                totalPriceLinden = quoted.totalPriceLinden,
                compatibleCount = quoted.compatibleCount,
            )
            host.openPaymentModal(
                PaymentTarget.BulkAssetUploadFee(
                    itemCount = quoted.compatibleCount,
                    assetTypeBreakdown = breakdown,
                    totalFeeLinden = quoted.totalPriceLinden,
                    targetFolderName = resolvedDestLabel,
                    onConfirmUpload = { executeConfirmed(quoted.itemQuotes) },
                    onCancelUpload = {
                        quoteState = AssetUploadLogic.transitionBatchAfterCancel(quoteState)
                        onStatusNotice(ctx.getString(R.string.commerce_upload_notice_cancelled))
                    },
                ),
            )
        }

        if (!onlyFailed) {
            val existingQuoted = quoteState as? BatchUploadQuoteState.Quoted
            if (existingQuoted != null && targets.all { existingQuoted.itemQuotes[it.id] != null }) {
                openConfirmation(existingQuoted)
                return
            }
        }

        onClearUploadError()
        onStatusNotice(null)
        quoteState = BatchUploadQuoteState.Quoting(completed = 0, total = targets.size)
        scope.launch {
            try {
                val quotedState = fetchBatchQuotesSequentially(
                    host = host,
                    ctx = ctx,
                    targets = targets,
                    description = assetDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = permMask,
                    maxConcurrency = maxConcurrency,
                    onItemQuoting = { id ->
                        queue = queue.map { entry ->
                            if (entry.id == id) entry.copy(status = BulkUploadItemStatus.QUOTING, errorMessage = null) else entry
                        }
                    },
                    onItemQuoted = { id, quote, completed, total ->
                        queue = queue.map { entry ->
                            if (entry.id == id) entry.copy(status = BulkUploadItemStatus.QUOTED, quote = quote) else entry
                        }
                        quoteState = BatchUploadQuoteState.Quoting(completed = completed, total = total)
                    },
                )
                quoteState = quotedState
                openConfirmation(quotedState)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                queue = queue.map { entry ->
                    if (entry.status == BulkUploadItemStatus.QUOTING) entry.copy(status = BulkUploadItemStatus.READY) else entry
                }
                quoteState = BatchUploadQuoteState.Failed(
                    message = err.message ?: ctx.getString(R.string.commerce_upload_error_quote_failed),
                    reason = UploadQuoteFailureReason.QuoteFetchFailed(err.message),
                )
            }
        }
    }
}

private fun defaultBulkAssetFileName(id: Int): String = "asset_$id"
