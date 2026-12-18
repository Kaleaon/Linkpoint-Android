package app.linkpoint.viewer.lens

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ViewerUriAction
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VisualLensScannerTest {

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

        val result = scanner.analyzeBitmap(
            bitmap = bitmap,
            sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
            fallbackReason = VisualLensFallbackReason.NONE,
            recycleBitmapOnFinish = true,
        )

        assertTrue(bitmap.isRecycled)
        assertEquals(VisualLensSourceKind.PRIM_TEXTURE, result.sourceKind)
        assertEquals("Welcome to secondlife://Sandbox/64/64/25", result.extractedText)
        assertEquals(listOf("https://linkpoint.app/guide"), result.qrPayloads)
        assertEquals(2, result.actionItems.size)
        assertTrue((result.actionItems[0] as VisualLensActionItem.ViewerUri).action is ViewerUriAction.WebUrl)
        assertTrue((result.actionItems[1] as VisualLensActionItem.ViewerUri).action is ViewerUriAction.Teleport)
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
}
