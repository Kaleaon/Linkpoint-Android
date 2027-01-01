package app.linkpoint.viewer.media

import android.graphics.SurfaceTexture
import android.view.Surface
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class Media3ParcelVideoPlayerBackendRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakePlayerHandle(
        private val events: MutableList<String>,
    ) : ParcelVideoExoPlayerHandle {
        val surfaceHistory = mutableListOf<Surface?>()
        var currentVolume: Float = 0f
        var currentLooping: Boolean = false
        var currentMediaUrl: String? = null
        var currentPlayWhenReady: Boolean = false
        var prepared: Boolean = false
        var released: Boolean = false
        var seekMs: Long? = null
        val detachSurfaceThread = AtomicReference<Thread?>(null)
        val releaseThread = AtomicReference<Thread?>(null)

        override fun setVolume(volume: Float) {
            currentVolume = volume
        }

        override fun setLooping(loop: Boolean) {
            currentLooping = loop
        }

        override fun setVideoSurface(surface: Surface?) {
            surfaceHistory += surface
            if (surface == null) {
                detachSurfaceThread.set(Thread.currentThread())
            }
            events += if (surface == null) "player.setVideoSurface(null)" else "player.setVideoSurface(surface)"
        }

        override fun setMediaUrl(url: String) {
            currentMediaUrl = url
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            currentPlayWhenReady = playWhenReady
        }

        override fun play() {
            events += "player.play"
        }

        override fun pause() {
            events += "player.pause"
        }

        override fun seekTo(positionMs: Long) {
            seekMs = positionMs
        }

        override fun prepare() {
            prepared = true
            events += "player.prepare"
        }

        override fun release() {
            released = true
            releaseThread.set(Thread.currentThread())
            events += "player.release"
        }
    }

    private class FakeOesBridge(
        private val events: MutableList<String>,
        private val failInit: Throwable? = null,
        var resizeSucceeds: Boolean = true,
    ) : ParcelVideoOesToRgbaBridge {
        var initializedSize: Pair<Int, Int>? = null
        val resizeCalls = mutableListOf<Pair<Int, Int>>()
        var releaseCount: Int = 0
        var nextCaptureResult: ParcelVideoFrameCaptureResult = ParcelVideoFrameCaptureResult.NoNewFrame
        val lastCaptureThreadName = AtomicReference<String?>(null)
        var createdSurface: Surface? = null
        private var createdSurfaceTexture: SurfaceTexture? = null

        override fun initialize(width: Int, height: Int): Surface {
            initializedSize = width to height
            events += "bridge.initialize(${width}x$height)"
            failInit?.let { throw it }
            val st = SurfaceTexture(1)
            val surface = Surface(st)
            createdSurfaceTexture = st
            createdSurface = surface
            return surface
        }

        override fun resize(width: Int, height: Int): Boolean {
            resizeCalls += width to height
            events += "bridge.resize(${width}x$height)"
            return resizeSucceeds
        }

        override fun captureLatestFrame(): ParcelVideoFrameCaptureResult {
            lastCaptureThreadName.set(Thread.currentThread().name)
            return nextCaptureResult
        }

        override fun release() {
            releaseCount++
            events += "bridge.release"
            createdSurface?.release()
            createdSurface = null
            createdSurfaceTexture?.release()
            createdSurfaceTexture = null
        }
    }

    private fun sampleFrame(width: Int = 4, height: Int = 4, fill: Byte = 0x42): ObjectMediaPlayback.MediaFrame = ObjectMediaPlayback.MediaFrame(
        textureWidth = width,
        textureHeight = height,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = width,
        dirtyHeight = height,
        rgba = ByteArray(width * height * 4) { fill },
    )

    @Test
    fun `prepare binds ExoPlayer to bridge SurfaceTexture surface and release tears down in safe order`() {
        val events = mutableListOf<String>()
        val bridge = FakeOesBridge(events)
        val player = FakePlayerHandle(events)
        val backend = Media3ParcelVideoPlayerBackend(
            playerFactory = { _, _, _ -> player },
            bridgeFactory = { bridge },
            logWarning = { _, _ -> },
        )

        backend.prepare(
            url = "http://cinema.example.org:8080/live/stream.mp4",
            loop = true,
            volume = 0.6f,
            playWhenReady = true,
            targetWidth = 1,
            targetHeight = ObjectMediaPlayback.MAX_TEXTURE_SIZE + 256,
            onVideoSizeChanged = { _, _ -> },
            onPlaybackStateChanged = {},
            onError = {},
        )

        assertEquals(2 to ObjectMediaPlayback.MAX_TEXTURE_SIZE, bridge.initializedSize)
        assertNotNull(bridge.createdSurface)
        assertEquals(1, player.surfaceHistory.size)
        assertSame(bridge.createdSurface, player.surfaceHistory[0])
        assertEquals("http://cinema.example.org:8080/live/stream.mp4", player.currentMediaUrl)
        assertTrue(player.currentLooping)
        assertEquals(0.6f, player.currentVolume, 0.001f)
        assertTrue(player.currentPlayWhenReady)
        assertTrue(player.prepared)

        backend.release()
        backend.release()

        assertTrue(player.released)
        assertEquals(1, bridge.releaseCount)
        assertEquals(2, player.surfaceHistory.size)
        assertNull(player.surfaceHistory[1])
        val detachIndex = events.indexOf("player.setVideoSurface(null)")
        val playerReleaseIndex = events.indexOf("player.release")
        val bridgeReleaseIndex = events.indexOf("bridge.release")
        assertTrue(detachIndex in 0 until playerReleaseIndex)
        assertTrue(playerReleaseIndex < bridgeReleaseIndex)
    }

    @Test
    fun `bridge initialization failure releases partial bridge logs diagnostics and invokes onError`() {
        val events = mutableListOf<String>()
        val bridge = FakeOesBridge(events, failInit = IllegalStateException("EGL context failed"))
        var playerCreated = false
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val backend = Media3ParcelVideoPlayerBackend(
            playerFactory = { _, _, _ ->
                playerCreated = true
                FakePlayerHandle(events)
            },
            bridgeFactory = { bridge },
            logWarning = { msg, _ -> warnings += msg },
        )

        backend.prepare(
            url = "https://cinema.example.org/movie.mp4",
            loop = false,
            volume = 1f,
            playWhenReady = true,
            targetWidth = 640,
            targetHeight = 360,
            onVideoSizeChanged = { _, _ -> },
            onPlaybackStateChanged = {},
            onError = { errors += it },
        )

        assertFalse(playerCreated)
        assertEquals(1, bridge.releaseCount)
        assertEquals(1, warnings.size)
        assertTrue(warnings[0].contains("EGL context failed"))
        assertEquals(listOf("VIDEO_SURFACE_BRIDGE_INIT_FAILED"), errors)
    }

    @Test
    fun `resizeSurface clamps dimensions updates bridge without replacing ExoPlayer surface and reports resize errors`() {
        val events = mutableListOf<String>()
        val bridge = FakeOesBridge(events)
        val player = FakePlayerHandle(events)
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val backend = Media3ParcelVideoPlayerBackend(
            playerFactory = { _, _, _ -> player },
            bridgeFactory = { bridge },
            logWarning = { msg, _ -> warnings += msg },
        )

        backend.prepare(
            url = "https://cinema.example.org/movie.mp4",
            loop = false,
            volume = 1f,
            playWhenReady = true,
            targetWidth = 512,
            targetHeight = 256,
            onVideoSizeChanged = { _, _ -> },
            onPlaybackStateChanged = {},
            onError = { errors += it },
        )

        // Same size is a no-op
        backend.resizeSurface(512, 256)
        assertTrue(bridge.resizeCalls.isEmpty())

        // Clamped resize does not swap ExoPlayer's Surface
        backend.resizeSurface(1, ObjectMediaPlayback.MAX_TEXTURE_SIZE + 100)
        assertEquals(listOf(2 to ObjectMediaPlayback.MAX_TEXTURE_SIZE), bridge.resizeCalls)
        assertEquals(1, player.surfaceHistory.size)

        // Failed resize logs and reports error
        bridge.resizeSucceeds = false
        backend.resizeSurface(320, 180)
        assertEquals(2, bridge.resizeCalls.size)
        assertEquals(1, warnings.size)
        assertEquals(listOf("VIDEO_SURFACE_RESIZE_FAILED"), errors)

        backend.release()
    }

    @Test
    fun `captureFrame gates on frame availability resets on success and escalates after bounded consecutive failures`() {
        val events = mutableListOf<String>()
        val bridge = FakeOesBridge(events)
        val player = FakePlayerHandle(events)
        val warnings = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val backend = Media3ParcelVideoPlayerBackend(
            playerFactory = { _, _, _ -> player },
            bridgeFactory = { bridge },
            maxConsecutiveCaptureFailures = 3,
            logWarning = { msg, _ -> warnings += msg },
        )

        backend.prepare(
            url = "https://cinema.example.org/movie.mp4",
            loop = false,
            volume = 1f,
            playWhenReady = true,
            targetWidth = 256,
            targetHeight = 256,
            onVideoSizeChanged = { _, _ -> },
            onPlaybackStateChanged = {},
            onError = { errors += it },
        )

        // NoNewFrame returns NoFrame without incrementing errors or logging
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.NoNewFrame
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertTrue(warnings.isEmpty())
        assertTrue(errors.isEmpty())

        // Two failures below threshold do not escalate
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Error(
            code = "EGL_SWAP_BUFFERS_FAILED",
            detail = "swap failed",
        )
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertEquals(2, warnings.size)
        assertTrue(errors.isEmpty())

        // A valid frame resets the consecutive failure counter
        val expectedFrame = sampleFrame()
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Frame(expectedFrame)
        val frameOutcome = backend.captureFrame()
        assertTrue(frameOutcome is ParcelVideoCaptureOutcome.Frame)
        assertSame(expectedFrame, (frameOutcome as ParcelVideoCaptureOutcome.Frame).frame)
        assertTrue(errors.isEmpty())

        // Three consecutive failures escalate once as a returned Error outcome without invoking onError callback
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Error(
            code = "IMAGE_READER_ACQUIRE_FAILED",
            detail = "format mismatch",
            cause = UnsupportedOperationException("format mismatch"),
        )
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertTrue(errors.isEmpty())
        assertEquals(
            ParcelVideoCaptureOutcome.Error("VIDEO_FRAME_CAPTURE_FAILED:IMAGE_READER_ACQUIRE_FAILED"),
            backend.captureFrame(),
        )
        assertTrue(errors.isEmpty())

        // Further consecutive failures log but do not spam Error outcomes again
        assertEquals(ParcelVideoCaptureOutcome.NoFrame, backend.captureFrame())
        assertTrue(errors.isEmpty())
        assertEquals(6, warnings.size)

        backend.release()
    }

    @Test
    fun `controller transitions to ERROR when Media3ParcelVideoPlayerBackend capture failures hit threshold`() {
        val events = mutableListOf<String>()
        val bridge = FakeOesBridge(events)
        val player = FakePlayerHandle(events)
        var triggerPlaybackState: ((ParcelVideoBackendState) -> Unit)? = null
        var triggerVideoSize: ((Int, Int) -> Unit)? = null
        val submitted = mutableListOf<ObjectMediaPlayback.MediaFrame>()
        val bridgeStore = ParcelVideoBridgeStore()
        var nowMs = 1_000L

        val controller = ParcelVideoPlaybackController(
            submitFrame = { _, frame, _ ->
                submitted += frame
                true
            },
            requestEviction = {},
            evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
            backendFactory = {
                Media3ParcelVideoPlayerBackend(
                    playerFactory = { onSize, onState, _ ->
                        triggerVideoSize = onSize
                        triggerPlaybackState = onState
                        player
                    },
                    bridgeFactory = { bridge },
                    maxConsecutiveCaptureFailures = 2,
                    logWarning = { _, _ -> },
                )
            },
            bridgeStore = bridgeStore,
            maxMediaDimensionProvider = { 512 },
            autoPlayEnabledProvider = { true },
            clockMs = { nowMs },
        )

        val mediaId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000099")
        controller.onParcelMediaChanged(
            ParcelMedia(
                url = "https://cinema.example.org/stream.mp4",
                mediaId = mediaId,
                autoScale = true,
                type = "video/mp4",
                description = "Live",
                width = 0,
                height = 0,
                loop = false,
            ),
        )
        triggerPlaybackState?.invoke(ParcelVideoBackendState.READY)
        assertEquals(ParcelVideoStatus.PLAYING, bridgeStore.state.value.status)

        // Video size change resizes offscreen bridge without swapping ExoPlayer surface
        triggerVideoSize?.invoke(1024, 512)
        assertEquals(listOf(512 to 256), bridge.resizeCalls)
        assertEquals(1, player.surfaceHistory.size)

        // Valid frame submits normally
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Frame(sampleFrame(8, 4))
        assertTrue(controller.pollAndSubmitFrame())
        assertEquals(1, submitted.size)

        // Repeated capture errors escalate to controller ERROR state
        bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Error(
            code = "EGL_CAPTURE_TIMEOUT",
            detail = "timed out",
        )
        nowMs += controller.currentFrameIntervalMs()
        assertFalse(controller.pollAndSubmitFrame())
        assertEquals(ParcelVideoStatus.PLAYING, bridgeStore.state.value.status)

        nowMs += controller.currentFrameIntervalMs()
        assertFalse(controller.pollAndSubmitFrame())
        assertEquals(ParcelVideoStatus.ERROR, bridgeStore.state.value.status)
        assertEquals("VIDEO_FRAME_CAPTURE_FAILED:EGL_CAPTURE_TIMEOUT", bridgeStore.state.value.errorMessage)

        controller.dispose()
    }

    @Test
    fun `pollAndSubmitFrameOffMain escalates Media3 capture failures and releases ExoPlayer on caller thread`() {
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "Media3CaptureErrorWorker").apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            val events = mutableListOf<String>()
            val bridge = FakeOesBridge(events)
            val player = FakePlayerHandle(events)
            var triggerPlaybackState: ((ParcelVideoBackendState) -> Unit)? = null
            val bridgeStore = ParcelVideoBridgeStore()
            var nowMs = 1_000L

            val controller = ParcelVideoPlaybackController(
                submitFrame = { _, _, _ -> true },
                requestEviction = {},
                evaluateMediaDomain = { _, _ -> MediaDomainEvaluation.ALLOWED },
                backendFactory = {
                    Media3ParcelVideoPlayerBackend(
                        playerFactory = { _, onState, _ ->
                            triggerPlaybackState = onState
                            player
                        },
                        bridgeFactory = { bridge },
                        maxConsecutiveCaptureFailures = 2,
                        logWarning = { _, _ -> },
                    )
                },
                bridgeStore = bridgeStore,
                maxMediaDimensionProvider = { 512 },
                autoPlayEnabledProvider = { true },
                clockMs = { nowMs },
            )

            controller.onParcelMediaChanged(
                ParcelMedia(
                    url = "https://cinema.example.org/stream.mp4",
                    mediaId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000101"),
                    autoScale = true,
                    type = "video/mp4",
                    description = "Live",
                    width = 0,
                    height = 0,
                    loop = false,
                ),
            )
            triggerPlaybackState?.invoke(ParcelVideoBackendState.READY)
            assertEquals(ParcelVideoStatus.PLAYING, bridgeStore.state.value.status)

            val callerThread = Thread.currentThread()
            bridge.nextCaptureResult = ParcelVideoFrameCaptureResult.Error(
                code = "EGL_CAPTURE_TIMEOUT",
                detail = "timed out",
            )

            runBlocking {
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
                assertEquals(ParcelVideoStatus.PLAYING, bridgeStore.state.value.status)

                nowMs += controller.currentFrameIntervalMs()
                assertFalse(controller.pollAndSubmitFrameOffMain(captureDispatcher = dispatcher, nowMs = nowMs))
            }

            assertNotEquals(callerThread.name, bridge.lastCaptureThreadName.get())
            assertTrue(
                "Expected capture on Media3CaptureErrorWorker, got ${bridge.lastCaptureThreadName.get()}",
                bridge.lastCaptureThreadName.get()?.startsWith("Media3CaptureErrorWorker") == true,
            )
            assertTrue(player.released)
            assertSame(callerThread, player.detachSurfaceThread.get())
            assertSame(callerThread, player.releaseThread.get())
            assertEquals(ParcelVideoStatus.ERROR, bridgeStore.state.value.status)
            assertEquals("VIDEO_FRAME_CAPTURE_FAILED:EGL_CAPTURE_TIMEOUT", bridgeStore.state.value.errorMessage)

            controller.dispose()
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun `packRgbaImagePlane packs tight padded and wide pixelStride RGBA8 buffers`() {
        // Tightly packed 2x2 RGBA8
        val tightBytes = byteArrayOf(
            1, 2, 3, 4, 5, 6, 7, 8,
            9, 10, 11, 12, 13, 14, 15, 16,
        )
        var reusedRgba: ByteArray? = null
        var reusedScratch: ByteArray? = null
        val tightFrame = packRgbaImagePlane(
            buffer = ByteBuffer.wrap(tightBytes),
            width = 2,
            height = 2,
            rowStride = 8,
            pixelStride = 4,
            reusableRgba = reusedRgba,
            reusableRowScratch = reusedScratch,
            onReuseBuffers = { rgba, scratch ->
                reusedRgba = rgba
                reusedScratch = scratch
            },
        )
        assertNotNull(tightFrame)
        assertEquals(2, tightFrame!!.textureWidth)
        assertEquals(2, tightFrame.textureHeight)
        assertArrayEquals(tightBytes, tightFrame.rgba)

        // Padded rowStride (12 bytes per row for 2 pixels = 4 bytes padding per row)
        val paddedBytes = byteArrayOf(
            1, 2, 3, 4, 5, 6, 7, 8, 99, 99, 99, 99,
            9, 10, 11, 12, 13, 14, 15, 16, 88, 88, 88, 88,
        )
        val paddedFrame = packRgbaImagePlane(
            buffer = ByteBuffer.wrap(paddedBytes),
            width = 2,
            height = 2,
            rowStride = 12,
            pixelStride = 4,
            reusableRgba = reusedRgba,
            reusableRowScratch = reusedScratch,
            onReuseBuffers = { rgba, scratch ->
                reusedRgba = rgba
                reusedScratch = scratch
            },
        )
        assertNotNull(paddedFrame)
        assertArrayEquals(tightBytes, paddedFrame!!.rgba)

        // Wide pixelStride = 8 (4 bytes payload + 4 bytes gap per pixel)
        val widePixelBytes = byteArrayOf(
            1, 2, 3, 4, 0, 0, 0, 0, 5, 6, 7, 8, 0, 0, 0, 0,
            9, 10, 11, 12, 0, 0, 0, 0, 13, 14, 15, 16, 0, 0, 0, 0,
        )
        val wideFrame = packRgbaImagePlane(
            buffer = ByteBuffer.wrap(widePixelBytes),
            width = 2,
            height = 2,
            rowStride = 16,
            pixelStride = 8,
            reusableRgba = reusedRgba,
            reusableRowScratch = reusedScratch,
            onReuseBuffers = { rgba, scratch ->
                reusedRgba = rgba
                reusedScratch = scratch
            },
        )
        assertNotNull(wideFrame)
        assertArrayEquals(tightBytes, wideFrame!!.rgba)

        // Invalid pixelStride (< 4) returns null
        assertNull(
            packRgbaImagePlane(
                buffer = ByteBuffer.wrap(tightBytes),
                width = 2,
                height = 2,
                rowStride = 8,
                pixelStride = 3,
                reusableRgba = null,
                reusableRowScratch = null,
                onReuseBuffers = { _, _ -> },
            ),
        )
    }
}
