@file:Suppress("ktlint:standard:filename")

package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.SplitSoundChunk
import app.linkpoint.core.audio.StagedWavSoundChunk
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.InboundShareStager
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.WeakHashMap

/**
 * UI callbacks invoked by [BulkUploadController] during bulk quote and upload execution.
 * Rebound on each composition of [AssetUploadScreen] so recreated UI receives callbacks
 * instead of stale lambdas from a disposed Activity.
 */
internal data class BulkUploadUiCallbacks(
    val onStartUploading: () -> Unit = {},
    val onFinishUploading: () -> Unit = {},
    val onStatusNotice: (String?) -> Unit = {},
    val onClearUploadError: () -> Unit = {},
    val onReceiptAdded: (UploadedAssetReceipt) -> Unit = {},
)

/**
 * Host-keyed retention store for [BulkUploadController] so staged bulk upload queues,
 * in-flight ingest jobs, and disk spool/share directories survive Activity recreation.
 * Keyed weakly by [ViewerHost] to avoid retaining test hosts.
 */
internal object BulkUploadControllerStore {
    private val lock = Any()
    private val controllers = WeakHashMap<ViewerHost, BulkUploadController>()

    fun getOrCreate(
        host: ViewerHost,
        context: Context,
        audioTranscoder: AudioUploadTranscoder,
    ): BulkUploadController = synchronized(lock) {
        controllers.getOrPut(host) {
            val appContext = context.applicationContext ?: context
            val retainedScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            BulkUploadController(
                host = host,
                ctx = appContext,
                scope = retainedScope,
                audioTranscoder = audioTranscoder,
                ownsScope = true,
            )
        }
    }

    fun peek(host: ViewerHost): BulkUploadController? = synchronized(lock) {
        controllers[host]
    }

    fun dispose(host: ViewerHost) {
        val controller = synchronized(lock) {
            controllers.remove(host)
        } ?: return
        controller.dispose()
    }

