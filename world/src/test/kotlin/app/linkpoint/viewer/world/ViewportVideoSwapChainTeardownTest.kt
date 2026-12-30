package app.linkpoint.viewer.world

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import com.google.android.filament.Camera
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

@RunWith(RobolectricTestRunner::class)
class ViewportVideoSwapChainTeardownTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeCodecHandle(
        private val onDequeue: (MediaCodec.BufferInfo) -> Int,
        private val onSignalEos: () -> Unit = {},
    ) : VideoCodecHandle {
        val stopCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        override val outputFormat: MediaFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)

        override fun dequeueOutputBuffer(
            bufferInfo: MediaCodec.BufferInfo,
            timeoutUs: Long,
        ): Int = onDequeue(bufferInfo)

        override fun getOutputBuffer(index: Int): ByteBuffer? = ByteBuffer.wrap(byteArrayOf(0x01, 0x02, 0x03, 0x04))

        override fun releaseOutputBuffer(
            index: Int,
            render: Boolean,
        ) = Unit

        override fun signalEndOfInputStream() {
            onSignalEos()
        }

        override fun stop() {
            val _ = stopCalls.incrementAndGet()
        }

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class FakeSurfaceHandle : VideoSurfaceHandle {
        val releaseCalls = AtomicInteger(0)

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class FakeMuxerHandle : VideoMuxerHandle {
        val releaseCalls = AtomicInteger(0)

        override fun addTrack(format: MediaFormat): Int = 0

        override fun start() = Unit

        override fun writeSampleData(
            trackIndex: Int,
            byteBuf: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo,
        ) = Unit

        override fun stop() = Unit

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class FakeSwapChainHandle(
        private val onRenderFrame: (() -> Boolean)? = null,
        private val onDestroy: (Boolean) -> Boolean = { true },
    ) : VideoSwapChainHandle {
        val destroyCalls = AtomicInteger(0)
        override val filamentSwapChain: SwapChain? = null

        override fun renderFrame(
            renderer: Renderer?,
            view: View?,
            camera: Camera?,
            fovDegrees: Float,
            displayWidth: Int,
            displayHeight: Int,
            displayAspect: Double,
            near: Float,
            far: Float,
            frameTimeNanos: Long,
            resolution: VideoResolution,
            customProjectionMatrix: DoubleArray?,
            onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
            onRestoreDisplayAspect: (() -> Unit)?,
            onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)?,
        ): Boolean = onRenderFrame?.invoke() ?: false

        override fun destroy(flushAfter: Boolean): Boolean {
            val _ = destroyCalls.incrementAndGet()
            return onDestroy(flushAfter)
        }
    }

    private fun newTestWorker() = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LinkpointWorldVideoTeardownTest").apply { isDaemon = true }
    }

    @Test
    fun destroyVideoSwapChainBoundedCompletesNormalTeardownWithPreAndPostFlush() {
        val events = mutableListOf<String>()
        val timeouts = mutableListOf<String>()
        val okWithPostFlush = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = true,
            flushAndWait = { ns ->
                events += "flush:$ns"
                true
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertTrue(okWithPostFlush)
        assertTrue(timeouts.isEmpty())
        assertEquals(listOf("flush:800000000", "destroy", "flush:800000000"), events)

        events.clear()
        val okWithoutPostFlush = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = false,
            flushAndWait = { ns ->
                events += "flush:$ns"
                true
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertTrue(okWithoutPostFlush)
        assertTrue(timeouts.isEmpty())
        assertEquals(listOf("flush:800000000", "destroy"), events)
    }

    @Test
    fun destroyVideoSwapChainBoundedSkipsDestroyOnPreDestroyFlushTimeoutOrException() {
        val events = mutableListOf<String>()
        val timeouts = mutableListOf<String>()

        val timedOut = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = true,
            flushAndWait = {
                events += "flush:timeout"
                false
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertFalse(timedOut)
        assertEquals(listOf("pre-destroy"), timeouts)
        assertEquals(listOf("flush:timeout"), events)

        events.clear()
        timeouts.clear()
        val threw = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = true,
            flushAndWait = {
                events += "flush:throw"
                throw IllegalStateException("Engine backend stalled")
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertFalse(threw)
        assertEquals(listOf("pre-destroy"), timeouts)
        assertEquals(listOf("flush:throw"), events)
    }

    @Test
    fun destroyVideoSwapChainBoundedReturnsFalseOnPostDestroyFlushTimeoutOrException() {
        val events = mutableListOf<String>()
        val timeouts = mutableListOf<String>()
        var callIndex = 0

        val postTimedOut = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = true,
            flushAndWait = {
                callIndex++
                events += "flush#$callIndex"
                callIndex == 1
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertFalse(postTimedOut)
        assertEquals(listOf("post-destroy"), timeouts)
        assertEquals(listOf("flush#1", "destroy", "flush#2"), events)

        events.clear()
        timeouts.clear()
        callIndex = 0
        val postThrew = destroyVideoSwapChainBounded(
            timeoutNanos = 800_000_000L,
            flushAfter = true,
            flushAndWait = {
                callIndex++
                events += "flush#$callIndex"
                if (callIndex == 1) true else throw IllegalStateException("Post flush failed")
            },
            destroySwapChain = { events += "destroy" },
            onTimeout = { timeouts += it },
        )
        assertFalse(postThrew)
        assertEquals(listOf("post-destroy"), timeouts)
        assertEquals(listOf("flush#1", "destroy", "flush#2"), events)
    }

    @Test
    fun stopSkipsSurfaceReleaseWhenSwapChainTeardownTimesOut() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (preFlushOk in listOf(false, true)) {
            val tempFile = File.createTempFile("linkpoint_world_video_timeout_", ".mp4")
            val eosSignaled = AtomicBoolean(false)
            val step = AtomicInteger(0)
            val surface = FakeSurfaceHandle()
            val nativeDestroyCalls = AtomicInteger(0)
            val flushAttempt = AtomicInteger(0)
            val swapChain = FakeSwapChainHandle(
                onDestroy = { flushAfter ->
                    destroyVideoSwapChainBounded(
                        timeoutNanos = 800_000_000L,
                        flushAfter = flushAfter,
                        flushAndWait = {
                            val idx = flushAttempt.incrementAndGet()
                            if (preFlushOk) idx == 1 else false
                        },
                        destroySwapChain = {
                            val _ = nativeDestroyCalls.incrementAndGet()
                        },
                    )
                },
            )
            val muxer = FakeMuxerHandle()
            val codec = FakeCodecHandle(
                onSignalEos = { eosSignaled.set(true) },
                onDequeue = { info ->
                    when (step.getAndIncrement()) {
                        0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                        else -> {
                            if (eosSignaled.get()) {
                                info.set(0, 0, 1_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                0
                            } else {
                                MediaCodec.INFO_TRY_AGAIN_LATER
                            }
                        }
                    }
                },
            )
            val worker = newTestWorker()
            val recorder = ViewportVideoRecorder(
                context = context,
                backend = object : VideoRecordingBackend {
                    override fun createSession(
                        resolution: VideoResolution,
                        targetFps: Int,
                        cacheDir: File,
                        bitrateBps: Int,
                    ): VideoEncoderSession = VideoEncoderSession(codec, surface, swapChain, muxer, tempFile)
                },
                worker = worker,
                freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            )
            try {
                assertTrue(recorder.start(VideoResolution.HD_720P))
                recorder.stop(VideoStopReason.USER_STOPPED)
                val _ = worker.submit {}.get(5, TimeUnit.SECONDS)

                assertEquals(1, swapChain.destroyCalls.get())
                assertEquals(if (preFlushOk) 1 else 0, nativeDestroyCalls.get())
                assertEquals(0, surface.releaseCalls.get())
                assertEquals(1, codec.stopCalls.get())
                assertEquals(1, codec.releaseCalls.get())
                assertEquals(1, muxer.releaseCalls.get())
                assertEquals(VideoRecordingState.IDLE, recorder.state.value.state)
            } finally {
                recorder.destroy()
                val _ = tempFile.delete()
            }
        }
    }

    @Test
    fun setupCatchSkipsSurfaceReleaseWhenSwapChainDestroyTimesOut() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val tempFile = File.createTempFile("linkpoint_world_setup_catch_", ".mp4")
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle(onDestroy = { false })
        val muxer = FakeMuxerHandle()
        val codec = FakeCodecHandle(onDequeue = { MediaCodec.INFO_TRY_AGAIN_LATER })
        val worker = newTestWorker()
        val startRecorder = ViewportVideoRecorder(
            context = context,
            backend = object : VideoRecordingBackend {
                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = VideoEncoderSession(codec, surface, swapChain, muxer, tempFile)
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            clockNanos = { throw IllegalStateException("Simulated post-session setup failure") },
        )
        try {
            assertFalse(startRecorder.start(VideoResolution.HD_720P))
            assertEquals(1, swapChain.destroyCalls.get())
            assertEquals(0, surface.releaseCalls.get())
            assertEquals(1, codec.stopCalls.get())
            assertEquals(1, codec.releaseCalls.get())
            assertEquals(1, muxer.releaseCalls.get())
            assertFalse(tempFile.exists())
            assertEquals(VideoRecordingState.ERROR, startRecorder.state.value.state)
        } finally {
            startRecorder.destroy()
            val _ = tempFile.delete()
        }

        val replaySurface = FakeSurfaceHandle()
        val replaySwapChain = FakeSwapChainHandle(onDestroy = { false })
        val replayCodec = FakeCodecHandle(onDequeue = { MediaCodec.INFO_TRY_AGAIN_LATER })
        val replayWorker = newTestWorker()
        val replayRecorder = ViewportVideoRecorder(
            context = context,
            backend = object : VideoRecordingBackend {
                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = throw UnsupportedOperationException()

                override fun createReplaySession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    bitrateBps: Int,
                    includeAudio: Boolean,
                ): VideoEncoderSession = VideoEncoderSession(
                    codec = replayCodec,
                    surface = replaySurface,
                    swapChain = replaySwapChain,
                    muxer = null,
                    tempFile = null,
                )
            },
            worker = replayWorker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            clockNanos = { throw IllegalStateException("Simulated replay setup failure") },
        )
        try {
            assertFalse(replayRecorder.armReplayBuffer(VideoResolution.HD_720P, audioMode = VideoAudioMode.MUTE))
            assertEquals(1, replaySwapChain.destroyCalls.get())
            assertEquals(0, replaySurface.releaseCalls.get())
            assertEquals(1, replayCodec.stopCalls.get())
            assertEquals(1, replayCodec.releaseCalls.get())
            assertEquals(VideoRecordingState.ERROR, replayRecorder.state.value.state)
        } finally {
            replayRecorder.destroy()
        }
    }

    @Test
    fun destroyWithAbandonSwapChainSkipsNativeCallsShutsDownWorkerAndStaysIdempotent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File.createTempFile("linkpoint_world_abandon_", ".mp4")
        val eosSignaled = AtomicBoolean(false)
        val step = AtomicInteger(0)
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle(onRenderFrame = { true })
        val muxer = FakeMuxerHandle()
        val codec = FakeCodecHandle(
            onSignalEos = { eosSignaled.set(true) },
            onDequeue = { info ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    else -> {
                        if (eosSignaled.get()) {
                            info.set(0, 0, 1_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            0
                        } else {
                            MediaCodec.INFO_TRY_AGAIN_LATER
                        }
                    }
                }
            },
        )
        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            backend = object : VideoRecordingBackend {
                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = VideoEncoderSession(codec, surface, swapChain, muxer, tempFile)
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
        )
        try {
            assertTrue(recorder.start(VideoResolution.HD_720P))
            recorder.destroy(abandonSwapChain = true)

            assertEquals(0, swapChain.destroyCalls.get())
            assertEquals(0, surface.releaseCalls.get())
            assertEquals(1, codec.stopCalls.get())
            assertEquals(1, codec.releaseCalls.get())
            assertEquals(1, muxer.releaseCalls.get())
            assertTrue(worker.isShutdown)
            assertFalse(
                recorder.renderFrameIfDue(
                    renderer = null,
                    view = null,
                    camera = null,
                    fovDegrees = 60f,
                    displayWidth = 1280,
                    displayHeight = 720,
                    displayAspect = 16.0 / 9.0,
                    near = 0.1f,
                    far = 100f,
                    frameTimeNanos = 1_000_000_000L,
                ),
            )

            recorder.stop(VideoStopReason.USER_STOPPED)
            recorder.destroy(abandonSwapChain = true)
            recorder.destroy()
            assertEquals(0, swapChain.destroyCalls.get())
            assertEquals(0, surface.releaseCalls.get())
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun destroyReturnsFalseOnPreOrPostDestroyFlushTimeoutAndTrueWhenHealthyOrIdle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for ((preFlushOk, stopBeforeDestroy) in listOf(false to false, true to false, false to true, true to true)) {
            val tempFile = File.createTempFile("linkpoint_world_destroy_timeout_", ".mp4")
            val eosSignaled = AtomicBoolean(false)
            val step = AtomicInteger(0)
            val surface = FakeSurfaceHandle()
            val nativeDestroyCalls = AtomicInteger(0)
            val flushAttempt = AtomicInteger(0)
            val swapChain = FakeSwapChainHandle(
                onDestroy = { flushAfter ->
                    destroyVideoSwapChainBounded(
                        timeoutNanos = 800_000_000L,
                        flushAfter = flushAfter,
                        flushAndWait = {
                            val idx = flushAttempt.incrementAndGet()
                            if (preFlushOk) idx == 1 else false
                        },
                        destroySwapChain = {
                            val _ = nativeDestroyCalls.incrementAndGet()
                        },
                    )
                },
            )
            val muxer = FakeMuxerHandle()
            val codec = FakeCodecHandle(
                onSignalEos = { eosSignaled.set(true) },
                onDequeue = { info ->
                    when (step.getAndIncrement()) {
                        0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                        else -> {
                            if (eosSignaled.get()) {
                                info.set(0, 0, 1_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                0
                            } else {
                                MediaCodec.INFO_TRY_AGAIN_LATER
                            }
                        }
                    }
                },
            )
            val worker = newTestWorker()
            val recorder = ViewportVideoRecorder(
                context = context,
                backend = object : VideoRecordingBackend {
                    override fun createSession(
                        resolution: VideoResolution,
                        targetFps: Int,
                        cacheDir: File,
                        bitrateBps: Int,
                    ): VideoEncoderSession = VideoEncoderSession(codec, surface, swapChain, muxer, tempFile)
                },
                worker = worker,
                freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            )
            try {
                assertTrue(recorder.start(VideoResolution.HD_720P))
                if (stopBeforeDestroy) {
                    recorder.stop()
                    assertEquals(1, swapChain.destroyCalls.get())
                }
                assertFalse(
                    "destroy() must return false when ${if (preFlushOk) "post-destroy" else "pre-destroy"} flush times out",
                    recorder.destroy(),
                )
                assertEquals(1, swapChain.destroyCalls.get())
                assertEquals(if (preFlushOk) 1 else 0, nativeDestroyCalls.get())
                assertEquals(0, surface.releaseCalls.get())
                assertTrue(worker.isShutdown)

                // Subsequent abandon-mode destroy from abandonResourcesCpuOnly must stay idempotent and never release surfaces.
                assertFalse(recorder.destroy(abandonSwapChain = true))
                assertEquals(1, swapChain.destroyCalls.get())
                assertEquals(0, surface.releaseCalls.get())
            } finally {
                val _ = tempFile.delete()
            }
        }

        // Idle recorder with no active swapchain must return true from destroy().
        val idleRecorder = ViewportVideoRecorder(
            context = context,
            backend = object : VideoRecordingBackend {
                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = throw UnsupportedOperationException()
            },
            worker = newTestWorker(),
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
        )
        assertTrue("Idle recorder destroy() must return true", idleRecorder.destroy())
    }

    @Test
    fun renderVideoSwapChainFrameReducesVerticalFovWhenVideoAspectExceedsDisplayAspect() {
        val displayWidth = 1080
        val displayHeight = 1920
        val displayAspect = displayWidth.toDouble() / displayHeight.toDouble()
        val displayFov = 60f

        // Case 1: Upright 16:9 video on 9:16 portrait display (videoAspect > displayAspect)
        val uprightVerticalProjections = mutableListOf<Pair<Double, Double>>()
        val uprightRendered = renderVideoSwapChainFrame(
            fovDegrees = displayFov,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            displayAspect = displayAspect,
            near = 0.1f,
            far = 500f,
            encodedWidth = 1920,
            encodedHeight = 1080,
            orientationHintDegrees = 0,
            customProjectionMatrix = null,
            onPrepareVideoAspect = null,
            onRestoreDisplayAspect = null,
            setViewport = { _, _ -> },
            setVerticalProjection = { fov, aspect, _, _ -> val _ = uprightVerticalProjections.add(fov to aspect) },
            setCustomProjection = { _, _, _ -> },
            beginFrame = { true },
            render = {},
            endFrame = {},
        )
        assertTrue(uprightRendered)
        assertEquals(2, uprightVerticalProjections.size)
        val videoAspect16x9 = 1920.0 / 1080.0
        val expectedFov16x9 = Math.toDegrees(
            2.0 * atan(tan(Math.toRadians(displayFov.toDouble()) * 0.5) * (displayAspect / videoAspect16x9)),
        )
        assertEquals(expectedFov16x9, uprightVerticalProjections[0].first, 1e-6)
        assertEquals(videoAspect16x9, uprightVerticalProjections[0].second, 1e-6)
        // Finally block restores display FOV and displayAspect
        assertEquals(displayFov.toDouble(), uprightVerticalProjections[1].first, 1e-6)
        assertEquals(displayAspect, uprightVerticalProjections[1].second, 1e-6)

        // Case 2: Rotated 90-degree output (4:5 portrait video encoded as 1360x1088 -> upright 0.8 > 9/16)
        val rotatedCustomProjections = mutableListOf<DoubleArray>()
        val rotatedVerticalRestores = mutableListOf<Pair<Double, Double>>()
        val rotatedRendered = renderVideoSwapChainFrame(
            fovDegrees = displayFov,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            displayAspect = displayAspect,
            near = 0.1f,
            far = 500f,
            encodedWidth = 1360,
            encodedHeight = 1088,
            orientationHintDegrees = 90,
            customProjectionMatrix = null,
            onPrepareVideoAspect = null,
            onRestoreDisplayAspect = null,
            setViewport = { _, _ -> },
            setVerticalProjection = { fov, aspect, _, _ -> val _ = rotatedVerticalRestores.add(fov to aspect) },
            setCustomProjection = { matrix, _, _ -> val _ = rotatedCustomProjections.add(matrix.copyOf()) },
            beginFrame = { true },
            render = {},
            endFrame = {},
        )
        assertTrue(rotatedRendered)
        assertEquals(1, rotatedCustomProjections.size)
        val videoAspect4x5 = 1088.0 / 1360.0
        val expectedFov4x5 = Math.toDegrees(
            2.0 * atan(tan(Math.toRadians(displayFov.toDouble()) * 0.5) * (displayAspect / videoAspect4x5)),
        )
        val expectedUpright4x5 = buildPerspectiveProjectionMatrix(expectedFov4x5, videoAspect4x5, 0.1, 500.0)
        val rotProj = rotatedCustomProjections.single()
        assertEquals(expectedUpright4x5[0], rotProj[1], 1e-6)
        assertEquals(-expectedUpright4x5[5], rotProj[4], 1e-6)
        // Horizontal FOV in rotated upright frame matches display horizontal FOV
        val displayHalfTanX = tan(Math.toRadians(displayFov.toDouble()) * 0.5) * displayAspect
        val videoHalfTanX = 1.0 / abs(rotProj[1])
        assertEquals(displayHalfTanX, videoHalfTanX, 1e-6)
        assertEquals(1, rotatedVerticalRestores.size)
        assertEquals(displayFov.toDouble(), rotatedVerticalRestores.single().first, 1e-6)
        assertEquals(displayAspect, rotatedVerticalRestores.single().second, 1e-6)
    }

    @Test
    fun renderVideoSwapChainFrameKeepsDisplayVerticalFovWhenVideoAspectIsNarrowerOrEqual() {
        val displayWidth = 1920
        val displayHeight = 1080
        val displayAspect = displayWidth.toDouble() / displayHeight.toDouble()
        val displayFov = 60f

        // Case 1: Square 1:1 upright video on 16:9 landscape display (videoAspect < displayAspect)
        val uprightProjections = mutableListOf<Pair<Double, Double>>()
        assertTrue(
            renderVideoSwapChainFrame(
                fovDegrees = displayFov,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                displayAspect = displayAspect,
                near = 0.1f,
                far = 500f,
                encodedWidth = 1088,
                encodedHeight = 1088,
                orientationHintDegrees = 0,
                customProjectionMatrix = null,
                onPrepareVideoAspect = null,
                onRestoreDisplayAspect = null,
                setViewport = { _, _ -> },
                setVerticalProjection = { fov, aspect, _, _ -> val _ = uprightProjections.add(fov to aspect) },
                setCustomProjection = { _, _, _ -> },
                beginFrame = { true },
                render = {},
                endFrame = {},
            ),
        )
        assertEquals(2, uprightProjections.size)
        assertEquals(displayFov.toDouble(), uprightProjections[0].first, 1e-6)
        assertEquals(1.0, uprightProjections[0].second, 1e-6)
        assertEquals(displayFov.toDouble(), uprightProjections[1].first, 1e-6)
        assertEquals(displayAspect, uprightProjections[1].second, 1e-6)

        // Case 2: Rotated 9:16 portrait video on 16:9 landscape display (videoAspect < displayAspect)
        val rotatedProjections = mutableListOf<DoubleArray>()
        assertTrue(
            renderVideoSwapChainFrame(
                fovDegrees = displayFov,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                displayAspect = displayAspect,
                near = 0.1f,
                far = 500f,
                encodedWidth = 1792,
                encodedHeight = 1008,
                orientationHintDegrees = 90,
                customProjectionMatrix = null,
                onPrepareVideoAspect = null,
                onRestoreDisplayAspect = null,
                setViewport = { _, _ -> },
                setVerticalProjection = { _, _, _, _ -> },
                setCustomProjection = { matrix, _, _ -> val _ = rotatedProjections.add(matrix.copyOf()) },
                beginFrame = { true },
                render = {},
                endFrame = {},
            ),
        )
        val expectedUpright = buildPerspectiveProjectionMatrix(displayFov.toDouble(), 1008.0 / 1792.0, 0.1, 500.0)
        assertEquals(expectedUpright[0], rotatedProjections.single()[1], 1e-6)
        assertEquals(-expectedUpright[5], rotatedProjections.single()[4], 1e-6)
    }

    @Test
    fun renderVideoSwapChainFrameWithDedicatedViewSkipsDisplayViewportRestoreWhileRestoringCamera() {
        val viewports = mutableListOf<Pair<Int, Int>>()
        val verticalProjections = mutableListOf<Pair<Double, Double>>()
        var preparedCount = 0
        var restoredCount = 0

        val rendered = renderVideoSwapChainFrame(
            fovDegrees = 60f,
            displayWidth = 1080,
            displayHeight = 2400,
            displayAspect = 1080.0 / 2400.0,
            near = 0.1f,
            far = 500f,
            encodedWidth = 1920,
            encodedHeight = 1080,
            orientationHintDegrees = 0,
            customProjectionMatrix = null,
            onPrepareVideoAspect = null,
            onRestoreDisplayAspect = null,
            setViewport = { w, h -> val _ = viewports.add(w to h) },
            setVerticalProjection = { fov, aspect, _, _ -> val _ = verticalProjections.add(fov to aspect) },
            setCustomProjection = { _, _, _ -> },
            beginFrame = { true },
            render = {},
            endFrame = {},
            restoreViewportInFinally = false,
        )

        assertTrue(rendered)
        assertEquals(
            "Dedicated video View must only be sized to encoded dimensions without restoring display dimensions",
            listOf(1920 to 1080),
            viewports,
        )
        assertEquals(2, verticalProjections.size)
        assertEquals(60.0, verticalProjections[1].first, 1e-6)
        assertEquals(1080.0 / 2400.0, verticalProjections[1].second, 1e-6)

        // Exception path with custom ARCore projection also leaves dedicated View viewport untouched
        // while still restoring the shared camera projection and ARCore display aspect.
        viewports.clear()
        val customProjections = mutableListOf<DoubleArray>()
        val arProj = buildPerspectiveProjectionMatrix(55.0, 1080.0 / 2400.0, 0.05, 100.0)
        val threw = runCatching {
            val _ = renderVideoSwapChainFrame(
                fovDegrees = 55f,
                displayWidth = 1080,
                displayHeight = 2400,
                displayAspect = 1080.0 / 2400.0,
                near = 0.05f,
                far = 100f,
                encodedWidth = 1360,
                encodedHeight = 1088,
                orientationHintDegrees = 90,
                customProjectionMatrix = arProj,
                onPrepareVideoAspect = { preparedCount++ },
                onRestoreDisplayAspect = { restoredCount++ },
                setViewport = { w, h -> val _ = viewports.add(w to h) },
                setVerticalProjection = { _, _, _, _ -> },
                setCustomProjection = { matrix, _, _ -> val _ = customProjections.add(matrix.copyOf()) },
                beginFrame = { true },
                render = { throw IllegalStateException("Simulated video pass error") },
                endFrame = {},
                restoreViewportInFinally = false,
            )
        }
        assertTrue(threw.isFailure)
        assertEquals(listOf(1360 to 1088), viewports)
        assertEquals(1, preparedCount)
        assertEquals(1, restoredCount)
        assertEquals(2, customProjections.size)
        for (i in 0 until 16) {
            assertEquals(arProj[i], customProjections[1][i], 1e-9)
        }
    }
}
