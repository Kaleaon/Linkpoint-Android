package app.linkpoint.viewer.lens

import android.content.Context
import android.graphics.Bitmap
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ui.qr.GmsAvailabilityChecker
import app.linkpoint.viewer.ui.qr.QrCodeCodec
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device OCR engine abstraction for [VisualLensScanner]. */
fun interface VisualLensOcrEngine {
    suspend fun recognizeText(bitmap: Bitmap): String
}

/** The optional OCR module cannot be used yet; this is not a successful empty scan. */
internal class VisualLensOcrUnavailableException(cause: Throwable? = null) : IllegalStateException("On-device OCR is unavailable", cause)

/** On-device QR decoding abstraction for [VisualLensScanner]. */
fun interface VisualLensQrEngine {
    suspend fun decodeQr(bitmap: Bitmap): String?
}

/**
 * Default on-device Latin OCR engine backed by unbundled Google Play Services ML Kit
 * (`com.google.android.gms:play-services-mlkit-text-recognition`).
 *
 * Runs strictly on-device without transmitting image pixels over the network. Reports an
 * unavailable engine on non-GMS devices or while the optional OCR module is not ready, so
 * the scanner can still present independent QR results without implying OCR succeeded.
 */
class MlKitVisualLensOcrEngine internal constructor(
    private val context: Context?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val gmsAvailabilityChecker: GmsAvailabilityChecker = GmsAvailabilityChecker.Default,
    private val recognizerFactory: () -> TextRecognizer = {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    },
    private val moduleAvailabilityChecker: suspend (Context, TextRecognizer) -> Boolean = ::ensureOptionalModuleAvailable,
    private val processBitmap: suspend (TextRecognizer, Bitmap) -> Text = { client, bmp ->
        client.process(InputImage.fromBitmap(bmp, 0)).awaitCancellable()
    },
) : VisualLensOcrEngine,
    Closeable {
    constructor(
        context: Context? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
        gmsAvailabilityChecker: GmsAvailabilityChecker = GmsAvailabilityChecker.Default,
    ) : this(
        context = context?.applicationContext ?: context,
        ioDispatcher = ioDispatcher,
        gmsAvailabilityChecker = gmsAvailabilityChecker,
        recognizerFactory = {
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        },
        moduleAvailabilityChecker = ::ensureOptionalModuleAvailable,
        processBitmap = { client, bmp ->
            client.process(InputImage.fromBitmap(bmp, 0)).awaitCancellable()
        },
    )

    private val lock = Any()
    private var recognizer: TextRecognizer? = null

    private fun getOrCreateRecognizer(): TextRecognizer = synchronized(lock) {
        recognizer ?: recognizerFactory().also {
            recognizer = it
        }
    }

    override suspend fun recognizeText(bitmap: Bitmap): String = withContext(ioDispatcher) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw IllegalArgumentException("Cannot run OCR on a recycled or empty bitmap")
        }
        val appContext = context
        if (appContext != null && !gmsAvailabilityChecker.isPlayServicesAvailable(appContext)) {
            throw VisualLensOcrUnavailableException()
        }
        try {
            val client = getOrCreateRecognizer()
            if (appContext != null && !moduleAvailabilityChecker(appContext, client)) {
                throw VisualLensOcrUnavailableException()
            }
            val result = processBitmap(client, bitmap)
            result.text.trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: MlKitException) {
            if (e.errorCode == MlKitException.UNAVAILABLE) {
                throw VisualLensOcrUnavailableException(e)
            } else {
                throw e
            }
        } catch (e: ApiException) {
            throw VisualLensOcrUnavailableException(e)
        }
    }

    override fun close() {
        val current = synchronized(lock) {
            recognizer.also { recognizer = null }
        }
        val _ = runCatching { current?.close() }
    }
}

/** Default offline QR decoder backed by `zxing:core` via [QrCodeCodec.decodeQrFromBitmap]. */
class ZxingVisualLensQrEngine(
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : VisualLensQrEngine {
    override suspend fun decodeQr(bitmap: Bitmap): String? = withContext(workerDispatcher) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            throw IllegalArgumentException("Cannot decode QR from a recycled or empty bitmap")
        }
        QrCodeCodec.decodeQrFromBitmap(bitmap)?.trim()?.takeIf { it.isNotEmpty() }
    }
}

/**
 * Extracts and deduplicates actionable SLURLs, web links, pairing payloads, and plain QR values
 * from OCR text and decoded QR strings using [SlurlParser] and [PairingPayloadCodec].
 */
