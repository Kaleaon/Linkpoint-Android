package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.PaymentValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID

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

    private fun isAuthorizedBulkRequote(approved: AssetUploadQuote, fresh: AssetUploadQuote): Boolean = fresh.uploadPrice in 0..approved.uploadPrice &&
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
        failureMessage: (Throwable) -> String = { defaultFailureMessage },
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
                                val missingReason = if (item.quote == null) missingQuoteMessage else quoteChangedMessage
                                mutex.withLock {
                                    failedByIndex[index] = item.id to missingReason
                                    failedCount++
                                    completedCount++
                                    onItemUpdated(
                                        item.id,
                                        BulkUploadItemStatus.FAILED,
                                        null,
                                        null,
                                        missingReason,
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
                            // Raw exception text must not reach the UI (UiErrorMapping guardrail);
                            // the caller supplies the localized failure message.
                            val message = failureMessage(err)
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
