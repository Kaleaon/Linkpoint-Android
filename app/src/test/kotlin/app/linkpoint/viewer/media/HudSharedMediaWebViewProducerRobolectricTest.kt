package app.linkpoint.viewer.media

import android.app.Activity
import android.graphics.Bitmap
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class HudSharedMediaWebViewProducerRobolectricTest {

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun androidOffscreenSurfaceCreatesGuardedWebViewReusesArgb8888BitmapAndSubmitsValidFrames() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            val hudId = UUID.randomUUID()
            val entry = MediaEntry(
                homeUrl = "https://example.com/hud",
                currentUrl = "https://example.com/hud",
                autoPlay = true,
                autoLoop = true,
                widthPx = 64,
                heightPx = 32,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 700L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(entry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(hudId, 0)
            session.playObjectMedia(hudId, 0)

            val createdWebViews = mutableListOf<WebView>()
            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = app,
                        initialWidth = width,
                        initialHeight = height,
                        onRenderProcessGone = onCrash,
                        webViewFactory = { ctx ->
                            WebViewLocaleGuard.createWebView(ctx).also { createdWebViews += it }
                        },
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            // First capture creates WebView via WebViewLocaleGuard, draws into ARGB_8888 Bitmap, submits frame.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdWebViews.size)
            val webView = createdWebViews.single()
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, webView.settings.mixedContentMode)
            assertFalse(webView.settings.allowFileAccess)
            assertFalse(webView.settings.allowContentAccess)

            val surface = createdSurfaces.single()
            val firstBitmap = surface.reusableBitmap
            assertNotNull(firstBitmap)
            assertEquals(Bitmap.Config.ARGB_8888, firstBitmap!!.config)
            assertEquals(64, firstBitmap.width)
            assertEquals(32, firstBitmap.height)

            val firstDrained = session.drainMediaFrames()
            assertEquals(1, firstDrained.size)
            val frame = firstDrained.single().frame
            assertTrue(frame.isValid)
            assertEquals(64, frame.textureWidth)
            assertEquals(32, frame.textureHeight)
            assertEquals(64 * 32 * 4, frame.rgba.size)

            // Second capture at same size reuses the exact same Bitmap instance.
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertSame(firstBitmap, surface.reusableBitmap)
            val _ = session.drainMediaFrames()

            // Resize recycles previous Bitmap and allocates a new ARGB_8888 Bitmap on next capture.
            surface.resize(32, 32)
            assertTrue(firstBitmap.isRecycled)
            val resizedRgba = surface.captureRgba(0xFFFFFFFF.toInt())
            assertNotNull(resizedRgba)
            assertEquals(32 * 32 * 4, resizedRgba!!.size)
            val secondBitmap = surface.reusableBitmap
            assertNotNull(secondBitmap)
            assertNotSame(firstBitmap, secondBitmap)
            assertEquals(Bitmap.Config.ARGB_8888, secondBitmap!!.config)

            // Dispose destroys WebView surface and recycles Bitmap cleanly.
            producer.dispose()
            assertTrue(surface.isDestroyed)
            assertTrue(secondBitmap.isRecycled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun androidOffscreenSurfaceAttachesToActivityHostUsesSoftwareLayerResizesLayoutParamsAndDetachesOnClearAndDispose() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val hostContainer = FrameLayout(activity)
        activity.setContentView(hostContainer)
        assertTrue(hostContainer.isAttachedToWindow)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            val hudId = UUID.randomUUID()
            val entry = MediaEntry(
                homeUrl = "https://example.com/hud-attached",
                currentUrl = "https://example.com/hud-attached",
                autoPlay = true,
                autoLoop = true,
                widthPx = 64,
                heightPx = 32,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 701L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(entry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(hudId, 0)
            session.playObjectMedia(hudId, 0)

            val createdWebViews = mutableListOf<WebView>()
            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 2_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = activity,
                        initialWidth = width,
                        initialHeight = height,
                        hostContainer = hostContainer,
                        onRenderProcessGone = onCrash,
                        webViewFactory = { ctx ->
                            WebViewLocaleGuard.createWebView(ctx).also { createdWebViews += it }
                        },
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            // Polling attaches WebView to the Activity-backed hostContainer with software rendering.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdWebViews.size)
            val firstWebView = createdWebViews.single()
            val firstSurface = createdSurfaces.single()
            assertSame(hostContainer, firstWebView.parent)
            assertEquals(1, hostContainer.childCount)
            assertTrue(firstWebView.isAttachedToWindow)
            assertEquals(View.LAYER_TYPE_SOFTWARE, firstWebView.layerType)
            assertFalse(firstWebView.isFocusable)
            assertFalse(firstWebView.isFocusableInTouchMode)
            assertEquals(
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,
                firstWebView.importantForAccessibility,
            )
            assertNotNull(firstWebView.layoutParams)
            assertEquals(64, firstWebView.layoutParams.width)
            assertEquals(32, firstWebView.layoutParams.height)
            val _ = session.drainMediaFrames()

            // Resize updates layoutParams so parent layout passes preserve texture dimensions.
            firstSurface.resize(48, 24)
            assertEquals(48, firstWebView.layoutParams.width)
            assertEquals(24, firstWebView.layoutParams.height)
            assertNotNull(firstSurface.captureRgba(0xFF000000.toInt()))

            // If detached from the host container while hostContainer is set, captureRgba returns null.
            hostContainer.removeView(firstWebView)
            assertFalse(firstWebView.isAttachedToWindow)
            assertNull(firstSurface.captureRgba(0xFF000000.toInt()))
            hostContainer.addView(firstWebView, firstWebView.layoutParams)
            assertTrue(firstWebView.isAttachedToWindow)
            assertNotNull(firstSurface.captureRgba(0xFF000000.toInt()))

            // clear() pauses, detaches from hostContainer, and destroys pooled views.
            producer.clear()
            assertTrue(firstSurface.isDestroyed)
            assertEquals(0, hostContainer.childCount)
            assertNull(firstWebView.parent)

            // Subsequent poll recreates and attaches a fresh WebView, and dispose() detaches it cleanly.
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(2, createdWebViews.size)
            val secondWebView = createdWebViews.last()
            val secondSurface = createdSurfaces.last()
            assertSame(hostContainer, secondWebView.parent)
            assertEquals(1, hostContainer.childCount)
            assertTrue(secondWebView.isAttachedToWindow)
            val _ = session.drainMediaFrames()

            producer.dispose()
            assertTrue(secondSurface.isDestroyed)
            assertEquals(0, hostContainer.childCount)
            assertNull(secondWebView.parent)
        } finally {
            scope.cancel()
            val _ = activityController.pause().stop().destroy()
        }
    }
}
