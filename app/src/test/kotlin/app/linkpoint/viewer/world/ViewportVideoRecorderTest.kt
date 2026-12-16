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
import app.linkpoint.viewer.TestLinkpointApp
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

    @Test
    fun stateMachineSupportsDurationStorageAndPolicyStopReasons() {
        val sm = VideoRecorderStateMachine()
        for (reason in listOf(
            VideoStopReason.DURATION_LIMIT,
            VideoStopReason.LOW_STORAGE,
            VideoStopReason.POWER_OR_THERMAL_POLICY,
        )) {
            assertTrue(sm.beginStart())
            assertTrue(sm.markStarted())
            assertTrue(sm.beginStop(reason))
            assertEquals(reason, sm.activeStopReason)
            assertTrue(sm.markStopped())
            assertEquals(VideoRecordingState.IDLE, sm.state)
        }
    }

    @Test
    fun policyEnumMappingsPreserveResolutionThermalBudgetAndStopReasons() {
        assertEquals(VideoResolution.HD_720P, VideoResolution.HD_720P.toPolicyCap().toVideoResolution())
        assertEquals(VideoResolution.FHD_1080P, VideoResolution.FHD_1080P.toPolicyCap().toVideoResolution())
        assertEquals(
            VideoStopReason.DURATION_LIMIT,
            app.linkpoint.core.scene.VideoPolicyStopTrigger.DURATION_LIMIT.toVideoStopReason(),
        )
        assertEquals(
            VideoStopReason.LOW_STORAGE,
            app.linkpoint.core.scene.VideoPolicyStopTrigger.LOW_STORAGE.toVideoStopReason(),
        )
        assertEquals(
            VideoStopReason.POWER_OR_THERMAL_POLICY,
            app.linkpoint.core.scene.VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY.toVideoStopReason(),
        )
        assertEquals(
            VideoStopReason.LOW_STORAGE,
            app.linkpoint.core.scene.VideoPolicyBlockReason.INSUFFICIENT_STORAGE.toVideoStopReason(),
        )
        assertEquals(
            VideoStopReason.POWER_OR_THERMAL_POLICY,
            app.linkpoint.core.scene.VideoPolicyBlockReason.BATTERY_SAVER.toVideoStopReason(),
        )
        assertEquals(
            app.linkpoint.core.scene.VideoThermalLevel.ELEVATED,
            ThermalPressure.ELEVATED.toVideoThermalLevel(),
        )
        assertEquals(
            app.linkpoint.core.scene.VideoBudgetTier.BALANCED,
            app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier.BALANCED.toVideoBudgetTier(),
        )
    }
}
