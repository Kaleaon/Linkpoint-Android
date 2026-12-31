package app.linkpoint.viewer.media

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.locale.WebViewLocaleGuard
import app.linkpoint.viewer.mediaaudio.AppMediaAudioHostBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class HudSharedMediaWebViewProducerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

            // Second capture at same size with unchanged pixels reuses Bitmap and skips duplicate frame submission.
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertSame(firstBitmap, surface.reusableBitmap)
            assertTrue(session.drainMediaFrames().isEmpty())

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

    private fun mainFrameRequest(url: String): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = url.toUri()

        override fun isForMainFrame(): Boolean = true

        override fun isRedirect(): Boolean = false

        override fun hasGesture(): Boolean = false

        override fun getMethod(): String = "GET"

        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun createAndroidEnforcesWhitelistDomainFilterConsentResumptionAndBlocksRedirects() {
        AppMediaAudioHostBridge.install()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            val trustedHudId = UUID.randomUUID()
            val trustedEntry = MediaEntry(
                homeUrl = "https://trusted.example/hud",
                currentUrl = "https://trusted.example/hud",
                autoPlay = true,
                autoLoop = true,
                widthPx = 64,
                heightPx = 32,
                whitelistEnable = true,
                whitelist = listOf("https://trusted.example/", "https://partner.example/"),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 710L,
                    fullId = trustedHudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(trustedEntry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(trustedHudId, 0)
            session.playObjectMedia(trustedHudId, 0)

            val nonWhitelistedHudId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 711L,
                    fullId = nonWhitelistedHudId,
                    attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://unlisted.example/hud",
                            currentUrl = "https://unlisted.example/hud",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 64,
                            heightPx = 32,
                            whitelistEnable = true,
                            whitelist = listOf("https://trusted.example/"),
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(nonWhitelistedHudId, 0)
            session.playObjectMedia(nonWhitelistedHudId, 0)

            val blockedHudId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 712L,
                    fullId = blockedHudId,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://blocked.example/hud",
                            currentUrl = "https://blocked.example/hud",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 64,
                            heightPx = 32,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(blockedHudId, 0)
            session.playObjectMedia(blockedHudId, 0)

            val filterStore = MediaDomainFilterStore(
                initialRules = MediaFilterRules(blockedDomains = listOf("blocked.example")),
            )
            var filterEnabled = true
            val createdWebViews = mutableListOf<WebView>()
            var nowMs = 5_000L
            val producer = HudSharedMediaWebViewProducer.createAndroid(
                context = app,
                session = session,
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                domainFilterCheck = { url -> filterStore.evaluateUrl(url, filterEnabled = filterEnabled) },
                onDomainPromptRequired = { url ->
                    val _ = filterStore.requestPrompt(url, MediaFilterSource.SHARED_MEDIA)
                },
                clockMs = { nowMs },
                webViewFactory = { ctx ->
                    WebViewLocaleGuard.createWebView(ctx).also { createdWebViews += it }
                },
            )

            // Initial polls: zero WebViews created; single deduplicated prompt queued for trusted.example.
            assertEquals(0, producer.pollAndProduce())
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertTrue(createdWebViews.isEmpty())
            assertEquals(listOf("trusted.example"), filterStore.state.value.pendingPrompts.map { it.domain })

            // Resident allows trusted.example -> offscreen WebView loads and renders frames.
            val _ = filterStore.resolvePrompt("trusted.example", MediaDomainDecision.ALLOW_ONCE)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdWebViews.size)
            val webView = createdWebViews.single()
            val client = webView.webViewClient
            assertNotNull(client)
            val _ = session.drainMediaFrames()

            // Script/navigation redirect to non-whitelisted origin is blocked without queuing a prompt.
            assertTrue(client.shouldOverrideUrlLoading(webView, mainFrameRequest("https://evil.example/track")))
            assertTrue(filterStore.state.value.pendingPrompts.isEmpty())

            // Script/navigation redirect to blocked domain is blocked.
            assertTrue(client.shouldOverrideUrlLoading(webView, mainFrameRequest("https://blocked.example/ad")))

            // Script/navigation redirect to whitelisted but unknown domain is blocked and queues consent prompt.
            assertTrue(client.shouldOverrideUrlLoading(webView, mainFrameRequest("https://partner.example/page")))
            assertEquals(listOf("partner.example"), filterStore.state.value.pendingPrompts.map { it.domain })

            // Script/navigation redirect within whitelisted and allowed origin is permitted.
            assertFalse(client.shouldOverrideUrlLoading(webView, mainFrameRequest("https://trusted.example/next")))

            // Main-frame HTTP redirects to non-whitelisted, blocked, or unapproved origins return HTTP 403.
            val nonWhitelistedResp = client.shouldInterceptRequest(webView, mainFrameRequest("https://evil.example/302"))
            assertNotNull(nonWhitelistedResp)
            assertEquals(403, nonWhitelistedResp!!.statusCode)

            val blockedResp = client.shouldInterceptRequest(webView, mainFrameRequest("https://blocked.example/302"))
            assertNotNull(blockedResp)
            assertEquals(403, blockedResp!!.statusCode)

            val pendingResp = client.shouldInterceptRequest(webView, mainFrameRequest("https://partner.example/302"))
            assertNotNull(pendingResp)
            assertEquals(403, pendingResp!!.statusCode)

            // Revoking consent evicts the active slot on the next poll tick.
            val _ = filterStore.resolvePrompt("trusted.example", MediaDomainDecision.DENY_ONCE)
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)

            // Disabling filter does not bypass prim whitelist on nonWhitelistedHudId.
            filterEnabled = false
            nowMs += 200L
            val _ = producer.pollAndProduce()
            assertFalse(HudSharedMediaFaceKey(nonWhitelistedHudId, 0) in producer.activeFaceKeys)

            producer.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inWorldPrimAndBodyAttachmentRenderAtLowPriorityScaleUpOnFocusAndFreeBitmapOnRangeExitOrToggleOff() {
        AppMediaAudioHostBridge.install()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            var cameraPos = Vec3(128f, 128f, 25f)
            val worldPrimId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 720L,
                    fullId = worldPrimId,
                    attachmentPoint = 0,
                    position = Vec3(132f, 128f, 25f),
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/inworld-tv",
                            currentUrl = "https://example.com/inworld-tv",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 512,
                            heightPx = 256,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(worldPrimId, 0)
            session.clearObjectMediaFocus()
            session.playObjectMedia(worldPrimId, 0)

            val bodyAttachmentId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 721L,
                    fullId = bodyAttachmentId,
                    attachmentPoint = 1, // Chest (non-HUD attachment)
                    position = Vec3(129f, 128f, 25f),
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/chest-display",
                            currentUrl = "https://example.com/chest-display",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 128,
                            heightPx = 64,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(bodyAttachmentId, 0)
            session.clearObjectMediaFocus()
            session.playObjectMedia(bodyAttachmentId, 0)

            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var mediaEnabled = true
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = app,
                        initialWidth = width,
                        initialHeight = height,
                        onRenderProcessGone = onCrash,
                        webViewFactory = WebViewLocaleGuard::createWebView,
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
                maxWorldMediaDistanceMeters = 20f,
                distanceHysteresisMeters = 2f,
                mediaEnabledProvider = { mediaEnabled },
            )

            // Both in-world prim and body attachment render; unfocused 512x256 prim is capped to 256x128.
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
            val initialFrames = session.drainMediaFrames().associateBy { it.objectId }
            assertEquals(256, initialFrames[worldPrimId]!!.frame.textureWidth)
            assertEquals(128, initialFrames[worldPrimId]!!.frame.textureHeight)
            assertEquals(128, initialFrames[bodyAttachmentId]!!.frame.textureWidth)
            assertEquals(64, initialFrames[bodyAttachmentId]!!.frame.textureHeight)
            val worldSurface = createdSurfaces.first { it.loadedUrl == "https://example.com/inworld-tv" }
            val bodySurface = createdSurfaces.first { it.loadedUrl == "https://example.com/chest-display" }
            val lowResBitmap = worldSurface.reusableBitmap
            assertNotNull(lowResBitmap)
            assertTrue(worldSurface.isMuted)
            assertTrue(bodySurface.isMuted)

            // Focusing scales the in-world prim up to 512x256 without granting it audio focus.
            session.focusObjectMedia(worldPrimId, 0)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val focusedFrame = session.drainMediaFrames().single()
            assertEquals(worldPrimId, focusedFrame.objectId)
            assertEquals(512, focusedFrame.frame.textureWidth)
            assertEquals(256, focusedFrame.frame.textureHeight)
            assertTrue(lowResBitmap!!.isRecycled)
            assertTrue(worldSurface.isMuted)

            // Unfocusing and moving camera out of range evicts the prim and recycles its Bitmap.
            session.clearObjectMediaFocus()
            val bodyBitmap = bodySurface.reusableBitmap
            assertNotNull(bodyBitmap)
            cameraPos = Vec3(200f, 128f, 25f) // > 20 + 2m away
            nowMs += 600L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(worldSurface.isDestroyed)
            assertTrue(bodySurface.isDestroyed)
            assertTrue(bodyBitmap!!.isRecycled)

            // Moving back in range re-admits them, then disabling global media toggle clears them immediately.
            cameraPos = Vec3(128f, 128f, 25f)
            nowMs += 600L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
            val _ = session.drainMediaFrames()

            mediaEnabled = false
            nowMs += 600L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.all { it.isDestroyed })
        } finally {
            scope.cancel()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun androidOffscreenSurfaceSkipsUnchangedFramesAndResumesWhenRenderedPixelsChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            val hudId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 730L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/static-hud",
                            currentUrl = "https://example.com/static-hud",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 32,
                            heightPx = 16,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(hudId, 0)
            session.playObjectMedia(hudId, 0)

            var fillColorArgb = 0xFF112233.toInt()
            var nowMs = 1_000L
            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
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
                            object : WebView(ctx) {
                                override fun onDraw(canvas: Canvas) {
                                    super.onDraw(canvas)
                                    canvas.drawColor(fillColorArgb)
                                }
                            }
                        },
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            // Initial tick submits a frame.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, session.drainMediaFrames().size)

            // Consecutive tick with identical pixels skips allocation and submits 0 duplicate frames.
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertTrue(session.drainMediaFrames().isEmpty())

            // Direct captureRgba with identical background also returns null, and resumes when pixels change.
            val surface = createdSurfaces.single()
            assertNull(surface.captureRgba(0xFF000000.toInt()))
            fillColorArgb = 0xFF445566.toInt()
            val changedRgba = surface.captureRgba(0xFF445566.toInt())
            assertNotNull(changedRgba)
            assertEquals(32 * 16 * 4, changedRgba!!.size)
            assertNull(surface.captureRgba(0xFF445566.toInt()))

            // Changing rendered pixel content resumes submission on the next producer tick.
            fillColorArgb = 0xFF778899.toInt()
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, session.drainMediaFrames().size)

            // Subsequent unchanged tick is suppressed again.
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertTrue(session.drainMediaFrames().isEmpty())

            producer.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerHostAggressiveTrimDestroysOffscreenWebViewsRecyclesBitmapsAndEnforcesCooldown() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val hostContainer = FrameLayout(activity)
        activity.setContentView(hostContainer)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences("shared_media_trim_robolectric_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hudId = UUID.randomUUID()
            host.session.scene.putForTest(
                SimObject(
                    localId = 740L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/hud-trim",
                            currentUrl = "https://example.com/hud-trim",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 64,
                            heightPx = 32,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            host.session.focusObjectMedia(hudId, 0)
            host.session.playObjectMedia(hudId, 0)

            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 3_000L
            val producer = HudSharedMediaWebViewProducer(
                session = host.session,
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = activity,
                        initialWidth = width,
                        initialHeight = height,
                        hostContainer = hostContainer,
                        onRenderProcessGone = onCrash,
                        webViewFactory = WebViewLocaleGuard::createWebView,
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                aggressiveTrimCooldownMs = 15_000L,
            )

            val collectJob = scope.launch {
                host.sharedMediaTrimEvent.drop(1).collect { event ->
                    producer.trimMemory(event.tier)
                }
            }

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            assertEquals(1, hostContainer.childCount)
            val surface = createdSurfaces.single()
            val bitmap = surface.reusableBitmap
            assertNotNull(bitmap)
            assertFalse(bitmap!!.isRecycled)
            val _ = host.session.drainMediaFrames()

            // ViewerHost.trimMemory(AGGRESSIVE) emits sharedMediaTrimEvent -> destroys WebView and recycles Bitmap.
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(1L, host.sharedMediaTrimEvent.value.sequence)
            assertEquals(MemoryTrimTier.AGGRESSIVE, host.sharedMediaTrimEvent.value.tier)
            assertEquals(0, producer.activePoolSize)
            assertEquals(0, hostContainer.childCount)
            assertTrue(surface.isDestroyed)
            assertTrue(bitmap.isRecycled)
            assertTrue(producer.isInTrimCooldown(nowMs))

            // Polling during cooldown does not recreate offscreen WebViews.
            nowMs += 10_000L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertEquals(1, createdSurfaces.size)

            // Polling resumes once cooldown expires.
            nowMs += 5_000L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            assertEquals(2, createdSurfaces.size)

            collectJob.cancel()
            producer.dispose()
        } finally {
            scope.cancel()
            val _ = activityController.pause().stop().destroy()
        }
    }

    @Test
    fun powerAndCellularDataSaverGatesClearWebViewsWithoutMutatingSavedMediaPreference() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences("shared_media_power_gate_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val savedMediaOnBefore = host.audioSettings.value.mediaOn
            val hudId = UUID.randomUUID()
            host.session.scene.putForTest(
                SimObject(
                    localId = 750L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/hud-power",
                            currentUrl = "https://example.com/hud-power",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 64,
                            heightPx = 32,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            host.session.focusObjectMedia(hudId, 0)
            host.session.playObjectMedia(hudId, 0)

            var batterySaver = false
            var thermalProtection = false
            var severeThermal = false
            var cellularDataSaver = false
            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = host.session,
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = app,
                        initialWidth = width,
                        initialHeight = height,
                        onRenderProcessGone = onCrash,
                        webViewFactory = WebViewLocaleGuard::createWebView,
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                powerModeProvider = {
                    resolveSharedMediaPowerMode(
                        deviceTier = DeviceTier.CONSTRAINED,
                        effectiveBatterySaver = batterySaver,
                        thermalProtectionActive = thermalProtection,
                        severeThermalActive = severeThermal,
                        cellularDataSaverActive = cellularDataSaver,
                    )
                },
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            val firstBitmap = createdSurfaces.single().reusableBitmap
            assertNotNull(firstBitmap)
            val _ = host.session.drainMediaFrames()

            // Battery Saver on CONSTRAINED clears pooled WebView and recycles Bitmap without changing saved prefs.
            batterySaver = true
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.single().isDestroyed)
            assertTrue(firstBitmap!!.isRecycled)
            assertEquals(savedMediaOnBefore, host.audioSettings.value.mediaOn)

            // Recovering resumes polling; cellular data saver on CONSTRAINED clears again.
            batterySaver = false
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            val _ = host.session.drainMediaFrames()

            cellularDataSaver = true
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.last().isDestroyed)
            assertEquals(savedMediaOnBefore, host.audioSettings.value.mediaOn)

            // Severe thermal pauses as well.
            cellularDataSaver = false
            thermalProtection = true
            severeThermal = true
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertEquals(savedMediaOnBefore, host.audioSettings.value.mediaOn)

            producer.dispose()
        } finally {
            scope.cancel()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun androidOffscreenSurfaceReusesPooledRgbaBuffersAcrossChangedFramesAndReleasesOnResizeAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val hudId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 760L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(
                        MediaEntry(
                            homeUrl = "https://example.com/hud-rgba-pool",
                            currentUrl = "https://example.com/hud-rgba-pool",
                            autoPlay = true,
                            autoLoop = true,
                            widthPx = 32,
                            heightPx = 16,
                        ),
                    ),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )
            session.focusObjectMedia(hudId, 0)
            session.playObjectMedia(hudId, 0)

            var fillColorArgb = 0xFF102030.toInt()
            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = app,
                        initialWidth = width,
                        initialHeight = height,
                        onRenderProcessGone = onCrash,
                        webViewFactory = { ctx ->
                            object : WebView(ctx) {
                                override fun draw(canvas: Canvas) {
                                    canvas.drawColor(fillColorArgb)
                                }
                            }
                        },
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            // Tick 1: allocates first RGBA buffer; releasing after drain returns it to the surface pool.
            assertEquals(1, producer.pollAndProduce())
            val surface = createdSurfaces.single()
            assertEquals(0, surface.pooledRgbaBufferCount)
            val firstEvent = session.drainMediaFrames().single()
            val firstRgba = firstEvent.frame.rgba
            firstEvent.frame.release()
            assertEquals(1, surface.pooledRgbaBufferCount)

            // Tick 2 (changed pixels): reuses exact same ByteArray instance without allocating.
            fillColorArgb = 0xFF405060.toInt()
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(0, surface.pooledRgbaBufferCount)

            // Tick 3 (changed pixels) while Tick 2 is still queued: allocates a distinct buffer.
            fillColorArgb = 0xFF708090.toInt()
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val drainedTwo = session.drainMediaFrames()
            assertEquals(2, drainedTwo.size)
            assertSame(firstRgba, drainedTwo[0].frame.rgba)
            assertNotSame(drainedTwo[0].frame.rgba, drainedTwo[1].frame.rgba)

            drainedTwo[0].frame.release()
            drainedTwo[1].frame.release()
            assertEquals(2, surface.pooledRgbaBufferCount)

            // resize() drops all idle pooled buffers immediately.
            surface.resize(16, 16)
            assertEquals(0, surface.pooledRgbaBufferCount)

            // dispose() destroys surface and ensures pool stays empty.
            fillColorArgb = 0xFFAABBCC.toInt()
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val postResizeEvent = session.drainMediaFrames().single()
            producer.dispose()
            assertEquals(0, surface.pooledRgbaBufferCount)
            postResizeEvent.frame.release()
            assertEquals(0, surface.pooledRgbaBufferCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerHostNormalTrimShrinksHudPoolToOneFocusedFaceAndThrottlesCadence() {
        val activityController = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = activityController.get()
        val hostContainer = FrameLayout(activity)
        activity.setContentView(hostContainer)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = app.getSharedPreferences("shared_media_normal_trim_robolectric_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.HIGH_END)
        val host = ViewerHost(app, prefs)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val hudA = UUID(0L, 770L)
            val hudB = UUID(0L, 771L)
            for ((idx, id) in listOf(hudA, hudB).withIndex()) {
                host.session.scene.putForTest(
                    SimObject(
                        localId = 770L + idx,
                        fullId = id,
                        attachmentPoint = AttachmentPoint.HUD_TOP,
                        position = Vec3.ZERO,
                        mediaEntries = listOf(
                            MediaEntry(
                                homeUrl = "https://example.com/hud-normal-$idx",
                                currentUrl = "https://example.com/hud-normal-$idx",
                                autoPlay = true,
                                autoLoop = true,
                                widthPx = 64,
                                heightPx = 32,
                            ),
                        ),
                        mediaTextureIds = listOf(UUID.randomUUID()),
                    ),
                )
                host.session.focusObjectMedia(id, 0)
                host.session.playObjectMedia(id, 0)
            }
            host.session.focusObjectMedia(hudB, 0)

            val createdSurfaces = mutableListOf<AndroidOffscreenWebViewSurface>()
            var nowMs = 4_000L
            val producer = HudSharedMediaWebViewProducer(
                session = host.session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { width, height, onCrash ->
                    AndroidOffscreenWebViewSurface(
                        context = activity,
                        initialWidth = width,
                        initialHeight = height,
                        hostContainer = hostContainer,
                        onRenderProcessGone = onCrash,
                        webViewFactory = WebViewLocaleGuard::createWebView,
                    ).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                normalTrimThrottleMs = 15_000L,
            )

            val collectJob = scope.launch {
                host.sharedMediaTrimEvent.drop(1).collect { event ->
                    producer.trimMemory(event.tier)
                }
            }

            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
            assertEquals(2, hostContainer.childCount)
            val _ = host.session.drainMediaFrames()

            // ViewerHost.trimMemory(NORMAL) shrinks pool to 1 focused HUD (hudB) and throttles cadence.
            host.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(1L, host.sharedMediaTrimEvent.value.sequence)
            assertEquals(MemoryTrimTier.NORMAL, host.sharedMediaTrimEvent.value.tier)
            assertEquals(setOf(HudSharedMediaFaceKey(hudB, 0)), producer.activeFaceKeys)
            assertEquals(1, hostContainer.childCount)
            assertEquals(1, createdSurfaces.count { it.isDestroyed })
            assertTrue(producer.isInNormalTrimThrottle(nowMs))
            assertEquals(
                HudSharedMediaWebViewProducer.THROTTLED_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = false, nowMs = nowMs),
            )

            collectJob.cancel()
            producer.dispose()
        } finally {
            scope.cancel()
            val _ = activityController.pause().stop().destroy()
        }
    }
}
