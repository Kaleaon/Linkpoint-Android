package app.linkpoint.viewer.lens

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ViewerUriAction
import app.linkpoint.viewer.ui.qr.GmsAvailabilityChecker
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VisualLensScannerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun extractActions_parsesQrAndOcrSlurlsWebLinksAndPairingWithDeduplication() {
        val ocrText = """
            Grand Opening Tonight!
            Teleport: secondlife://Ahern/128/128/25
            Visit https://example.org/events and hop://osgrid.org:8002/Wright%20Plaza/128/128/25
            Duplicate: secondlife://Ahern/128/128/25
        """.trimIndent()
        val pairingUri = PairingPayloadCodec.encodeLocalRegion(
            loginUrl = "http://192.168.1.50:9000/",
            inviteCode = "INVITE-42",
            label = "HomeSim",
        )!!
        val qrPayloads = listOf(
            "secondlife://Ahern/128/128/25",
            pairingUri,
            "EVENT-PASS-42",
        )

        val actions = VisualLensLinkExtractor.extractActions(ocrText, qrPayloads)

        // Expected order: QR SLURL (deduplicated against OCR), QR LocalRegion pairing, Plain QR,
        // then OCR WebUrl and OCR hop:// Teleport.
        assertEquals(5, actions.size)

        val first = actions[0] as VisualLensActionItem.ViewerUri
        assertTrue(first.fromQr)
        assertTrue(first.action is ViewerUriAction.Teleport)
        assertEquals("Ahern", (first.action as ViewerUriAction.Teleport).destination.region)

        val second = actions[1] as VisualLensActionItem.Pairing
        assertTrue(second.payload is PairingPayload.LocalRegion)

        val third = actions[2] as VisualLensActionItem.PlainQr
        assertEquals("EVENT-PASS-42", third.text)

        val fourth = actions[3] as VisualLensActionItem.ViewerUri
        assertFalse(fourth.fromQr)
        assertTrue(fourth.action is ViewerUriAction.WebUrl)
        assertEquals("example.org", (fourth.action as ViewerUriAction.WebUrl).host)

        val fifth = actions[4] as VisualLensActionItem.ViewerUri
        assertFalse(fifth.fromQr)
        assertTrue(fifth.action is ViewerUriAction.Teleport)
        assertEquals("Wright Plaza", (fifth.action as ViewerUriAction.Teleport).destination.region)
    }

    @Test
    fun analyzeBitmap_mergesConcurrentOcrAndQrAndRecyclesOwnedBitmap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { "Welcome to secondlife://Sandbox/64/64/25" },
            qrEngine = VisualLensQrEngine { "https://linkpoint.app/guide" },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val content = outcome as VisualLensScanOutcome.Content
        assertTrue(content.failedEngines.isEmpty())
        val result = content.result
        assertEquals(VisualLensSourceKind.PRIM_TEXTURE, result.sourceKind)
        assertEquals("Welcome to secondlife://Sandbox/64/64/25", result.extractedText)
        assertEquals(listOf("https://linkpoint.app/guide"), result.qrPayloads)
        assertEquals(2, result.actionItems.size)
        assertTrue((result.actionItems[0] as VisualLensActionItem.ViewerUri).action is ViewerUriAction.WebUrl)
        assertTrue((result.actionItems[1] as VisualLensActionItem.ViewerUri).action is ViewerUriAction.Teleport)
    }

    @Test
    fun analyzeBitmap_returnsFailureWhenBothOcrAndQrThrowAndRecyclesBitmap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { throw IllegalStateException("OCR failure") },
            qrEngine = VisualLensQrEngine { throw IllegalStateException("QR failure") },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
            fallbackReason = VisualLensFallbackReason.TEXTURE_FETCH_FAILED,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val failure = outcome as VisualLensScanOutcome.Failure
        assertEquals(VisualLensSourceKind.VIEWPORT_CROP, failure.sourceKind)
        assertEquals(VisualLensFallbackReason.TEXTURE_FETCH_FAILED, failure.fallbackReason)
        assertEquals(setOf(VisualLensEngineFailure.OCR, VisualLensEngineFailure.QR), failure.failedEngines)
        val state = failure.toScanState() as VisualLensScanState.Error
        assertEquals(VisualLensScanFailureReason.ENGINES_FAILED, state.reason)
    }

    @Test
    fun analyzeBitmap_returnsPartialContentWhenOcrThrowsAndQrSucceeds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { throw RuntimeException("OCR crashed") },
            qrEngine = VisualLensQrEngine { "https://linkpoint.app/qr" },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val content = outcome as VisualLensScanOutcome.Content
        assertEquals(setOf(VisualLensEngineFailure.OCR), content.failedEngines)
        assertEquals("", content.result.extractedText)
        assertEquals(listOf("https://linkpoint.app/qr"), content.result.qrPayloads)
        assertEquals(1, content.result.actionItems.size)
    }

    @Test
    fun analyzeBitmap_returnsPartialContentWhenQrThrowsAndOcrSucceeds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { "Gallery Opening" },
            qrEngine = VisualLensQrEngine { throw RuntimeException("QR crashed") },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val content = outcome as VisualLensScanOutcome.Content
        assertEquals(setOf(VisualLensEngineFailure.QR), content.failedEngines)
        assertEquals("Gallery Opening", content.result.extractedText)
        assertTrue(content.result.qrPayloads.isEmpty())
    }

    @Test
    fun analyzeBitmap_returnsEmptyWhenBothEnginesReturnNoContent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { "   " },
            qrEngine = VisualLensQrEngine { null },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val empty = outcome as VisualLensScanOutcome.Empty
        assertTrue(empty.failedEngines.isEmpty())
    }

    @Test
    fun analyzeBitmap_returnsEmptyWithFailedEngineWhenOneThrowsAndOtherIsEmpty() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine { throw RuntimeException("OCR unavailable") },
            qrEngine = VisualLensQrEngine { null },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        val empty = outcome as VisualLensScanOutcome.Empty
        assertEquals(setOf(VisualLensEngineFailure.OCR), empty.failedEngines)
    }

    @Test
    fun analyzeBitmap_recyclesTemporaryBitmapOnCoroutineCancellation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val ocrStarted = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<String>()

        val scanner = VisualLensScanner(
            ocrEngine = VisualLensOcrEngine {
                val _ = ocrStarted.complete(Unit)
                neverCompletes.await()
            },
            qrEngine = VisualLensQrEngine {
                neverCompletes.await()
            },
            workerDispatcher = dispatcher,
        )

        val job = launch(dispatcher) {
            val _ = scanner.analyzeBitmap(
                bitmap = bitmap,
                sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                fallbackReason = VisualLensFallbackReason.SHARED_MEDIA_FACE,
                recycleBitmapOnFinish = true,
            )
        }

        ocrStarted.await()
        assertFalse(bitmap.isRecycled)

        job.cancel()
        advanceUntilIdle()

        assertTrue(bitmap.isRecycled)
    }

    @Test
    fun mlKitOcrEngine_reportsUnavailableWhenPlayServicesMissingAndVisualLensStillDecodesQr() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        var recognizerCreated = false
        val ocrEngine = MlKitVisualLensOcrEngine(
            context = context,
            ioDispatcher = dispatcher,
            gmsAvailabilityChecker = GmsAvailabilityChecker { false },
            recognizerFactory = {
                recognizerCreated = true
                error("TextRecognizer must not be initialized when Play Services is unavailable")
            },
        )
        val scanner = VisualLensScanner(
            ocrEngine = ocrEngine,
            qrEngine = VisualLensQrEngine { "secondlife://Ahern/128/128/25" },
            workerDispatcher = dispatcher,
        )

        val outcome = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            recycleBitmapOnFinish = true,
        )

        assertFalse(recognizerCreated)
        assertTrue(bitmap.isRecycled)
        val content = outcome as VisualLensScanOutcome.Content
        assertEquals(setOf(VisualLensEngineFailure.OCR_UNAVAILABLE), content.failedEngines)
        assertEquals("", content.result.extractedText)
        assertEquals(listOf("secondlife://Ahern/128/128/25"), content.result.qrPayloads)
        assertEquals(1, content.result.actionItems.size)
        ocrEngine.close()
    }

    @Test
    fun mlKitOcrEngine_returnsRecognizedTextWhenPlayServicesAndModuleAvailable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        var processCalls = 0
        var closed = false
        val fakeRecognizer = Proxy.newProxyInstance(
            TextRecognizer::class.java.classLoader,
            arrayOf(TextRecognizer::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "close" -> {
                    closed = true
                    null
                }

                else -> null
            }
        } as TextRecognizer

        val ocrEngine = MlKitVisualLensOcrEngine(
            context = context,
            ioDispatcher = dispatcher,
            gmsAvailabilityChecker = GmsAvailabilityChecker { true },
            recognizerFactory = { fakeRecognizer },
            moduleAvailabilityChecker = { _, _ -> true },
            processBitmap = { _, _ ->
                processCalls++
                Text("  Welcome to Ahern  ", emptyList<Text.TextBlock>())
            },
        )

        val recognized = ocrEngine.recognizeText(bitmap)

        assertEquals("Welcome to Ahern", recognized)
        assertEquals(1, processCalls)
        ocrEngine.close()
        assertTrue(closed)
        bitmap.recycle()
    }

    @Test
    fun mlKitOcrEngine_reportsUnavailableWhenOptionalModuleUnavailableAndQrFindsNothing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        var processCalls = 0
        val fakeRecognizer = Proxy.newProxyInstance(
            TextRecognizer::class.java.classLoader,
            arrayOf(TextRecognizer::class.java),
        ) { _, _, _ -> null } as TextRecognizer

        val ocrEngine = MlKitVisualLensOcrEngine(
            context = context,
            ioDispatcher = dispatcher,
            gmsAvailabilityChecker = GmsAvailabilityChecker { true },
            recognizerFactory = { fakeRecognizer },
            moduleAvailabilityChecker = { _, _ -> false },
            processBitmap = { _, _ ->
                processCalls++
                Text("Should not run", emptyList<Text.TextBlock>())
            },
        )

        val outcome = VisualLensScanner(
            ocrEngine = ocrEngine,
            qrEngine = VisualLensQrEngine { null },
            workerDispatcher = dispatcher,
        ).analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(outcome is VisualLensScanOutcome.Empty)
        assertEquals(setOf(VisualLensEngineFailure.OCR_UNAVAILABLE), (outcome as VisualLensScanOutcome.Empty).failedEngines)
        assertEquals(0, processCalls)
        assertTrue(bitmap.isRecycled)
        ocrEngine.close()
    }

    @Test
    fun mlKitOcrEngine_reportsUnavailableWhenProcessThrowsMlKitUnavailable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bitmap = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val fakeRecognizer = Proxy.newProxyInstance(
            TextRecognizer::class.java.classLoader,
            arrayOf(TextRecognizer::class.java),
        ) { _, _, _ -> null } as TextRecognizer

        val ocrEngine = MlKitVisualLensOcrEngine(
            context = context,
            ioDispatcher = dispatcher,
            gmsAvailabilityChecker = GmsAvailabilityChecker { true },
            recognizerFactory = { fakeRecognizer },
            moduleAvailabilityChecker = { _, _ -> true },
            processBitmap = { _, _ ->
                throw MlKitException("Waiting for the text optional module to be downloaded.", MlKitException.UNAVAILABLE)
            },
        )

        val failure = runCatching { ocrEngine.recognizeText(bitmap) }.exceptionOrNull()

        assertTrue(failure is VisualLensOcrUnavailableException)
        ocrEngine.close()
        bitmap.recycle()
    }
}