object VisualLensLinkExtractor {
    fun extractActions(
        ocrText: String,
        qrPayloads: List<String>,
    ): List<VisualLensActionItem> {
        val actions = ArrayList<VisualLensActionItem>()
        val seenUris = LinkedHashSet<String>()

        for (rawQr in qrPayloads) {
            val trimmed = rawQr.trim()
            if (trimmed.isEmpty()) continue
            val normalizedKey = trimmed.lowercase()
            if (!seenUris.add(normalizedKey)) continue

            when (val pairing = PairingPayloadCodec.parse(trimmed)) {
                is PairingPayload.Slurl -> {
                    actions += VisualLensActionItem.ViewerUri(
                        rawUri = trimmed,
                        action = pairing.action,
                        fromQr = true,
                    )
                }

                is PairingPayload.LocalRegion,
                is PairingPayload.McpClient,
                is PairingPayload.RoutineTrigger,
                is PairingPayload.RoutineRecipe,
                is PairingPayload.HopTour,
                is PairingPayload.ResidentPass,
                is PairingPayload.GroupInvite,
                is PairingPayload.PaymentRequest,
                -> {
                    actions += VisualLensActionItem.Pairing(
                        rawUri = trimmed,
                        payload = pairing,
                    )
                }

                null -> {
                    val parsedAction = SlurlParser.parseAction(trimmed)
                    if (parsedAction != null) {
                        actions += VisualLensActionItem.ViewerUri(
                            rawUri = trimmed,
                            action = parsedAction,
                            fromQr = true,
                        )
                    } else {
                        actions += VisualLensActionItem.PlainQr(text = trimmed)
                    }
                }
            }
        }

        if (ocrText.isNotBlank()) {
            for (inlineLink in SlurlParser.extractInlineLinks(ocrText)) {
                val normalizedKey = inlineLink.rawUri.trim().lowercase()
                if (seenUris.add(normalizedKey)) {
                    actions += VisualLensActionItem.ViewerUri(
                        rawUri = inlineLink.rawUri.trim(),
                        action = inlineLink.action,
                        fromQr = false,
                    )
                }
            }
        }

        return actions
    }
}

/**
 * Runs on-device OCR and QR decoding concurrently off the main and render threads, merging
 * recognized text, QR payloads, and parsed link actions into a single [VisualLensScanResult].
 */
class VisualLensScanner(
    private val ocrEngine: VisualLensOcrEngine,
    private val qrEngine: VisualLensQrEngine,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    /**
     * Analyzes [bitmap] concurrently with [ocrEngine] and [qrEngine], reporting partial or full
     * non-cancellation engine failures in a typed [VisualLensScanOutcome].
     *
     * When [recycleBitmapOnFinish] is `true`, [bitmap] is deterministically recycled in a
     * `finally` block on normal completion, exception, or coroutine cancellation.
     */
    suspend fun analyzeBitmap(
        bitmap: Bitmap,
        sourceKind: VisualLensSourceKind,
        fallbackReason: VisualLensFallbackReason = VisualLensFallbackReason.NONE,
        recycleBitmapOnFinish: Boolean = false,
    ): VisualLensScanOutcome {
        try {
            return withContext(workerDispatcher) {
                coroutineScope {
                    val ocrDeferred = async {
                        try {
                            Result.success(ocrEngine.recognizeText(bitmap).trim())
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                    val qrDeferred = async {
                        try {
                            Result.success(qrEngine.decodeQr(bitmap)?.trim()?.takeIf { it.isNotEmpty() })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }

                    val ocrOutcome = ocrDeferred.await()
                    val qrOutcome = qrDeferred.await()
                    val failedEngines = buildSet {
                        if (ocrOutcome.isFailure) {
                            val _ = add(
                                if (ocrOutcome.exceptionOrNull() is VisualLensOcrUnavailableException) {
                                    VisualLensEngineFailure.OCR_UNAVAILABLE
                                } else {
                                    VisualLensEngineFailure.OCR
                                },
                            )
                        }
                        if (qrOutcome.isFailure) {
                            val _ = add(VisualLensEngineFailure.QR)
                        }
                    }
                    if (ocrOutcome.isFailure && qrOutcome.isFailure) {
                        return@coroutineScope VisualLensScanOutcome.Failure(
                            sourceKind = sourceKind,
                            fallbackReason = fallbackReason,
                            failedEngines = failedEngines,
                        )
                    }

                    val ocrText = ocrOutcome.getOrDefault("")
                    val qrPayloads = listOfNotNull(qrOutcome.getOrNull())
                    val actions = VisualLensLinkExtractor.extractActions(
                        ocrText = ocrText,
                        qrPayloads = qrPayloads,
                    )

                    val result = VisualLensScanResult(
                        extractedText = ocrText,
                        qrPayloads = qrPayloads,
                        actionItems = actions,
                        sourceKind = sourceKind,
                        fallbackReason = fallbackReason,
                    )
                    if (result.hasAnyContent) {
                        VisualLensScanOutcome.Content(
                            result = result,
                            failedEngines = failedEngines,
                        )
                    } else {
                        VisualLensScanOutcome.Empty(
                            sourceKind = sourceKind,
                            fallbackReason = fallbackReason,
                            failedEngines = failedEngines,
                        )
                    }
                }
            }
        } finally {
            if (recycleBitmapOnFinish && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }
}

private suspend fun ensureOptionalModuleAvailable(
    context: Context,
    moduleApi: OptionalModuleApi,
): Boolean = try {
    val moduleInstallClient = ModuleInstall.getClient(context)
    val availability = moduleInstallClient.areModulesAvailable(moduleApi).awaitCancellable()
    if (availability.areModulesAvailable()) {
        true
    } else {
        val request = ModuleInstallRequest.newBuilder()
            .addApi(moduleApi)
            .build()
        val installResponse = moduleInstallClient.installModules(request).awaitCancellable()
        installResponse.areModulesAlreadyInstalled()
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

private suspend fun <T> Task<T>.awaitCancellable(): T = suspendCancellableCoroutine { cont ->
    val _ = addOnSuccessListener { result ->
        if (cont.isActive) {
            cont.resume(result)
        }
    }
    val _ = addOnFailureListener { error ->
        if (cont.isActive) {
            cont.resumeWithException(error)
        }
    }
    val _ = addOnCanceledListener {
        val _ = cont.cancel()
    }
}