    fun dispose(host: ViewerHost, controller: BulkUploadController) {
        synchronized(lock) {
            if (controllers[host] === controller) {
                val _ = controllers.remove(host)
            }
        }
        controller.dispose()
    }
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
    private val ownsScope: Boolean = false,
) {
    var queue by mutableStateOf<List<BulkUploadItem>>(emptyList())
    var thumbnails by mutableStateOf<Map<Int, Bitmap>>(emptyMap())
    var nextItemId by mutableIntStateOf(1)
    var preparing by mutableStateOf(false)
    var quoteState by mutableStateOf<BatchUploadQuoteState>(BatchUploadQuoteState.Idle)
    private var batchDirPathState by mutableStateOf<String?>(null)
    var batchDirPath: String?
        get() = batchDirPathState
        set(value) {
            val prev = batchDirPathState
            batchDirPathState = value
            if (!value.isNullOrBlank()) {
                host.activeBulkUploadBatchDirPath = value
            } else if (host.activeBulkUploadBatchDirPath == prev) {
                host.activeBulkUploadBatchDirPath = null
            }
        }
    var spoolDirPath by mutableStateOf<String?>(null)
        private set

    @Volatile
    private var uiCallbacks: BulkUploadUiCallbacks? = null

    private val activeIngestJobs = mutableListOf<Job>()

    internal val isScopeActive: Boolean
        get() = scope.isActive

    fun bindUiCallbacks(callbacks: BulkUploadUiCallbacks) {
        uiCallbacks = callbacks
    }

    fun unbindUiCallbacks(expected: BulkUploadUiCallbacks) {
        if (uiCallbacks === expected) {
            uiCallbacks = null
        }
    }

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
        queue.forEach { entry ->
            val _ = SoundStudioChunkStager.deleteStagedFile(entry.stagedFilePath)
        }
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

    /** Release all active spool files, staged batch files, thumbnails, and owned scope when disposed. */
    fun dispose() {
        clear()
        uiCallbacks = null
        if (ownsScope) {
            scope.cancel()
        }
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
        val _ = SoundStudioChunkStager.deleteStagedFile(removed?.stagedFilePath)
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
                val _ = SoundStudioChunkStager.deleteStagedFile(stagedPath)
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
                        val _ = SoundStudioChunkStager.deleteStagedFile(outcome.item.stagedFilePath)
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

    /**
     * Enqueues pre-staged WAV sound chunks streamed from the Waveform Sound Studio into the bulk
     * upload queue so residents receive itemized L$ quotes per chunk without holding PCM or WAV
     * byte arrays in memory.
     */
    @JvmName("enqueueStagedSoundChunks")
    fun enqueueSoundChunks(
        chunks: List<StagedWavSoundChunk>,
        bvhOptions: BvhEncodeOptions,
        onBeforeEnqueue: () -> Unit = {},
    ) {
        if (chunks.isEmpty()) return
        chunks.forEach { chunk ->
            SoundStudioChunkStager.registerActivePath(chunk.filePath)
        }
        enqueueUris(
            uris = chunks.map { Uri.fromFile(File(it.filePath)) },
            preferredKind = UploadAssetKind.SOUND,
            bvhOptions = bvhOptions,
            displayNames = chunks.map { "${it.plan.suggestedName}.wav" },
            stagedPaths = chunks.map { it.filePath },
            onBeforeEnqueue = onBeforeEnqueue,
        )
    }

    /**
     * Transcodes pre-sliced sound chunks from the Waveform Sound Studio directly in memory into
     * [BulkUploadSpooler] so residents receive itemized L$ quotes per chunk without staging raw
     * WAV files on disk.
     */
    fun enqueueSoundChunks(
        chunks: List<SplitSoundChunk>,
        @Suppress("UNUSED_PARAMETER") bvhOptions: BvhEncodeOptions = BvhEncodeOptions(),
        onBeforeEnqueue: () -> Unit = {},
    ) {
        if (chunks.isEmpty()) return
        onBeforeEnqueue()
        invalidateQuotes()
        val activeCount = queue.count {
            it.status != BulkUploadItemStatus.UPLOADED && it.status != BulkUploadItemStatus.SKIPPED
        }
        val remainingSlots = (maxQueueItems - activeCount).coerceAtLeast(0)
        val startId = nextItemId
        nextItemId += chunks.size
        val acceptedIndices = mutableListOf<Int>()
        val placeholders = chunks.mapIndexed { idx, chunk ->
            val itemId = startId + idx
            val suggestedName = chunk.plan.suggestedName.ifBlank { defaultBulkAssetFileName(itemId) }
            val fileName = "$suggestedName.wav"
            val assetName = suggestedName.take(63)
            val sourceUri = "sound-studio://${chunk.plan.index}/$suggestedName"
            if (idx < remainingSlots) {
                val _ = acceptedIndices.add(idx)
                BulkUploadItem(
                    id = itemId,
                    sourceUri = sourceUri,
                    stagedFilePath = null,
                    fileName = fileName,
                    assetName = assetName,
                    kind = UploadAssetKind.SOUND,
                    status = BulkUploadItemStatus.PREPARING,
                )
            } else {
                BulkUploadItem(
                    id = itemId,
                    sourceUri = sourceUri,
                    stagedFilePath = null,
                    fileName = fileName,
                    assetName = assetName,
                    kind = UploadAssetKind.SOUND,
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
                    val chunk = chunks[idx]
                    val suggestedName = chunk.plan.suggestedName.ifBlank { defaultBulkAssetFileName(itemId) }
                    val fileName = "$suggestedName.wav"
                    val sourceUri = "sound-studio://${chunk.plan.index}/$suggestedName"
                    val spooledSoFar = currentSpooledBytes()
                    val outcome = ingestBulkSoundBytesToItem(
                        ctx = ctx,
                        audioTranscoder = audioTranscoder,
                        itemId = itemId,
                        rawBytes = chunk.wavBytes,
                        fileName = fileName,
                        sourceUri = sourceUri,
                        stagedFilePath = null,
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
                    )
                    if (queue.any { it.id == itemId }) {
                        queue = queue.map { existing -> if (existing.id == itemId) outcome.item else existing }
                    } else {
                        val _ = BulkUploadSpooler.deletePayloadFile(outcome.item.spooledPayloadPath)
                        if (spoolDirPath != spoolDir.absolutePath && spoolDir.listFiles().orEmpty().isEmpty()) {
                            val _ = runCatchingCancellable { spoolDir.delete() }
                        }
                    }
                }
            } finally {
                jobRef?.let { val _ = activeIngestJobs.remove(it) }
                preparing = activeIngestJobs.any { it.isActive }
            }
        }
        jobRef = job
        if (job.isActive) {
            val _ = activeIngestJobs.add(job)
        }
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
        if (!hasUploadCap ||
            isUploading ||
            preparing ||
            quoteState is BatchUploadQuoteState.Quoting ||
            quoteState is BatchUploadQuoteState.Uploading
        ) {
            return
        }
        val targets = if (onlyFailed) {
            queue.filter { it.status == BulkUploadItemStatus.FAILED && it.isCompatible }
        } else {
            queue.filter { it.isUploadableNow }
        }
        if (targets.isEmpty()) return
        uiCallbacks = BulkUploadUiCallbacks(
            onStartUploading = onStartUploading,
            onFinishUploading = onFinishUploading,
            onStatusNotice = onStatusNotice,
            onClearUploadError = onClearUploadError,
            onReceiptAdded = onReceiptAdded,
        )
        val targetIds = targets.map { it.id }.toSet()

        val maxConcurrency = bulkUploadConcurrencyForTier(host.deviceTierState.value)

        fun executeConfirmed(itemQuotes: Map<Int, AssetUploadQuote>) {
            // Real server quotes always carry a scope ID. Unbound synthetic quotes are only
            // supported by injected test upload collaborators; the live session rejects them.
            fun batchScopeIsCurrent(): Boolean = itemQuotes.values.all { quote ->
                quote.uploadScopeId == null || host.session.isAssetUploadQuoteCurrent(quote)
            }
            uiCallbacks?.onClearUploadError?.invoke()
            uiCallbacks?.onStartUploading?.invoke()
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
                        defaultFailureMessage = ctx.getString(R.string.upload_failed_generic),
                        missingPayloadMessage = ctx.getString(R.string.upload_bulk_error_spool_missing),
                        missingQuoteMessage = ctx.getString(R.string.upload_bulk_error_quote_missing),
                        feeIncreasedMessage = ctx.getString(R.string.upload_bulk_error_fee_increased),
                        insufficientBalanceMessage = ctx.getString(R.string.upload_bulk_error_insufficient_balance),
                        maxConcurrency = maxConcurrency,
                        failureMessage = { it.toUserFacingError(ctx, R.string.upload_failed_generic) },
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
                            val _ = SoundStudioChunkStager.deleteStagedFile(uploadedItem.stagedFilePath)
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
                                uiCallbacks?.onReceiptAdded?.invoke(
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
                    uiCallbacks?.onStatusNotice?.invoke(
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
                        message = err.toUserFacingError(ctx, R.string.commerce_upload_error_quote_failed),
                        reason = UploadQuoteFailureReason.UploadFailed(),
                    )
                } finally {
                    uiCallbacks?.onFinishUploading?.invoke()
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
                        uiCallbacks?.onStatusNotice?.invoke(ctx.getString(R.string.commerce_upload_notice_cancelled))
                    },
                ),
            )
        }

        if (!onlyFailed) {
            val existingQuoted = quoteState as? BatchUploadQuoteState.Quoted
            if (existingQuoted != null && targets.all { existingQuoted.itemQuotes[it.id] != null }) {
                val allQuotesCurrent = targets.all { item ->
                    val quote = existingQuoted.itemQuotes.getValue(item.id)
                    quote.uploadScopeId == null || host.session.isAssetUploadQuoteCurrent(quote)
                }
                if (allQuotesCurrent) {
                    openConfirmation(existingQuoted)
                    return
                }
                invalidateQuotes()
            }
        }

        uiCallbacks?.onClearUploadError?.invoke()
        uiCallbacks?.onStatusNotice?.invoke(null)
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
                    message = err.toUserFacingError(ctx, R.string.commerce_upload_error_quote_failed),
                    reason = UploadQuoteFailureReason.QuoteFetchFailed(),
                )
            }
        }
    }
}

private fun defaultBulkAssetFileName(id: Int): String = "asset_$id"
