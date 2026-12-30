package app.linkpoint.viewer.world

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import com.google.android.filament.Camera
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class VideoEncoderCapabilityNegotiationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeCodecHandle(
        private val onDequeue: (MediaCodec.BufferInfo) -> Int,
        private val onSignalEos: () -> Unit = {},
        private val payload: ByteArray = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65),
    ) : VideoCodecHandle {
        val stopCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        override val outputFormat: MediaFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1792, 1008)

        override fun dequeueOutputBuffer(
            bufferInfo: MediaCodec.BufferInfo,
            timeoutUs: Long,
        ): Int = onDequeue(bufferInfo)

        override fun getOutputBuffer(index: Int): ByteBuffer? = ByteBuffer.wrap(payload)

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

    private class RecordingMuxerHandle(
        private val tempFile: File? = null,
    ) : VideoMuxerHandle {
        val events = mutableListOf<String>()
        val orientationHints = mutableListOf<Int>()
        val startCalls = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)

        override fun setOrientationHint(degrees: Int) {
            val _ = orientationHints.add(degrees)
            val _ = events.add("orientation:$degrees")
        }

        override fun addTrack(format: MediaFormat): Int {
            val _ = events.add("addTrack")
            return 0
        }

        override fun start() {
            val _ = startCalls.incrementAndGet()
            val _ = events.add("start")
        }

        override fun writeSampleData(
            trackIndex: Int,
            byteBuf: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo,
        ) {
            tempFile?.let { file ->
                val bytes = ByteArray(bufferInfo.size)
                val dup = byteBuf.duplicate()
                dup.position(bufferInfo.offset)
                dup.get(bytes)
                file.appendBytes(bytes)
            }
        }

        override fun stop() {
            val _ = stopCalls.incrementAndGet()
            val _ = events.add("stop")
        }

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
            val _ = events.add("release")
        }
    }

    private class FakeSwapChainHandle(
        private val onRender: ((encodedW: Int, encodedH: Int, orientation: Int) -> Boolean)? = null,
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
        ): Boolean = onRender?.invoke(resolution.width, resolution.height, 0) ?: true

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
            encodedWidth: Int,
            encodedHeight: Int,
            orientationHintDegrees: Int,
            customProjectionMatrix: DoubleArray?,
            onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
            onRestoreDisplayAspect: (() -> Unit)?,
            onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)?,
        ): Boolean = onRender?.invoke(encodedWidth, encodedHeight, orientationHintDegrees) ?: true

        override fun destroy(flushAfter: Boolean): Boolean {
            val _ = destroyCalls.incrementAndGet()
            return true
        }
    }

    private class FakeMediaStoreProvider : ContentProvider() {
        val insertedValues = mutableListOf<ContentValues>()
        val updatedValues = mutableListOf<ContentValues>()
        var nextId: Long = 500L
        var outputFile: File? = null

        override fun onCreate(): Boolean = true

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            values?.let { val _ = insertedValues.add(ContentValues(it)) }
            return Uri.withAppendedPath(uri, (nextId++).toString())
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            values?.let { val _ = updatedValues.add(ContentValues(it)) }
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 1

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val file = outputFile ?: return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null
    }

    private fun newTestWorker() = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LinkpointVideoCapNegotiationTest").apply { isDaemon = true }
    }

    private fun newSimulatedCodecException(message: String): MediaCodec.CodecException {
        val ctor = MediaCodec.CodecException::class.java.getDeclaredConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
        )
        ctor.isAccessible = true
        return ctor.newInstance(0, 0, message)
    }

    // ---- Capability negotiation ----

    @Test
    fun negotiatorPrefersNativePortraitOnHardwareEncoderWhenSupported() {
        val hwFull = VideoEncoderCapabilityProfile(
            codecName = "c2.qti.avc.encoder",
            isHardwareAccelerated = true,
            widthAlignment = 2,
            heightAlignment = 2,
            supportsSize = { w, h -> w <= 1920 && h <= 1920 },
            supportsSizeAndRate = { w, h, fps -> w <= 1920 && h <= 1920 && fps <= 60.0 },
        )

        val reelCandidates = VideoEncoderCapabilityNegotiator.buildCandidates(
            requestedResolution = VideoResolution.VERTICAL_9_16_1008,
            requestedBitrateBps = VideoResolution.VERTICAL_9_16_1008.bitrateBps,
            targetFps = 30,
            profiles = listOf(hwFull),
        )
        assertTrue(reelCandidates.isNotEmpty())
        val first = reelCandidates.first()
        assertEquals(VideoResolution.VERTICAL_9_16_1008, first.resolution)
        assertEquals(1008, first.encodedWidth)
        assertEquals(1792, first.encodedHeight)
        assertEquals(0, first.orientationHintDegrees)
        assertFalse(first.isRotated)
        assertEquals("c2.qti.avc.encoder", first.codecName)
    }

    @Test
    fun negotiatorSelectsRotatedLandscapeWith90DegreeHintWhenHeightCappedAt1088() {
        val hwLandscapeCapped = VideoEncoderCapabilityProfile(
            codecName = "c2.exynos.h264.encoder",
            isHardwareAccelerated = true,
            widthAlignment = 16,
            heightAlignment = 16,
            supportsSize = { w, h -> w in 64..1920 && h in 64..1088 },
            supportsSizeAndRate = { w, h, fps -> w in 64..1920 && h in 64..1088 && fps <= 30.0 },
        )
        val swFallback = VideoEncoderCapabilityProfile(
            codecName = "c2.android.avc.encoder",
            isHardwareAccelerated = false,
            widthAlignment = 2,
            heightAlignment = 2,
            supportsSize = { w, h -> w <= 1920 && h <= 1920 },
        )

        val reelCandidates = VideoEncoderCapabilityNegotiator.buildCandidates(
            requestedResolution = VideoResolution.VERTICAL_9_16_1008,
            requestedBitrateBps = VideoResolution.VERTICAL_9_16_1008.bitrateBps,
            targetFps = 30,
            profiles = listOf(swFallback, hwLandscapeCapped),
        )
        val topReel = reelCandidates.first()
        assertEquals(VideoResolution.VERTICAL_9_16_1008, topReel.resolution)
        assertEquals(1792, topReel.encodedWidth)
        assertEquals(1008, topReel.encodedHeight)
        assertEquals(90, topReel.orientationHintDegrees)
        assertTrue(topReel.isRotated)
        assertEquals(1008, topReel.displayWidth)
        assertEquals(1792, topReel.displayHeight)
        assertEquals("c2.exynos.h264.encoder", topReel.codecName)
        assertTrue(topReel.isHardwareAccelerated)

        val portraitCandidates = VideoEncoderCapabilityNegotiator.buildCandidates(
            requestedResolution = VideoResolution.PORTRAIT_4_5_1088,
            requestedBitrateBps = VideoResolution.PORTRAIT_4_5_1088.bitrateBps,
            targetFps = 30,
            profiles = listOf(hwLandscapeCapped),
        )
        val topPortrait = portraitCandidates.first()
        assertEquals(VideoResolution.PORTRAIT_4_5_1088, topPortrait.resolution)
        assertEquals(1360, topPortrait.encodedWidth)
        assertEquals(1088, topPortrait.encodedHeight)
        assertEquals(90, topPortrait.orientationHintDegrees)
        assertEquals(1088, topPortrait.displayWidth)
        assertEquals(1360, topPortrait.displayHeight)
    }

    @Test
    fun negotiatorStepsDownSameAspectAndAlignsDimensionsWhenFullSizeUnsupported() {
        // Hardware encoder rejects both 1008x1792 and 1792x1008 and 720x1280 and 1280x720,
        // accepting only <= 960 in either dimension with 32px width/height alignment.
        val hwConstrained = VideoEncoderCapabilityProfile(
            codecName = "c2.mtk.avc.encoder",
            isHardwareAccelerated = true,
            widthAlignment = 32,
            heightAlignment = 32,
            supportsSize = { w, h -> w in 64..960 && h in 64..960 && w % 32 == 0 && h % 32 == 0 },
            supportsSizeAndRate = { w, h, fps -> w in 64..960 && h in 64..960 && w % 32 == 0 && h % 32 == 0 && fps <= 30.0 },
        )

        val reelCandidates = VideoEncoderCapabilityNegotiator.buildCandidates(
            requestedResolution = VideoResolution.VERTICAL_9_16_1008,
            requestedBitrateBps = VideoResolution.VERTICAL_9_16_1008.bitrateBps,
            targetFps = 30,
            profiles = listOf(hwConstrained),
        )
        val firstReel = reelCandidates.first()
        assertEquals(VideoResolution.VERTICAL_9_16_480, firstReel.resolution)
        assertEquals(VideoAspectRatio.VERTICAL_9_16, firstReel.resolution.aspectRatio)
        assertEquals(0, firstReel.encodedWidth % 32)
        assertEquals(0, firstReel.encodedHeight % 32)
        assertEquals(480, firstReel.encodedWidth)
        // 848 aligned down to 32 -> 832
        assertEquals(832, firstReel.encodedHeight)
        assertEquals(0, firstReel.orientationHintDegrees)

        // When allowRotationFallback = false (ARCore passthrough) and height is capped at 1088,
        // 4:5 Portrait steps down upright to PORTRAIT_4_5_832 (832x1040).
        val hwLandscapeCapped = VideoEncoderCapabilityProfile(
            codecName = "c2.qti.avc.encoder",
            isHardwareAccelerated = true,
            widthAlignment = 16,
            heightAlignment = 16,
            supportsSize = { w, h -> w <= 1920 && h <= 1088 },
        )
        val arPortraitCandidates = VideoEncoderCapabilityNegotiator.buildCandidates(
            requestedResolution = VideoResolution.PORTRAIT_4_5_1088,
            requestedBitrateBps = VideoResolution.PORTRAIT_4_5_1088.bitrateBps,
            targetFps = 30,
            profiles = listOf(hwLandscapeCapped),
            allowRotationFallback = false,
        )
        val firstArPortrait = arPortraitCandidates.first()
        assertEquals(VideoResolution.PORTRAIT_4_5_832, firstArPortrait.resolution)
        assertEquals(832, firstArPortrait.encodedWidth)
        assertEquals(1040, firstArPortrait.encodedHeight)
        assertEquals(0, firstArPortrait.orientationHintDegrees)
    }

    // ---- Runtime fallback recovery without leaks ----

    @Test
    fun startRecoversFromCodecExceptionAndIllegalArgumentExceptionWithoutLeaks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val attemptedCandidates = mutableListOf<VideoEncoderCandidate>()
        val createdTempFiles = mutableListOf<File>()
        val codecs = mutableListOf<FakeCodecHandle>()
        val surfaces = mutableListOf<FakeSurfaceHandle>()
        val muxers = mutableListOf<RecordingMuxerHandle>()
        val renderedConfigs = mutableListOf<Triple<Int, Int, Int>>()

        val eosSignaled = AtomicBoolean(false)
        val dequeueStep = AtomicInteger(0)
        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            deviceTier = DeviceTier.STANDARD,
            backend = object : VideoRecordingBackend {
                override fun buildEncoderCandidates(
                    resolution: VideoResolution,
                    targetFps: Int,
                    bitrateBps: Int,
                    allowRotationFallback: Boolean,
                ): List<VideoEncoderCandidate> = listOf(
                    VideoEncoderCandidate(
                        resolution = VideoResolution.VERTICAL_9_16_1008,
                        encodedWidth = 1008,
                        encodedHeight = 1792,
                        orientationHintDegrees = 0,
                        targetFps = targetFps,
                        bitrateBps = bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                    VideoEncoderCandidate(
                        resolution = VideoResolution.VERTICAL_9_16_1008,
                        encodedWidth = 1792,
                        encodedHeight = 1008,
                        orientationHintDegrees = 90,
                        targetFps = targetFps,
                        bitrateBps = bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                    VideoEncoderCandidate(
                        resolution = VideoResolution.VERTICAL_9_16_480,
                        encodedWidth = 480,
                        encodedHeight = 848,
                        orientationHintDegrees = 0,
                        targetFps = VideoResolution.VERTICAL_9_16_480.maxFps,
                        bitrateBps = VideoResolution.VERTICAL_9_16_480.bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                )

                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = throw UnsupportedOperationException()

                override fun createSession(
                    candidate: VideoEncoderCandidate,
                    cacheDir: File,
                    includeAudio: Boolean,
                ): VideoEncoderSession {
                    val _ = attemptedCandidates.add(candidate)
                    when (attemptedCandidates.size) {
                        1 -> throw newSimulatedCodecException("Native 1008x1792 rejected")

                        2 -> throw IllegalArgumentException("Rotated 1792x1008 rejected")

                        else -> {
                            val tempFile = File.createTempFile("linkpoint_clip_fallback_", ".mp4", cacheDir)
                            val _ = createdTempFiles.add(tempFile)
                            val codec = FakeCodecHandle(
                                onSignalEos = { eosSignaled.set(true) },
                                onDequeue = { info ->
                                    when (dequeueStep.getAndIncrement()) {
                                        0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                                        1 -> {
                                            info.set(0, 5, 1_000L, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                                            0
                                        }

                                        else -> {
                                            if (eosSignaled.get()) {
                                                info.set(0, 0, 2_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                                0
                                            } else {
                                                MediaCodec.INFO_TRY_AGAIN_LATER
                                            }
                                        }
                                    }
                                },
                            )
                            val surface = FakeSurfaceHandle()
                            val muxer = RecordingMuxerHandle(tempFile)
                            val _ = codecs.add(codec)
                            val _ = surfaces.add(surface)
                            val _ = muxers.add(muxer)
                            return VideoEncoderSession(
                                codec = codec,
                                surface = surface,
                                swapChain = FakeSwapChainHandle { w, h, rot ->
                                    val _ = renderedConfigs.add(Triple(w, h, rot))
                                    true
                                },
                                muxer = muxer,
                                tempFile = tempFile,
                                negotiatedResolution = candidate.resolution,
                                encodedWidth = candidate.encodedWidth,
                                encodedHeight = candidate.encodedHeight,
                                orientationHintDegrees = candidate.orientationHintDegrees,
                                bitrateBps = candidate.bitrateBps,
                            )
                        }
                    }
                }
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
        )

        try {
            assertTrue(recorder.start(VideoResolution.VERTICAL_9_16_1008))
            assertEquals(3, attemptedCandidates.size)
            assertEquals(VideoRecordingState.RECORDING, recorder.state.value.state)
            assertEquals(VideoResolution.VERTICAL_9_16_480, recorder.state.value.resolution)
            assertEquals(480, recorder.state.value.encodedWidth)
            assertEquals(848, recorder.state.value.encodedHeight)
            assertEquals(0, recorder.state.value.orientationHintDegrees)

            recorder.stop(VideoStopReason.USER_STOPPED)
            val _ = worker.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(1, codecs.size)
            assertEquals(1, codecs.single().stopCalls.get())
            assertEquals(1, codecs.single().releaseCalls.get())
            assertEquals(1, surfaces.single().releaseCalls.get())
            assertEquals(1, muxers.single().releaseCalls.get())
            assertTrue("Temp file must be cleaned up after stop", createdTempFiles.none { it.exists() })
        } finally {
            recorder.destroy()
            createdTempFiles.forEach { val _ = it.delete() }
        }
    }

    @Test
    fun armReplayBufferRecoversFromCodecExceptionAndAppliesOrientationHintAcrossReplayAndMotionPhoto() {
        val info = ProviderInfo().apply { authority = MediaStore.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java)
            .create(info)
            .get()
        val mediaOutFile = File.createTempFile("linkpoint_replay_mediastore_", ".mp4")
        provider.outputFile = mediaOutFile
        val context = ApplicationProvider.getApplicationContext<Context>()

        val attempted = mutableListOf<VideoEncoderCandidate>()
        val replayMuxers = mutableListOf<RecordingMuxerHandle>()
        val renderedConfigs = mutableListOf<Triple<Int, Int, Int>>()
        val eosSignaled = AtomicBoolean(false)
        val dequeueStep = AtomicInteger(0)
        val keyframeBuffered = CountDownLatch(1)
        val worker = newTestWorker()
        val codec = FakeCodecHandle(
            onSignalEos = { eosSignaled.set(true) },
            onDequeue = { bufferInfo ->
                when (dequeueStep.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        bufferInfo.set(0, 5, 100_000L, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        0
                    }

                    2 -> {
                        keyframeBuffered.countDown()
                        bufferInfo.set(0, 5, 133_333L, 0)
                        0
                    }

                    else -> {
                        if (eosSignaled.get()) {
                            bufferInfo.set(0, 0, 166_666L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            0
                        } else {
                            MediaCodec.INFO_TRY_AGAIN_LATER
                        }
                    }
                }
            },
        )
        val surface = FakeSurfaceHandle()
        val recorder = ViewportVideoRecorder(
            context = context,
            deviceTier = DeviceTier.STANDARD,
            backend = object : VideoRecordingBackend {
                override fun buildEncoderCandidates(
                    resolution: VideoResolution,
                    targetFps: Int,
                    bitrateBps: Int,
                    allowRotationFallback: Boolean,
                ): List<VideoEncoderCandidate> = listOf(
                    VideoEncoderCandidate(
                        resolution = VideoResolution.VERTICAL_9_16_1008,
                        encodedWidth = 1008,
                        encodedHeight = 1792,
                        orientationHintDegrees = 0,
                        targetFps = targetFps,
                        bitrateBps = bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                    VideoEncoderCandidate(
                        resolution = VideoResolution.VERTICAL_9_16_1008,
                        encodedWidth = 1792,
                        encodedHeight = 1008,
                        orientationHintDegrees = 90,
                        targetFps = targetFps,
                        bitrateBps = bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                )

                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = throw UnsupportedOperationException()

                override fun createReplaySession(
                    candidate: VideoEncoderCandidate,
                    includeAudio: Boolean,
                ): VideoEncoderSession {
                    val _ = attempted.add(candidate)
                    if (attempted.size == 1) {
                        throw newSimulatedCodecException("Native 1008x1792 unsupported")
                    }
                    return VideoEncoderSession(
                        codec = codec,
                        surface = surface,
                        swapChain = FakeSwapChainHandle { w, h, rot ->
                            val _ = renderedConfigs.add(Triple(w, h, rot))
                            true
                        },
                        muxer = null,
                        tempFile = null,
                        negotiatedResolution = candidate.resolution,
                        encodedWidth = candidate.encodedWidth,
                        encodedHeight = candidate.encodedHeight,
                        orientationHintDegrees = candidate.orientationHintDegrees,
                        bitrateBps = candidate.bitrateBps,
                    )
                }

                override fun createMuxerForFile(file: File): VideoMuxerHandle = RecordingMuxerHandle(file).also { val _ = replayMuxers.add(it) }
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
        )

        try {
            assertTrue(recorder.armReplayBuffer(VideoResolution.VERTICAL_9_16_1008, audioMode = VideoAudioMode.MUTE))
            assertEquals(2, attempted.size)
            assertEquals(VideoRecordingState.ARMED_REPLAY, recorder.state.value.state)
            assertEquals(VideoResolution.VERTICAL_9_16_1008, recorder.state.value.resolution)
            assertEquals(90, recorder.state.value.orientationHintDegrees)
            assertEquals(1792, recorder.state.value.encodedWidth)
            assertEquals(1008, recorder.state.value.encodedHeight)
            assertEquals(1008, recorder.state.value.displayWidth)
            assertEquals(1792, recorder.state.value.displayHeight)
            assertTrue(recorder.state.value.isRotatedEncoding)

            assertTrue(
                recorder.renderFrameIfDue(
                    renderer = null,
                    view = null,
                    camera = null,
                    fovDegrees = 60f,
                    displayWidth = 1080,
                    displayHeight = 2400,
                    displayAspect = 1080.0 / 2400.0,
                    near = 0.1f,
                    far = 100f,
                    frameTimeNanos = 1_000_000_000L,
                ),
            )
            assertEquals(listOf(Triple(1792, 1008, 90)), renderedConfigs)

            assertTrue("Replay keyframe should buffer", keyframeBuffered.await(5, TimeUnit.SECONDS))

            // 1. Motion Photo extraction must apply setOrientationHint(90) before start()
            val microVideo = recorder.extractTrailingReplayMp4()
            assertNotNull(microVideo)
            assertEquals(1008, microVideo!!.width)
            assertEquals(1792, microVideo.height)
            assertEquals(1, replayMuxers.size)
            val motionMuxer = replayMuxers[0]
            assertEquals(listOf(90), motionMuxer.orientationHints)
            assertTrue(
                "setOrientationHint(90) must precede muxer.start()",
                motionMuxer.events.indexOf("orientation:90") < motionMuxer.events.indexOf("start"),
            )

            // 2. saveReplayClip must apply setOrientationHint(90) before start() and save MediaStore orientation
            assertTrue(recorder.saveReplayClip())
            runBlocking {
                val _ = recorder.state.awaitState(timeoutMs = 5_000L, what = "replay save completion") {
                    !it.isSavingReplay
                }
            }
            assertFalse(recorder.state.value.isSavingReplay)
            assertEquals(2, replayMuxers.size)
            val saveMuxer = replayMuxers[1]
            assertEquals(listOf(90), saveMuxer.orientationHints)
            assertTrue(
                "setOrientationHint(90) must precede muxer.start()",
                saveMuxer.events.indexOf("orientation:90") < saveMuxer.events.indexOf("start"),
            )
            val savedClip = recorder.state.value.lastSavedClip
            assertNotNull(savedClip)
            assertEquals(90, savedClip!!.orientationHintDegrees)
            assertEquals(1008, savedClip.displayWidth)
            assertEquals(1792, savedClip.displayHeight)
            assertTrue(provider.insertedValues.isNotEmpty())
            val inserted = provider.insertedValues.last()
            assertEquals(1008, inserted.getAsInteger(MediaStore.Video.Media.WIDTH))
            assertEquals(1792, inserted.getAsInteger(MediaStore.Video.Media.HEIGHT))
            assertEquals(90, inserted.getAsInteger(MediaStore.Video.Media.ORIENTATION))
        } finally {
            recorder.destroy()
            val _ = mediaOutFile.delete()
        }
    }

    @Test
    fun standardRecordingAppliesSetOrientationHint90BeforeMuxerStartAndSavesClipMetadata() {
        val info = ProviderInfo().apply { authority = MediaStore.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeMediaStoreProvider::class.java)
            .create(info)
            .get()
        val mediaOutFile = File.createTempFile("linkpoint_std_mediastore_", ".mp4")
        provider.outputFile = mediaOutFile
        val context = ApplicationProvider.getApplicationContext<Context>()

        val tempFile = File.createTempFile("linkpoint_clip_rotated_", ".mp4", context.cacheDir)
        val muxer = RecordingMuxerHandle(tempFile)
        val eosSignaled = AtomicBoolean(false)
        val step = AtomicInteger(0)
        val codec = FakeCodecHandle(
            onSignalEos = { eosSignaled.set(true) },
            onDequeue = { bufferInfo ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        bufferInfo.set(0, 5, 1_000L, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        0
                    }

                    else -> {
                        if (eosSignaled.get()) {
                            bufferInfo.set(0, 0, 2_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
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
            deviceTier = DeviceTier.STANDARD,
            backend = object : VideoRecordingBackend {
                override fun buildEncoderCandidates(
                    resolution: VideoResolution,
                    targetFps: Int,
                    bitrateBps: Int,
                    allowRotationFallback: Boolean,
                ): List<VideoEncoderCandidate> = listOf(
                    VideoEncoderCandidate(
                        resolution = VideoResolution.PORTRAIT_4_5_1088,
                        encodedWidth = 1360,
                        encodedHeight = 1088,
                        orientationHintDegrees = 90,
                        targetFps = targetFps,
                        bitrateBps = bitrateBps,
                        codecName = "c2.hw.avc",
                    ),
                )

                override fun createSession(
                    resolution: VideoResolution,
                    targetFps: Int,
                    cacheDir: File,
                    bitrateBps: Int,
                ): VideoEncoderSession = throw UnsupportedOperationException()

                override fun createSession(
                    candidate: VideoEncoderCandidate,
                    cacheDir: File,
                    includeAudio: Boolean,
                ): VideoEncoderSession = VideoEncoderSession(
                    codec = codec,
                    surface = FakeSurfaceHandle(),
                    swapChain = FakeSwapChainHandle(),
                    muxer = muxer,
                    tempFile = tempFile,
                    negotiatedResolution = candidate.resolution,
                    encodedWidth = candidate.encodedWidth,
                    encodedHeight = candidate.encodedHeight,
                    orientationHintDegrees = candidate.orientationHintDegrees,
                    bitrateBps = candidate.bitrateBps,
                )
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
        )

        try {
            assertTrue(recorder.start(VideoResolution.PORTRAIT_4_5_1088))
            assertTrue(
                recorder.renderFrameIfDue(
                    renderer = null,
                    view = null,
                    camera = null,
                    fovDegrees = 60f,
                    displayWidth = 1080,
                    displayHeight = 2400,
                    displayAspect = 1080.0 / 2400.0,
                    near = 0.1f,
                    far = 100f,
                    frameTimeNanos = 1_000_000_000L,
                ),
            )
            recorder.stop(VideoStopReason.USER_STOPPED)
            val _ = worker.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(90), muxer.orientationHints)
            assertTrue(
                "setOrientationHint(90) must precede muxer.start()",
                muxer.events.indexOf("orientation:90") < muxer.events.indexOf("start"),
            )
            val savedClip = recorder.state.value.lastSavedClip
            assertNotNull(savedClip)
            assertEquals(VideoResolution.PORTRAIT_4_5_1088, savedClip!!.resolution)
            assertEquals(90, savedClip.orientationHintDegrees)
            assertEquals(1088, savedClip.displayWidth)
            assertEquals(1360, savedClip.displayHeight)
            val inserted = provider.insertedValues.last()
            assertEquals(1088, inserted.getAsInteger(MediaStore.Video.Media.WIDTH))
            assertEquals(1360, inserted.getAsInteger(MediaStore.Video.Media.HEIGHT))
            assertEquals(90, inserted.getAsInteger(MediaStore.Video.Media.ORIENTATION))
        } finally {
            recorder.destroy()
            val _ = tempFile.delete()
            val _ = mediaOutFile.delete()
        }
    }

    // ---- Rotated projection & finally-block restoration ----

    @Test
    fun renderVideoSwapChainFrameRotatesProjectionAndRestoresDisplayViewportAndCameraInFinally() {
        val viewports = mutableListOf<Pair<Int, Int>>()
        val customProjections = mutableListOf<DoubleArray>()
        val verticalProjections = mutableListOf<Pair<Double, Double>>()
        var beginCount = 0
        var renderCount = 0
        var endCount = 0

        val rendered = renderVideoSwapChainFrame(
            fovDegrees = 60f,
            displayWidth = 1080,
            displayHeight = 2400,
            displayAspect = 1080.0 / 2400.0,
            near = 0.1f,
            far = 500f,
            encodedWidth = 1792,
            encodedHeight = 1008,
            orientationHintDegrees = 90,
            customProjectionMatrix = null,
            onPrepareVideoAspect = null,
            onRestoreDisplayAspect = null,
            setViewport = { w, h -> val _ = viewports.add(w to h) },
            setVerticalProjection = { fov, aspect, _, _ -> val _ = verticalProjections.add(fov to aspect) },
            setCustomProjection = { matrix, _, _ -> val _ = customProjections.add(matrix.copyOf()) },
            beginFrame = {
                beginCount++
                true
            },
            render = { renderCount++ },
            endFrame = { endCount++ },
        )

        assertTrue(rendered)
        assertEquals(1, beginCount)
        assertEquals(1, renderCount)
        assertEquals(1, endCount)
        assertEquals(listOf(1792 to 1008, 1080 to 2400), viewports)
        assertEquals(1, customProjections.size)
        // Verify rotated projection maps upright (vx, vy) to (-f*vy, (f/aspect)*vx) without stretching
        val rotProj = customProjections.single()
        val uprightAspect = 1008.0 / 1792.0
        val expectedVideoFov = computeCenterCropVideoVerticalFovDegrees(
            displayFovDegrees = 60.0,
            displayAspect = 1080.0 / 2400.0,
            videoAspect = uprightAspect,
        )
        val expectedUpright = buildPerspectiveProjectionMatrix(expectedVideoFov, uprightAspect, 0.1, 500.0)
        assertEquals(0.0, rotProj[0], 1e-6)
        assertEquals(expectedUpright[0], rotProj[1], 1e-6)
        assertEquals(-expectedUpright[5], rotProj[4], 1e-6)
        assertEquals(0.0, rotProj[5], 1e-6)
        // Determinant of upper-left 2x2 must be positive (no reflection / preserves winding)
        val det2x2 = rotProj[0] * rotProj[5] - rotProj[4] * rotProj[1]
        assertTrue("2x2 determinant must be positive: $det2x2", det2x2 > 0.0)
        // Pixel scale along both axes must match (no stretching)
        val scaleAlongEncodedX = (1792.0 * 0.5) * abs(rotProj[4])
        val scaleAlongEncodedY = (1008.0 * 0.5) * abs(rotProj[1])
        assertEquals(scaleAlongEncodedX, scaleAlongEncodedY, 1e-6)

        // Verify finally block restored original display vertical projection
        assertEquals(1, verticalProjections.size)
        assertEquals(60.0, verticalProjections.single().first, 1e-6)
        assertEquals(1080.0 / 2400.0, verticalProjections.single().second, 1e-6)
    }

    @Test
    fun renderVideoSwapChainFrameRestoresDisplayViewportAndCustomProjectionWhenRenderThrows() {
        val viewports = mutableListOf<Pair<Int, Int>>()
        val customProjections = mutableListOf<DoubleArray>()
        var preparedCount = 0
        var restoredCount = 0
        var endFrameCalled = false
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
                render = { throw IllegalStateException("Simulated Filament render failure") },
                endFrame = { endFrameCalled = true },
            )
        }

        assertTrue(threw.isFailure)
        assertTrue(endFrameCalled)
        assertEquals(1, preparedCount)
        assertEquals(1, restoredCount)
        assertEquals(listOf(1360 to 1088, 1080 to 2400), viewports)
        assertEquals(2, customProjections.size)
        // Second custom projection call in finally must restore exact original ARCore matrix
        for (i in 0 until 16) {
            assertEquals(arProj[i], customProjections[1][i], 1e-9)
        }
    }
}
