package app.linkpoint.viewer.world

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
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
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
class ViewportVideoTimelapseTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun intervalSamplingPacesOneFramePerIntervalOverWallClock() {
        val pacer = VideoFramePacer(targetFps = 30)
        pacer.configureInterval(intervalNanos = 2_000_000_000L, outputFps = 30)
        assertTrue(pacer.isIntervalMode)

        var sampled = 0
        // Simulate 60 fps ticks over 60 seconds wall clock (from t=1s..61s).
        val stepNs = 16_666_667L
        val startNs = 1_000_000_000L
        val endNs = startNs + 60_000_000_000L
        var nowNs = startNs
        while (nowNs <= endNs) {
            if (pacer.shouldEncodeFrame(nowNs)) {
                pacer.recordEncodedFrame(nowNs)
                sampled++
            }
            nowNs += stepNs
        }

        // t=0s, 2s, 4s, ..., 60s -> 31 frames (~30 frames for 60s at 2s interval).
        assertTrue("Expected 30..31 sampled frames over 60s at 2s interval, got $sampled", sampled in 30..31)
        assertEquals(sampled, pacer.encodedFrameCount)
        // Encoded output duration at 30fps is ~1 second (not 60 seconds).
        val outMs = pacer.encodedOutputDurationMs()
        assertTrue("Expected ~1000ms output duration, got ${outMs}ms", outMs in 950L..1_100L)
    }

    @Test
    fun syntheticPtsRetimingProducesMonotonicConstantFpsTimestampsAndForcesMute() {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_tl_dst_", ".mp4")
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val clockNs = AtomicLong(1_000_000_000L)
        val eosSignaled = CountDownLatch(1)
        val step = AtomicInteger(0)
        val tempFile = File.createTempFile("linkpoint_tl_src_", ".mp4")
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle()
        val muxer = RecordingMuxerHandle(tempFile)
        val includeAudioSeen = AtomicBoolean(true)
        val audioTapOpened = AtomicBoolean(false)

        // Emit 3 video frames with huge wall-clock raw PTS jumps (e.g. 2s apart) that MUST be
        // retimed to 0, 33_333, 66_666 us at 30 fps.
        val videoCodec = FakeVideoCodecHandle(
            onSignalEos = { eosSignaled.countDown() },
            onDequeue = { info ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        info.set(0, 6, 1_000_000L, 0)
                        0
                    }

                    2 -> {
                        info.set(0, 6, 3_000_000L, 0)
                        0
                    }

                    3 -> {
                        info.set(0, 6, 5_000_000L, 0)
                        0
                    }

                    4 -> {
                        assertTrue("Expected stop() to signal EOS", eosSignaled.await(5, TimeUnit.SECONDS))
                        info.set(0, 0, 7_000_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        1
                    }

                    else -> MediaCodec.INFO_TRY_AGAIN_LATER
                }
            },
        )

        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            backend = fakeBackend(videoCodec, surface, swapChain, muxer, tempFile) { includeAudio ->
                includeAudioSeen.set(includeAudio)
            },
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            audioTapProvider = VideoAudioPcmTapProvider {
                audioTapOpened.set(true)
                null
            },
            clockNanos = { clockNs.get() },
        )

        try {
            // Explicitly request WORLD_AUDIO to verify time-lapse forces MUTE.
            val started = recorder.start(
                resolution = VideoResolution.HD_720P,
                metadata = SnapshotMetadata(regionName = "Ahern"),
                audioMode = VideoAudioMode.WORLD_AUDIO,
                captureMode = VideoCaptureMode.TIMELAPSE,
                timelapseConfig = TimelapseConfig(intervalMs = 2_000L, outputFps = 30),
            )
            assertTrue("Expected time-lapse start to succeed", started)
            assertFalse("Backend must NOT include audio in time-lapse mode", includeAudioSeen.get())
            assertFalse("Audio tap must NOT be opened in time-lapse mode", audioTapOpened.get())
            assertTrue("Snapshot must report timelapse mode", recorder.state.value.isTimelapseMode)
            assertEquals(VideoCaptureMode.TIMELAPSE, recorder.state.value.captureMode)

            // Render 3 frames spaced 2s apart in wall-clock time.
            assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))
            val _ = clockNs.addAndGet(2_000_000_000L)
            assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))
            val _ = clockNs.addAndGet(2_000_000_000L)
            assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))

            recorder.stop(VideoStopReason.USER_STOPPED)
            val _ = worker.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(VideoRecordingState.IDLE, recorder.state.value.state)
            assertNotNull("Expected saved clip", recorder.state.value.lastSavedClip)
            val videoPts = muxer.samplesByTrack[0].orEmpty()
            assertEquals("Expected 3 muxed video samples", 3, videoPts.size)
            assertEquals(listOf(0L, 33_333L, 66_666L), videoPts)
            assertEquals("Expected single video track only", 1, muxer.tracksAdded.size)
        } finally {
            recorder.destroy()
            val _ = tempFile.delete()
            val _ = destFile.delete()
        }
    }

    @Test
    fun longWallClockTimelapseExceedingThreeMinutesDoesNotHitRealtimeMaxDuration() {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_tl_long_dst_", ".mp4")
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val clockNs = AtomicLong(1_000_000_000L)
        val eosSignaled = CountDownLatch(1)
        val step = AtomicInteger(0)
        val tempFile = File.createTempFile("linkpoint_tl_long_src_", ".mp4")
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle()
        val muxer = RecordingMuxerHandle(tempFile)

        val videoCodec = FakeVideoCodecHandle(
            onSignalEos = { eosSignaled.countDown() },
            onDequeue = { info ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        info.set(0, 6, 1_000_000L, 0)
                        0
                    }

                    2 -> {
                        assertTrue(eosSignaled.await(5, TimeUnit.SECONDS))
                        info.set(0, 0, 2_000_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        1
                    }

                    else -> MediaCodec.INFO_TRY_AGAIN_LATER
                }
            },
        )

        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            backend = fakeBackend(videoCodec, surface, swapChain, muxer, tempFile),
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            clockNanos = { clockNs.get() },
        )

        try {
            assertTrue(
                recorder.start(
                    resolution = VideoResolution.HD_720P,
                    metadata = SnapshotMetadata(regionName = "Ahern"),
                    maxDurationMs = 60_000L, // 60s encoded output cap
                    captureMode = VideoCaptureMode.TIMELAPSE,
                    timelapseConfig = TimelapseConfig(intervalMs = 10_000L, outputFps = 30),
                ),
            )

            // Advance 5 minutes (300s) wall-clock, sampling every 10s (30 frames = 1s output).
            // Must remain RECORDING because encoded output (1s) << 60s cap.
            for (i in 0 until 30) {
                assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))
                val _ = clockNs.addAndGet(10_000_000_000L)
            }
            assertEquals(VideoRecordingState.RECORDING, recorder.state.value.state)
            assertEquals(30, recorder.state.value.encodedFrames)

            recorder.stop(VideoStopReason.USER_STOPPED)
            val _ = worker.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(VideoStopReason.USER_STOPPED, recorder.state.value.lastStopReason)
        } finally {
            recorder.destroy()
            val _ = tempFile.delete()
            val _ = destFile.delete()
        }
    }

    @Test
    fun skyHyperlapseAdvancesCallbackPerFrameAndStopsAtTargetFrameCount() {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_hl_dst_", ".mp4")
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val clockNs = AtomicLong(1_000_000_000L)
        val eosSignaled = CountDownLatch(1)
        val step = AtomicInteger(0)
        val tempFile = File.createTempFile("linkpoint_hl_src_", ".mp4")
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle()
        val muxer = RecordingMuxerHandle(tempFile)
        val encodedCallbacks = CopyOnWriteArrayList<Int>()

        val videoCodec = FakeVideoCodecHandle(
            onSignalEos = { eosSignaled.countDown() },
            onDequeue = { info ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        info.set(0, 6, 1_000_000L, 0)
                        0
                    }

                    2 -> {
                        assertTrue(eosSignaled.await(5, TimeUnit.SECONDS))
                        info.set(0, 0, 2_000_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        1
                    }

                    else -> MediaCodec.INFO_TRY_AGAIN_LATER
                }
            },
        )

        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            backend = fakeBackend(videoCodec, surface, swapChain, muxer, tempFile),
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            clockNanos = { clockNs.get() },
        )

        try {
            assertTrue(
                recorder.start(
                    resolution = VideoResolution.HD_720P,
                    metadata = SnapshotMetadata(regionName = "Ahern"),
                    captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
                    timelapseConfig = TimelapseConfig(
                        intervalMs = 1_000L,
                        outputFps = 30,
                        targetFrameCount = 5,
                    ),
                    onTimelapseFrameEncoded = { count -> encodedCallbacks.add(count) },
                ),
            )

            for (i in 0 until 5) {
                assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))
                val _ = clockNs.addAndGet(1_000_000_000L)
            }
            val _ = worker.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf(1, 2, 3, 4, 5), encodedCallbacks.toList())
            assertEquals(VideoRecordingState.IDLE, recorder.state.value.state)
            assertEquals(VideoStopReason.USER_STOPPED, recorder.state.value.lastStopReason)
            assertNotNull(recorder.state.value.lastSavedClip)
        } finally {
            recorder.destroy()
            val _ = tempFile.delete()
            val _ = destFile.delete()
        }
    }

    @Test
    fun destroyFinalizesActiveTimelapseGracefully() {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_tl_destroy_dst_", ".mp4")
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val clockNs = AtomicLong(1_000_000_000L)
        val eosSignaled = CountDownLatch(1)
        val step = AtomicInteger(0)
        val tempFile = File.createTempFile("linkpoint_tl_destroy_src_", ".mp4")
        val surface = FakeSurfaceHandle()
        val swapChain = FakeSwapChainHandle()
        val muxer = RecordingMuxerHandle(tempFile)

        val videoCodec = FakeVideoCodecHandle(
            onSignalEos = { eosSignaled.countDown() },
            onDequeue = { info ->
                when (step.getAndIncrement()) {
                    0 -> MediaCodec.INFO_OUTPUT_FORMAT_CHANGED

                    1 -> {
                        info.set(0, 6, 1_000_000L, 0)
                        0
                    }

                    2 -> {
                        assertTrue(eosSignaled.await(5, TimeUnit.SECONDS))
                        info.set(0, 0, 2_000_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        1
                    }

                    else -> MediaCodec.INFO_TRY_AGAIN_LATER
                }
            },
        )

        val worker = newTestWorker()
        val recorder = ViewportVideoRecorder(
            context = context,
            backend = fakeBackend(videoCodec, surface, swapChain, muxer, tempFile),
            worker = worker,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            clockNanos = { clockNs.get() },
        )

        try {
            assertTrue(
                recorder.start(
                    resolution = VideoResolution.HD_720P,
                    metadata = SnapshotMetadata(regionName = "Ahern"),
                    captureMode = VideoCaptureMode.TIMELAPSE,
                    timelapseConfig = TimelapseConfig(intervalMs = 2_000L, outputFps = 30),
                ),
            )
            assertTrue(recorder.simulateEncodedFrameForTest(clockNs.get()))

            recorder.destroy()

            assertEquals(VideoRecordingState.IDLE, recorder.state.value.state)
            assertEquals(1, swapChain.destroyCalls.get())
            assertEquals(1, videoCodec.releaseCalls.get())
            assertEquals(1, muxer.releaseCalls.get())
        } finally {
            val _ = tempFile.delete()
            val _ = destFile.delete()
        }
    }

    private fun newTestWorker() = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LinkpointVideoTimelapseTest").apply { isDaemon = true }
    }

    private fun fakeBackend(
        videoCodec: VideoCodecHandle,
        surface: VideoSurfaceHandle,
        swapChain: VideoSwapChainHandle,
        muxer: VideoMuxerHandle,
        tempFile: File,
        onCreate: (includeAudio: Boolean) -> Unit = {},
    ): VideoRecordingBackend = object : VideoRecordingBackend {
        override fun createSession(
            resolution: VideoResolution,
            targetFps: Int,
            cacheDir: File,
            bitrateBps: Int,
        ): VideoEncoderSession {
            onCreate(false)
            return VideoEncoderSession(videoCodec, surface, swapChain, muxer, tempFile, null)
        }

        override fun createSession(
            resolution: VideoResolution,
            targetFps: Int,
            cacheDir: File,
            bitrateBps: Int,
            includeAudio: Boolean,
        ): VideoEncoderSession {
            onCreate(includeAudio)
            return VideoEncoderSession(videoCodec, surface, swapChain, muxer, tempFile, null)
        }
    }

    private class FakeSurfaceHandle : VideoSurfaceHandle {
        val releaseCalls = AtomicInteger(0)
        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class FakeSwapChainHandle : VideoSwapChainHandle {
        override val filamentSwapChain: com.google.android.filament.SwapChain? = null
        val destroyCalls = AtomicInteger(0)
        override fun destroy(flushAfter: Boolean): Boolean {
            val _ = destroyCalls.incrementAndGet()
            return true
        }
    }

    private class RecordingMuxerHandle(
        private val file: File,
    ) : VideoMuxerHandle {
        val tracksAdded = CopyOnWriteArrayList<MediaFormat>()
        val startCalls = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        val samplesByTrack = mutableMapOf<Int, MutableList<Long>>()

        override fun addTrack(format: MediaFormat): Int {
            tracksAdded.add(format)
            val idx = tracksAdded.size - 1
            samplesByTrack[idx] = mutableListOf()
            return idx
        }

        override fun start() {
            val _ = startCalls.incrementAndGet()
        }

        override fun writeSampleData(
            trackIndex: Int,
            byteBuf: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo,
        ) {
            val bytes = ByteArray(bufferInfo.size)
            val dup = byteBuf.duplicate()
            dup.position(bufferInfo.offset)
            dup.limit(bufferInfo.offset + bufferInfo.size)
            dup.get(bytes)
            FileOutputStream(file, true).use { it.write(bytes) }
            samplesByTrack.getOrPut(trackIndex) { mutableListOf() }.add(bufferInfo.presentationTimeUs)
        }

        override fun stop() {
            val _ = stopCalls.incrementAndGet()
        }

        override fun release() {
            val _ = releaseCalls.incrementAndGet()
        }
    }

    private class FakeVideoCodecHandle(
        private val onDequeue: (MediaCodec.BufferInfo) -> Int,
        private val onSignalEos: () -> Unit = {},
    ) : VideoCodecHandle {
        val stopCalls = AtomicInteger(0)
        val releaseCalls = AtomicInteger(0)
        override val outputFormat: MediaFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 1280, 720)
        private val sampleBytes = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)

        override fun dequeueOutputBuffer(bufferInfo: MediaCodec.BufferInfo, timeoutUs: Long): Int = onDequeue(bufferInfo)

        override fun getOutputBuffer(index: Int): ByteBuffer = ByteBuffer.wrap(sampleBytes.copyOf())

        override fun releaseOutputBuffer(index: Int, render: Boolean) = Unit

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

    private class FakeMediaStoreProvider : ContentProvider() {
        var openFileBehavior: ((Uri) -> ParcelFileDescriptor?)? = null
        private var nextId = 200L

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri = ContentUris.withAppendedId(uri, nextId++)

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = openFileBehavior?.invoke(uri)

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 1

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 1

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String = ViewportVideoMediaStore.MIME_VIDEO_MP4
    }

    private fun setupFakeMediaStore(): Pair<Context, FakeMediaStoreProvider> {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = Robolectric.setupContentProvider(FakeMediaStoreProvider::class.java, MediaStore.AUTHORITY)
        return context to provider
    }
}
