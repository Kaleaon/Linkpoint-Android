package app.linkpoint.viewer.world

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.TestLinkpointApp
import com.google.android.filament.Camera
import com.google.android.filament.Renderer
import com.google.android.filament.View
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ViewportVideoRecorderTest {

    private class FakeVideoMediaStoreProvider : ContentProvider() {
        val insertedValues = mutableListOf<ContentValues>()
        val updatedValues = mutableListOf<Pair<Uri, ContentValues>>()
        val deletedUris = mutableListOf<Uri>()
        var nextId: Long = 100L
        var openFileBehavior: (Uri) -> ParcelFileDescriptor? = { null }
        var updateBehavior: ((Uri, ContentValues?) -> Int)? = null

        override fun onCreate(): Boolean = true

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri {
            values?.let { insertedValues.add(ContentValues(it)) }
            return Uri.withAppendedPath(uri, (nextId++).toString())
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            updateBehavior?.let { return it(uri, values) }
            values?.let { updatedValues.add(uri to ContentValues(it)) }
            return 1
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            deletedUris.add(uri)
            return 1
        }

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? = openFileBehavior(uri)

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null
    }

    private fun setupFakeMediaStore(): Pair<Context, FakeVideoMediaStoreProvider> {
        val info = ProviderInfo().apply { authority = MediaStore.AUTHORITY }
        val provider = Robolectric.buildContentProvider(FakeVideoMediaStoreProvider::class.java)
            .create(info)
            .get()
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        return appContext to provider
    }

    // ---- State machine transitions ----

    @Test
    fun stateMachineEnforcesValidLifecycleTransitions() {
        val sm = VideoRecorderStateMachine()
        assertEquals(VideoRecordingState.IDLE, sm.state)

        // Cannot stop or markStarted while IDLE
        assertFalse(sm.beginStop(VideoStopReason.USER_STOPPED))
        assertFalse(sm.markStarted())
        assertFalse(sm.markStopped())

        // IDLE -> STARTING -> RECORDING
        assertTrue(sm.beginStart())
        assertEquals(VideoRecordingState.STARTING, sm.state)
        assertFalse("Double start while STARTING must be rejected", sm.beginStart())

        assertTrue(sm.markStarted())
        assertEquals(VideoRecordingState.RECORDING, sm.state)
        assertFalse("Double start while RECORDING must be rejected", sm.beginStart())

        // RECORDING -> STOPPING -> IDLE
        assertTrue(sm.beginStop(VideoStopReason.USER_STOPPED))
        assertEquals(VideoRecordingState.STOPPING, sm.state)
        assertEquals(VideoStopReason.USER_STOPPED, sm.activeStopReason)
        assertFalse("Double stop while STOPPING must be rejected", sm.beginStop(VideoStopReason.BACKGROUNDED))

        assertTrue(sm.markStopped())
        assertEquals(VideoRecordingState.IDLE, sm.state)
    }

    @Test
    fun stateMachineAllowsBackgroundAndThermalStopAndErrorRecovery() {
        val sm = VideoRecorderStateMachine()
        assertTrue(sm.beginStart())
        assertTrue(sm.markStarted())
        assertTrue(sm.beginStop(VideoStopReason.SEVERE_THERMAL))
        assertEquals(VideoStopReason.SEVERE_THERMAL, sm.activeStopReason)
        assertTrue(sm.markStopped())

        assertTrue(sm.beginStart())
        sm.markFailed("Encoder busy", VideoStopReason.ENCODER_ERROR)
        assertEquals(VideoRecordingState.ERROR, sm.state)
        assertEquals("Encoder busy", sm.lastError)

        // Restarting from ERROR clears previous error and stop reason
        assertTrue(sm.beginStart())
        assertEquals(VideoRecordingState.STARTING, sm.state)
        assertNull(sm.lastError)
        assertNull(sm.activeStopReason)

        // Stopping while still STARTING (e.g. backgrounded mid-init) is allowed
        assertTrue(sm.beginStop(VideoStopReason.BACKGROUNDED))
        assertEquals(VideoStopReason.BACKGROUNDED, sm.activeStopReason)
    }

    // ---- Frame pacing math ----

    @Test
    fun framePacerCaps60HzDisplayTo30Fps() {
        val pacer = VideoFramePacer(targetFps = 30)
        val step60HzNs = 16_666_667L // ~60 Hz
        var nowNs = 1_000_000_000L
        var encoded = 0
        for (i in 0 until 60) {
            if (pacer.shouldEncodeFrame(nowNs)) {
                pacer.recordEncodedFrame(nowNs)
                encoded++
            }
            nowNs += step60HzNs
        }
        assertEquals(30, encoded)
        assertEquals(30, pacer.encodedFrameCount)
    }

    @Test
    fun framePacerCaps90HzAnd120HzDisplaysTo30Fps() {
        val pacer90 = VideoFramePacer(targetFps = 30)
        var now90 = 1_000_000_000L
        for (i in 0 until 90) {
            if (pacer90.shouldEncodeFrame(now90)) {
                pacer90.recordEncodedFrame(now90)
            }
            now90 += 11_111_111L // ~90 Hz
        }
        assertEquals(30, pacer90.encodedFrameCount)

        val pacer120 = VideoFramePacer(targetFps = 30)
        var now120 = 1_000_000_000L
        for (i in 0 until 120) {
            if (pacer120.shouldEncodeFrame(now120)) {
                pacer120.recordEncodedFrame(now120)
            }
            now120 += 8_333_333L // ~120 Hz
        }
        assertEquals(30, pacer120.encodedFrameCount)
    }

    @Test
    fun framePacerRejectsInvalidTimestampsAndComputesDuration() {
        val pacer = VideoFramePacer(targetFps = 30)
        assertFalse(pacer.shouldEncodeFrame(0L))
        assertFalse(pacer.shouldEncodeFrame(-100L))
        assertEquals(0L, pacer.elapsedMs(1_000_000_000L))
        assertEquals(0L, pacer.recordedDurationMs())

        val startNs = 10_000_000_000L
        assertTrue(pacer.shouldEncodeFrame(startNs))
        pacer.recordEncodedFrame(startNs)
        assertFalse("Duplicate timestamp must be skipped", pacer.shouldEncodeFrame(startNs))
        assertFalse("Out-of-order timestamp must be skipped", pacer.shouldEncodeFrame(startNs - 1L))
        assertTrue("Single-frame clip reports at least one frame interval", pacer.recordedDurationMs() >= 33L)

        val secondNs = startNs + 1_500_000_000L
        assertTrue(pacer.shouldEncodeFrame(secondNs))
        pacer.recordEncodedFrame(secondNs)
        assertEquals(1_500L, pacer.elapsedMs(secondNs))
        assertEquals(1_500L, pacer.recordedDurationMs())

        pacer.reset()
        assertEquals(0, pacer.encodedFrameCount)
        assertEquals(0L, pacer.recordedDurationMs())
    }

    // ---- MediaStore metadata formatting & share intent ----

    @Test
    fun formatClipDisplayNameAndDurationLabel() {
        val fixedTime = Instant.parse("2026-12-15T18:30:45Z")
        val withLocation = SnapshotMetadata(
            regionName = "Ahern Plaza / Main",
            x = 128,
            y = 64,
            z = 25,
            includeLocation = true,
            capturedAt = fixedTime,
        )
        val nameWithRegion = ViewportVideoMediaStore.formatClipDisplayName(withLocation, fixedTime)
        assertTrue(nameWithRegion.startsWith("Linkpoint_Ahern_Plaza"))
        assertTrue(nameWithRegion.contains("Main"))
        assertFalse(nameWithRegion.contains("/"))
        assertFalse(nameWithRegion.contains(" "))
        assertTrue(nameWithRegion.endsWith(".mp4"))

        val withoutLocation = withLocation.copy(includeLocation = false)
        val namePrivate = ViewportVideoMediaStore.formatClipDisplayName(withoutLocation, fixedTime)
        assertFalse(namePrivate.contains("Ahern"))
        assertTrue(namePrivate.startsWith("Linkpoint_"))
        assertTrue(namePrivate.endsWith(".mp4"))

        assertEquals("00:00", ViewportVideoMediaStore.formatDurationLabel(0L))
        assertEquals("00:00", ViewportVideoMediaStore.formatDurationLabel(-500L))
        assertEquals("00:05", ViewportVideoMediaStore.formatDurationLabel(5_400L))
        assertEquals("01:05", ViewportVideoMediaStore.formatDurationLabel(65_000L))
        assertEquals("61:01", ViewportVideoMediaStore.formatDurationLabel(3_661_000L))
    }

    @Test
    fun buildVideoContentValuesPopulatesMoviesLinkpointAndRespectsPrivacyFlags() {
        val metadata = SnapshotMetadata(
            regionName = "Sandbox Island",
            parcelName = "Builder Skybox",
            x = 100,
            y = 200,
            z = 500,
            photographerName = "Creator Resident",
            includeLocation = true,
            includePhotographer = true,
            capturedAt = Instant.parse("2026-12-15T18:30:45Z"),
        )
        val values = ViewportVideoMediaStore.buildVideoContentValues(
            displayName = "Linkpoint_Sandbox_Island_20261215_183045.mp4",
            metadata = metadata,
            durationMs = 12_500L,
            resolution = VideoResolution.FHD_1080P,
            sizeBytes = 4_096L,
        )

        assertEquals("Linkpoint_Sandbox_Island_20261215_183045.mp4", values.getAsString(MediaStore.Video.Media.DISPLAY_NAME))
        assertEquals("Linkpoint_Sandbox_Island_20261215_183045", values.getAsString(MediaStore.Video.Media.TITLE))
        assertEquals("video/mp4", values.getAsString(MediaStore.Video.Media.MIME_TYPE))
        assertEquals("${Environment.DIRECTORY_MOVIES}/Linkpoint", values.getAsString(MediaStore.Video.Media.RELATIVE_PATH))
        assertEquals(1, values.getAsInteger(MediaStore.Video.Media.IS_PENDING))
        assertEquals(1920, values.getAsInteger(MediaStore.Video.Media.WIDTH))
        assertEquals(1080, values.getAsInteger(MediaStore.Video.Media.HEIGHT))
        assertEquals(12_500L, values.getAsLong(MediaStore.Video.Media.DURATION))
        assertEquals(4_096L, values.getAsLong(MediaStore.Video.Media.SIZE))
        val desc = values.getAsString(MediaStore.Video.Media.DESCRIPTION)
        assertNotNull(desc)
        assertTrue(desc!!.contains("Builder Skybox — Sandbox Island"))
        assertTrue(desc.contains("https://maps.secondlife.com/secondlife/Sandbox%20Island/100/200/500"))
        assertTrue(desc.contains("Filmed by Creator Resident"))
        assertEquals(
            "https://maps.secondlife.com/secondlife/Sandbox%20Island/100/200/500",
            values.getAsString(MediaStore.Video.Media.TAGS),
        )

        // Private metadata must omit region, parcel, SLURL, and photographer
        val privateValues = ViewportVideoMediaStore.buildVideoContentValues(
            displayName = "Linkpoint_20261215_183045.mp4",
            metadata = metadata.copy(includeLocation = false, includePhotographer = false),
            durationMs = 3_000L,
            resolution = VideoResolution.HD_720P,
        )
        assertNull(privateValues.getAsString(MediaStore.Video.Media.DESCRIPTION))
        assertNull(privateValues.getAsString(MediaStore.Video.Media.TAGS))
        assertEquals(1280, privateValues.getAsInteger(MediaStore.Video.Media.WIDTH))
        assertEquals(720, privateValues.getAsInteger(MediaStore.Video.Media.HEIGHT))
    }

    @Test
    fun buildVideoShareIntentIncludesMp4MimeAndOptionalSlurlCaption() {
        val uri = Uri.parse("content://media/external/video/media/100")
        val metadata = SnapshotMetadata(
            regionName = "Ahern",
            parcelName = "Welcome Hub",
            x = 128,
            y = 128,
            z = 25,
            includeLocation = true,
        )
        val chooser = ViewportVideoMediaStore.buildVideoShareIntent(
            uri = uri,
            metadata = metadata,
            chooserTitle = "Share Video Clip",
        )
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val inner = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(inner)
        assertEquals(Intent.ACTION_SEND, inner!!.action)
        assertEquals("video/mp4", inner.type)
        assertEquals(uri, IntentCompat.getParcelableExtra(inner, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(
            SnapshotCapture.buildShareCaption(metadata),
            inner.getStringExtra(Intent.EXTRA_TEXT),
        )
        assertTrue((inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun saveVideoFileToMediaStoreWritesBytesAndClearsIsPendingOnSuccess() {
        val (context, provider) = setupFakeMediaStore()
        val sourceFile = File.createTempFile("linkpoint_video_src_", ".mp4")
        val destFile = File.createTempFile("linkpoint_video_dst_", ".mp4")
        try {
            val payload = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
            sourceFile.writeBytes(payload)
            provider.openFileBehavior = {
                ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
            }

            val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
                context = context,
                sourceFile = sourceFile,
                displayName = "Linkpoint_Ahern_20261215.mp4",
                metadata = SnapshotMetadata(regionName = "Ahern", x = 128, y = 128, z = 25),
                durationMs = 4_200L,
                resolution = VideoResolution.HD_720P,
            )

            assertNotNull(savedUri)
            assertArrayEquals(payload, destFile.readBytes())
            assertEquals(1, provider.insertedValues.size)
            assertEquals(1, provider.insertedValues.single().getAsInteger(MediaStore.Video.Media.IS_PENDING))
            assertEquals(1, provider.updatedValues.size)
            assertEquals(0, provider.updatedValues.single().second.getAsInteger(MediaStore.Video.Media.IS_PENDING))
            assertTrue(provider.deletedUris.isEmpty())
        } finally {
            val _ = sourceFile.delete()
            val _ = destFile.delete()
        }
    }

    @Test
    fun saveVideoFileToMediaStoreDeletesPendingRowWhenOutputStreamIsNull() {
        val (context, provider) = setupFakeMediaStore()
        val sourceFile = File.createTempFile("linkpoint_video_null_stream_", ".mp4")
        try {
            sourceFile.writeBytes(byteArrayOf(1, 2, 3, 4))
            provider.openFileBehavior = { null }

            val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
                context = context,
                sourceFile = sourceFile,
                displayName = "Linkpoint_fail.mp4",
                metadata = null,
                durationMs = 1_000L,
                resolution = VideoResolution.HD_720P,
            )

            assertNull(savedUri)
            assertEquals(1, provider.insertedValues.size)
            assertEquals(1, provider.deletedUris.size)
            assertTrue(provider.updatedValues.isEmpty())
        } finally {
            val _ = sourceFile.delete()
        }
    }

    // ---- Tier caps, storage preflight, duration/size auto-stop, and orphan cleanup ----

    @Test
    fun videoResolutionTierHelpersClampConstrainedAndPreserveStandardAndHighEnd() {
        assertEquals(listOf(VideoResolution.SD_480P), VideoResolution.allowedForTier(DeviceTier.CONSTRAINED))
        assertEquals(VideoResolution.SD_480P, VideoResolution.clampForTier(VideoResolution.FHD_1080P, DeviceTier.CONSTRAINED))
        assertEquals(VideoResolution.SD_480P, VideoResolution.clampForTier(VideoResolution.HD_720P, DeviceTier.CONSTRAINED))
        assertEquals(VideoResolution.SD_480P, VideoResolution.defaultForTier(DeviceTier.CONSTRAINED))

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(VideoResolution.allowedForTier(tier).contains(VideoResolution.FHD_1080P))
            assertEquals(VideoResolution.FHD_1080P, VideoResolution.clampForTier(VideoResolution.FHD_1080P, tier))
            assertEquals(VideoResolution.HD_720P, VideoResolution.defaultForTier(tier))
        }
    }

    @Test
    fun startRejectsWhenFreeDiskSpaceIsBelowReserveWithoutCreatingTempFile() {
        val (context, _) = setupFakeMediaStore()
        val _ = ViewportVideoRecorder.cleanupOrphanClips(context.cacheDir)
        var sessionCreated = false
        val recorder = ViewportVideoRecorder(
            context = context,
            engine = null,
            deviceTier = DeviceTier.CONSTRAINED,
            minFreeDiskBytes = 256L * 1024L * 1024L,
            freeDiskBytesProvider = { 32L * 1024L * 1024L },
            sessionFactory = { _, _, _ ->
                sessionCreated = true
                error("Session must not be created when storage is below reserve")
            },
        )
        try {
            val started = recorder.start(VideoResolution.FHD_1080P)
            assertFalse(started)
            assertFalse(sessionCreated)
            val snap = recorder.state.value
            assertEquals(VideoRecordingState.ERROR, snap.state)
            assertEquals(VideoStopReason.LOW_STORAGE, snap.lastStopReason)
            assertEquals(VideoResolution.SD_480P, snap.resolution)
            assertNotNull(snap.errorMessage)
            assertTrue(snap.errorMessage!!.contains("256 MB"))
            val leftover = context.cacheDir.listFiles().orEmpty()
                .filter { it.name.startsWith(ViewportVideoRecorder.TEMP_CLIP_PREFIX) }
            assertTrue("No temp clip file may be created on preflight failure", leftover.isEmpty())
        } finally {
            recorder.destroy()
        }
    }

    @Test
    fun durationCapTriggersCleanAutoStopFinalizesMp4AndClampsConstrainedResolution() = runBlocking {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_video_dur_dst_", ".mp4")
        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte())
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val capturedResolution = AtomicReference<VideoResolution?>(null)
        val capturedFps = AtomicReference<Int?>(null)
        val createdTempFile = AtomicReference<File?>(null)
        val drainReleased = CountDownLatch(1)

        val recorder = ViewportVideoRecorder(
            context = context,
            engine = null,
            deviceTier = DeviceTier.CONSTRAINED,
            maxDurationMs = 1_000L,
            minFreeDiskBytes = 1L,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            sessionFactory = { res, fps, tempFile ->
                capturedResolution.set(res)
                capturedFps.set(fps)
                createdTempFile.set(tempFile)
                tempFile.writeBytes(payload)
                object : VideoRecordingSession {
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
                    ): Boolean = true

                    override fun drainEncoderLoop(
                        drainShouldStop: AtomicBoolean,
                        maxTempFileBytes: Long,
                        tempFile: File,
                        onFileSizeCapReached: () -> Unit,
                    ) {
                        val _ = drainReleased.await(5, TimeUnit.SECONDS)
                    }

                    override fun detachSwapChainAndSignalEos() {
                        drainReleased.countDown()
                    }

                    override fun drainRemainingUntilEosAndRelease() = Unit

                    override fun releaseOnSetupError() = Unit
                }
            },
        )
        try {
            assertTrue(recorder.start(VideoResolution.FHD_1080P))
            assertEquals(VideoResolution.SD_480P, capturedResolution.get())
            assertEquals(24, capturedFps.get())

            val t0 = 10_000_000_000L
            assertTrue(
                recorder.renderFrameIfDue(null, null, null, 60f, 1280, 720, 16.0 / 9.0, 0.1f, 500f, t0),
            )
            // Advance past maxDurationMs (1000 ms) -> triggers clean auto-stop
            val _ = recorder.renderFrameIfDue(
                null,
                null,
                null,
                60f,
                1280,
                720,
                16.0 / 9.0,
                0.1f,
                500f,
                t0 + 1_200_000_000L,
            )

            val finalState = withTimeout(5_000L) {
                recorder.state.first { it.state == VideoRecordingState.IDLE && it.lastStopReason == VideoStopReason.MAX_DURATION_REACHED }
            }
            assertNotNull(finalState.lastSavedClip)
            assertEquals(VideoResolution.SD_480P, finalState.lastSavedClip!!.resolution)
            assertArrayEquals(payload, destFile.readBytes())
            assertFalse("Temp clip file must be deleted after finalization", createdTempFile.get()!!.exists())
        } finally {
            drainReleased.countDown()
            recorder.destroy()
            val _ = destFile.delete()
        }
    }

    @Test
    fun fileSizeCapTriggersCleanAutoStopAndFinalizesMp4() = runBlocking {
        val (context, provider) = setupFakeMediaStore()
        val destFile = File.createTempFile("linkpoint_video_size_dst_", ".mp4")
        val payload = ByteArray(1024) { idx -> (idx and 0xFF).toByte() }
        provider.openFileBehavior = {
            ParcelFileDescriptor.open(destFile, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE)
        }

        val frameEncodedLatch = CountDownLatch(1)
        val createdTempFile = AtomicReference<File?>(null)
        val recorder = ViewportVideoRecorder(
            context = context,
            engine = null,
            deviceTier = DeviceTier.STANDARD,
            maxDurationMs = 60_000L,
            maxTempFileBytes = 512L,
            minFreeDiskBytes = 1L,
            freeDiskBytesProvider = { 1024L * 1024L * 1024L },
            dispatchAutoStop = { action -> action() },
            sessionFactory = { _, _, tempFile ->
                createdTempFile.set(tempFile)
                object : VideoRecordingSession {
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
                    ): Boolean = true

                    override fun drainEncoderLoop(
                        drainShouldStop: AtomicBoolean,
                        maxTempFileBytes: Long,
                        tempFile: File,
                        onFileSizeCapReached: () -> Unit,
                    ) {
                        val _ = frameEncodedLatch.await(5, TimeUnit.SECONDS)
                        tempFile.writeBytes(payload)
                        if (tempFile.length() >= maxTempFileBytes) {
                            onFileSizeCapReached()
                        }
                    }

                    override fun detachSwapChainAndSignalEos() = Unit

                    override fun drainRemainingUntilEosAndRelease() = Unit

                    override fun releaseOnSetupError() = Unit
                }
            },
        )
        try {
            assertTrue(recorder.start(VideoResolution.HD_720P))
            assertTrue(
                recorder.renderFrameIfDue(null, null, null, 60f, 1280, 720, 16.0 / 9.0, 0.1f, 500f, 5_000_000_000L),
            )
            frameEncodedLatch.countDown()

            val finalState = withTimeout(5_000L) {
                recorder.state.first { it.state == VideoRecordingState.IDLE && it.lastStopReason == VideoStopReason.MAX_FILE_SIZE_REACHED }
            }
            assertNotNull(finalState.lastSavedClip)
            assertArrayEquals(payload, destFile.readBytes())
            assertFalse("Temp clip file must be deleted after finalization", createdTempFile.get()!!.exists())
        } finally {
            frameEncodedLatch.countDown()
            recorder.destroy()
            val _ = destFile.delete()
        }
    }

    @Test
    fun cleanupOrphanClipsDeletesStaleTempClipsWhilePreservingActiveAndUnrelatedFiles() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "linkpoint_orphan_test_${System.nanoTime()}")
        assertTrue(tempDir.mkdirs())
        val stale1 = File(tempDir, "linkpoint_clip_old1.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val stale2 = File(tempDir, "linkpoint_clip_old2.mp4").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val activeTracked = File(tempDir, "linkpoint_clip_active_tracked.mp4").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val activeExplicit = File(tempDir, "linkpoint_clip_active_explicit.mp4").apply { writeBytes(byteArrayOf(10, 11)) }
        val unrelatedMp4 = File(tempDir, "other_video.mp4").apply { writeBytes(byteArrayOf(12, 13)) }
        val unrelatedFile = File(tempDir, "linkpoint_clip_notes.txt").apply { writeText("keep") }

        ViewportVideoRecorder.registerActiveTempFile(activeTracked)
        try {
            val deleted = ViewportVideoRecorder.cleanupOrphanClips(
                cacheDir = tempDir,
                activeFilePath = activeExplicit.absolutePath,
            )
            assertEquals(2, deleted)
            assertFalse(stale1.exists())
            assertFalse(stale2.exists())
            assertTrue("Actively recording tracked file must not be deleted", activeTracked.exists())
            assertTrue("Explicitly active file must not be deleted", activeExplicit.exists())
            assertTrue("Unrelated MP4 must not be deleted", unrelatedMp4.exists())
            assertTrue("Unrelated cache file must not be deleted", unrelatedFile.exists())
        } finally {
            ViewportVideoRecorder.unregisterActiveTempFile(activeTracked)
            val _ = tempDir.deleteRecursively()
        }
    }
}
