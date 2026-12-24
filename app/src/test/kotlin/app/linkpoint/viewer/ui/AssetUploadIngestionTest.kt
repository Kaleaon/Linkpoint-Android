package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshPhysicsSource
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AssetUploadIngestionTest {

    private class CountingInputStream(private val totalSize: Int) : InputStream() {
        var bytesConsumed: Int = 0
            private set

        override fun read(): Int {
            if (bytesConsumed >= totalSize) return -1
            bytesConsumed++
            return 0x5A
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (bytesConsumed >= totalSize) return -1
            val n = minOf(len, totalSize - bytesConsumed)
            for (i in 0 until n) {
                b[off + i] = 0x5A
            }
            bytesConsumed += n
            return n
        }
    }

    @Test
    fun readStreamBoundedEnforcesCapWithoutReadingPastLimit() {
        val stream = CountingInputStream(totalSize = 100_000)
        val result = AssetUploadLogic.readStreamBounded(stream, maxBytes = 4096L)
        assertTrue(result is BoundedReadResult.TooLarge)
        assertEquals(4096L, (result as BoundedReadResult.TooLarge).maxBytes)
        assertTrue(
            "Stream reader must stop immediately once maxBytes is exceeded (consumed=${stream.bytesConsumed})",
            stream.bytesConsumed <= 4097,
        )

        val exactStream = CountingInputStream(totalSize = 4096)
        val exactResult = AssetUploadLogic.readStreamBounded(exactStream, maxBytes = 4096L)
        assertTrue(exactResult is BoundedReadResult.Success)
        assertEquals(4096, (exactResult as BoundedReadResult.Success).bytes.size)

        val emptyResult = AssetUploadLogic.readStreamBounded(ByteArrayInputStream(ByteArray(0)), maxBytes = 4096L)
        assertEquals(BoundedReadResult.Empty, emptyResult)
    }

    @Test
    fun boundedInputStreamFlagsExceededAndStopsImmediately() {
        val backing = CountingInputStream(totalSize = 10_000)
        val bounded = BoundedInputStream(backing, maxBytes = 1024L)
        val buf = ByteArray(512)
        assertEquals(512, bounded.read(buf))
        assertEquals(512, bounded.read(buf))
        assertFalse(bounded.exceeded)
        assertEquals(1024L, bounded.bytesRead)

        try {
            val _ = bounded.read(buf)
            fail("Expected AssetTooLargeStreamException on byte 1025")
        } catch (ex: AssetTooLargeStreamException) {
            assertEquals(1024L, ex.maxBytes)
            assertTrue(bounded.exceeded)
            assertEquals(1025, backing.bytesConsumed)
        }
    }

    @Test
    fun readHeaderBytesReadsOnlyLeadingPrefix() {
        val backing = CountingInputStream(totalSize = 50_000)
        val header = AssetUploadLogic.readHeaderBytes(backing, maxHeaderBytes = 16)
        assertEquals(16, header.size)
        assertEquals(16, backing.bytesConsumed)
    }

    @Test
    fun perKindIngestionCapsMatchPolicy() {
        assertEquals(InboundShareParser.MAX_SHARED_IMAGE_BYTES, AssetUploadLogic.maxIngestionBytes(UploadAssetKind.IMAGE))
        for (kind in UploadAssetKind.entries) {
            assertTrue("Expected positive byte cap for $kind", AssetUploadLogic.maxIngestionBytes(kind) > 0L)
        }
    }

    @Test
    fun computeDecodeSampleSizeReturnsPowerOfTwoTargeting1024Px() {
        assertEquals(1, AssetUploadLogic.computeDecodeSampleSize(512, 512))
        assertEquals(1, AssetUploadLogic.computeDecodeSampleSize(1024, 1024))
        assertEquals(2, AssetUploadLogic.computeDecodeSampleSize(1025, 1024))
        assertEquals(2, AssetUploadLogic.computeDecodeSampleSize(2048, 2048))
        assertEquals(4, AssetUploadLogic.computeDecodeSampleSize(4000, 3000)) // 12 MP
        assertEquals(8, AssetUploadLogic.computeDecodeSampleSize(8000, 6000)) // 48 MP
        assertEquals(4, AssetUploadLogic.computeDecodeSampleSize(4096, 512))
        assertEquals(1, AssetUploadLogic.computeDecodeSampleSize(0, 0))

        for (dims in listOf(1200 to 900, 3024 to 4032, 4000 to 3000, 8000 to 6000, 12000 to 9000)) {
            val s = AssetUploadLogic.computeDecodeSampleSize(dims.first, dims.second)
            assertTrue("inSampleSize $s must be a power of two", s >= 1 && (s and (s - 1)) == 0)
            assertTrue("Subsampled width must be <= 1024", dims.first / s <= J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
            assertTrue("Subsampled height must be <= 1024", dims.second / s <= J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
        }
    }

    @Test
    fun headerOnlyInspectionAndEncodingPreserveOriginalDimensionsAndFormatLabel() {
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val webpHeader = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        val j2cHeader = byteArrayOf(0xFF.toByte(), 0x4F.toByte(), 0xFF.toByte(), 0x51.toByte())

        assertEquals("JPEG", AssetUploadLogic.detectImageFormatLabel(jpegHeader, "photo.jpg"))
        assertEquals("PNG", AssetUploadLogic.detectImageFormatLabel(pngHeader, "sprite.png"))
        assertEquals("WebP", AssetUploadLogic.detectImageFormatLabel(webpHeader, "photo"))
        assertEquals("JPEG 2000 (.j2c)", AssetUploadLogic.detectImageFormatLabel(j2cHeader, "tex.j2c"))
        assertEquals(UploadAssetKind.IMAGE, AssetUploadLogic.detectKind("asset", webpHeader, UploadAssetKind.MESH))

        val rgb = ByteArray(16 * 16 * 3) { (it and 0xFF).toByte() }
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = jpegHeader,
            sourceByteSize = 5_432_100,
            fileName = "camera_12mp.jpg",
            widthPx = 16,
            heightPx = 16,
            components = 3,
            pixels = rgb,
            sourceWidthPx = 4000,
            sourceHeightPx = 3000,
        )

        assertEquals("JPEG", inspection.formatLabel)
        assertEquals(4000, inspection.widthPx)
        assertEquals(3000, inspection.heightPx)
        assertEquals(5_432_100, inspection.byteSize)
        assertFalse(inspection.isPowerOfTwo)
        assertTrue(inspection.wasResizedForPot)
        assertEquals(16, inspection.encodedWidthPx)
        assertEquals(16, inspection.encodedHeightPx)
        assertNotNull(inspection.encodedJ2cBytes)

        val decoded = J2kDecoder.decode(inspection.encodedJ2cBytes!!)
        assertEquals(16, decoded.width)
        assertEquals(16, decoded.height)
    }

    @Test
    fun imageUploadReadinessSucceedsWithNullRawBytes() {
        val rgb = ByteArray(16 * 16 * 3) { 42 }
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
            sourceByteSize = 123_456,
            fileName = "photo.png",
            widthPx = 16,
            heightPx = 16,
            components = 3,
            pixels = rgb,
            sourceWidthPx = 4000,
            sourceHeightPx = 3000,
        )

        assertTrue(
            AssetUploadLogic.isPayloadReadyForQuote(
                kind = UploadAssetKind.IMAGE,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = inspection,
                rawBytes = null,
                parseError = null,
            ),
        )

        val quote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID.randomUUID(),
            name = "photo",
            description = "Uploaded from Linkpoint",
            nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
            uploaderUrl = "https://sim.example.test/upload/texture",
            uploadPrice = 10,
            downloadCost = 0.0,
            physicsCost = 0.0,
            serverCost = 0.0,
        )

        assertTrue(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.IMAGE,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = inspection,
                rawBytes = null,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(quote),
                balanceLinden = 100,
            ),
        )
    }

    @Test
    fun decodeAndEncodeImageFromUriSubsamplesLargeRasterAndPreservesOriginalDimensions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tempFile = File.createTempFile("upload_test_large", ".png", app.cacheDir)
        try {
            val srcBitmap = Bitmap.createBitmap(2048, 1536, Bitmap.Config.ARGB_8888)
            try {
                srcBitmap.eraseColor(0xFF336699.toInt())
                FileOutputStream(tempFile).use { out ->
                    val _ = srcBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                srcBitmap.recycle()
            }

            val uri = Uri.fromFile(tempFile)
            val headerBytes = app.contentResolver.openInputStream(uri)!!.use {
                AssetUploadLogic.readHeaderBytes(it, maxHeaderBytes = 16)
            }

            val (inspection, preview) = decodeAndEncodeImageFromUri(
                contentResolver = app.contentResolver,
                uri = uri,
                fileName = "large_photo.png",
                headerBytes = headerBytes,
                reportedByteSize = tempFile.length(),
                options = J2kEncodeOptions(maxDimension = 64, resizeToPowerOfTwo = true),
            )
            try {
                assertEquals("PNG", inspection.formatLabel)
                assertEquals(2048, inspection.widthPx)
                assertEquals(1536, inspection.heightPx)
                assertEquals(64, inspection.encodedWidthPx)
                assertEquals(64, inspection.encodedHeightPx)
                assertTrue(inspection.wasResizedForPot)
                assertNotNull(inspection.encodedJ2cBytes)

                val decoded = J2kDecoder.decode(inspection.encodedJ2cBytes!!)
                assertEquals(64, decoded.width)
                assertEquals(64, decoded.height)

                assertNotNull(preview)
                assertFalse(preview!!.isRecycled)
                assertTrue(preview.width <= 512 && preview.height <= 512)
            } finally {
                if (preview != null && !preview.isRecycled) preview.recycle()
            }
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun decodeAndEncodeImageFromUriRejectsOversizedReportedSizeAndUnknownSizeStream() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tempFile = File.createTempFile("upload_test_cap", ".png", app.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(0xFF224466.toInt())
                FileOutputStream(tempFile).use { out ->
                    val _ = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } finally {
                bmp.recycle()
            }

            val uri = Uri.fromFile(tempFile)
            val headerBytes = app.contentResolver.openInputStream(uri)!!.use {
                AssetUploadLogic.readHeaderBytes(it, maxHeaderBytes = 16)
            }

            // 1. Rejected immediately via reportedByteSize > maxBytes
            try {
                val _ = decodeAndEncodeImageFromUri(
                    contentResolver = app.contentResolver,
                    uri = uri,
                    fileName = "huge.png",
                    headerBytes = headerBytes,
                    reportedByteSize = AssetUploadLogic.MAX_IMAGE_INGESTION_BYTES + 1L,
                    maxBytes = AssetUploadLogic.MAX_IMAGE_INGESTION_BYTES,
                )
                fail("Expected AssetTooLargeStreamException when reportedByteSize exceeds cap")
            } catch (ex: AssetTooLargeStreamException) {
                assertEquals(AssetUploadLogic.MAX_IMAGE_INGESTION_BYTES, ex.maxBytes)
            }

            // 2. Rejected via BoundedInputStream when reportedByteSize is null (provider returned -1/null)
            val tinyCap = (tempFile.length() / 2L).coerceAtLeast(16L)
            try {
                val _ = decodeAndEncodeImageFromUri(
                    contentResolver = app.contentResolver,
                    uri = uri,
                    fileName = "unknown_size.png",
                    headerBytes = headerBytes,
                    reportedByteSize = null,
                    maxBytes = tinyCap,
                )
                fail("Expected AssetTooLargeStreamException when streaming bytes exceed cap")
            } catch (ex: AssetTooLargeStreamException) {
                assertEquals(tinyCap, ex.maxBytes)
            }
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun decodeAndEncodeImageFromUriPassesThroughRawJ2cAndEnforcesCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rgb = ByteArray(16 * 16 * 3) { (it * 7 and 0xFF).toByte() }
        val encoded = J2kEncoder.encode(16, 16, 3, rgb)
        val tempFile = File.createTempFile("upload_test_raw", ".j2c", app.cacheDir)
        try {
            tempFile.writeBytes(encoded.bytes)
            val uri = Uri.fromFile(tempFile)
            val headerBytes = encoded.bytes.copyOfRange(0, 4)

            val (inspection, preview) = decodeAndEncodeImageFromUri(
                contentResolver = app.contentResolver,
                uri = uri,
                fileName = "preencoded.j2c",
                headerBytes = headerBytes,
                reportedByteSize = tempFile.length(),
            )
            assertNull(preview)
            assertEquals("JPEG 2000 (.j2c)", inspection.formatLabel)
            assertEquals(16, inspection.widthPx)
            assertEquals(16, inspection.heightPx)
            assertArrayEquals(encoded.bytes, inspection.encodedJ2cBytes)

            val tooSmallCap = (encoded.bytes.size / 2L).coerceAtLeast(4L)
            try {
                val _ = decodeAndEncodeImageFromUri(
                    contentResolver = app.contentResolver,
                    uri = uri,
                    fileName = "preencoded.j2c",
                    headerBytes = headerBytes,
                    reportedByteSize = null,
                    maxBytes = tooSmallCap,
                )
                fail("Expected AssetTooLargeStreamException for oversized raw .j2c")
            } catch (ex: AssetTooLargeStreamException) {
                assertEquals(tooSmallCap, ex.maxBytes)
            }
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun queryPickedUriMetadataReadsDisplayNameAndHandlesUnknownSize() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val authority = "app.linkpoint.test.uploadmeta"
        val _ = Robolectric.setupContentProvider(FakeMetadataProvider::class.java, authority)

        val knownUri = Uri.parse("content://$authority/known")
        val known = queryPickedUriMetadata(app.contentResolver, knownUri)
        assertEquals("vacation_48mp.jpg", known.displayName)
        assertEquals(18_500_000L, known.reportedSizeBytes)

        val unknownNegativeUri = Uri.parse("content://$authority/unknown_negative")
        val unknownNeg = queryPickedUriMetadata(app.contentResolver, unknownNegativeUri)
        assertEquals("stream_photo.png", unknownNeg.displayName)
        assertNull(unknownNeg.reportedSizeBytes)

        val unknownNullUri = Uri.parse("content://$authority/unknown_null")
        val unknownNull = queryPickedUriMetadata(app.contentResolver, unknownNullUri)
        assertEquals("cloud_photo.webp", unknownNull.displayName)
        assertNull(unknownNull.reportedSizeBytes)
    }

    class FakeMetadataProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
            when (uri.lastPathSegment) {
                "known" -> cursor.addRow(arrayOf<Any?>("vacation_48mp.jpg", 18_500_000L))
                "unknown_negative" -> cursor.addRow(arrayOf<Any?>("stream_photo.png", -1L))
                "unknown_null" -> cursor.addRow(arrayOf<Any?>("cloud_photo.webp", null))
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
    }

    @Test
    fun transcodeAndInspectSoundRethrowsCancellationException() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cancellingTranscoder = object : AudioUploadTranscoder {
            override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult = throw CancellationException("dialog dismissed")
        }
        var inspectCalled = false
        try {
            val _ = transcodeAndInspectSound(
                ctx = app,
                audioTranscoder = cancellingTranscoder,
                bytes = byteArrayOf(1, 2, 3, 4),
                fileName = "clip.wav",
                inspectSound = { _, _, _ ->
                    inspectCalled = true
                    fail("inspectSound should not run after CancellationException")
                    throw AssertionError("unreachable")
                },
            )
            fail("Expected CancellationException to propagate")
        } catch (ce: CancellationException) {
            assertEquals("dialog dismissed", ce.message)
            assertFalse("Fallback inspection must not execute on cancellation", inspectCalled)
        }
    }

    @Test
    fun runSoundTranscodeWithBusyGuardResetsBusyAndSurfacesErrorOnInspectionFailure() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val succeedingTranscoder = object : AudioUploadTranscoder {
            override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult = TranscodedAudioResult(
                oggVorbisBytes = byteArrayOf(0x4F, 0x67, 0x67, 0x53),
                sampleRateHz = 44100,
                channels = 1,
                durationSec = 1.0f,
                wasAlreadyOgg = true,
            )
        }
        val busyHistory = mutableListOf<Boolean>()
        var capturedInspection: AssetInspection.Sound? = null
        var capturedNotice: String? = "stale"
        var capturedError: String? = null

        runSoundTranscodeWithBusyGuard(
            ctx = app,
            audioTranscoder = succeedingTranscoder,
            bytes = byteArrayOf(1, 2, 3, 4),
            fileName = "broken.ogg",
            onBusyChange = { busy -> val _ = busyHistory.add(busy) },
            onOutcome = { inspection, notice, error ->
                capturedInspection = inspection
                capturedNotice = notice
                capturedError = error
            },
            inspectSound = { _, _, _ -> throw IllegalStateException("corrupt sound header") },
        )

        assertEquals(listOf(true, false), busyHistory)
        assertNull(capturedInspection)
        assertNull(capturedNotice)
        assertEquals(app.getString(R.string.commerce_upload_error_audio_transcode_failed), capturedError)
    }

    @Test
    fun runSoundTranscodeWithBusyGuardResetsBusyAndRethrowsOnCancellation() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val cancellingTranscoder = object : AudioUploadTranscoder {
            override suspend fun transcodeToVorbis(rawBytes: ByteArray, fileName: String): TranscodedAudioResult = throw CancellationException("cancelled sound transcode")
        }
        val busyHistory = mutableListOf<Boolean>()
        try {
            runSoundTranscodeWithBusyGuard(
                ctx = app,
                audioTranscoder = cancellingTranscoder,
                bytes = byteArrayOf(1, 2, 3, 4),
                fileName = "clip.wav",
                onBusyChange = { busy -> val _ = busyHistory.add(busy) },
                onOutcome = { _, _, _ -> fail("onOutcome should not run on cancellation") },
            )
            fail("Expected CancellationException to propagate")
        } catch (ce: CancellationException) {
            assertEquals("cancelled sound transcode", ce.message)
        }
        assertEquals(listOf(true, false), busyHistory)
    }

    @Test
    fun runBvhEncodeWithBusyGuardResetsBusyAndSurfacesErrorOnInspectionFailure() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val busyHistory = mutableListOf<Boolean>()
        var capturedError: String? = null

        runBvhEncodeWithBusyGuard(
            ctx = app,
            bytes = "HIERARCHY".toByteArray(Charsets.UTF_8),
            pickedName = "dance.bvh",
            options = BvhEncodeOptions(),
            onBusyChange = { busy -> val _ = busyHistory.add(busy) },
            onSuccess = { _, _ -> fail("onSuccess should not run when inspectAnimation throws") },
            onFailure = { error -> capturedError = error },
            inspectAnimation = { _, _, _ -> throw IllegalStateException("BVH parser failure") },
        )

        assertEquals(listOf(true, false), busyHistory)
        assertEquals(app.getString(R.string.commerce_upload_error_load_selected_asset), capturedError)
    }

    @Test
    fun perKindIngestionCapsScaleByDeviceTier() {
        for (kind in UploadAssetKind.entries) {
            val constrained = AssetUploadLogic.maxIngestionBytes(kind, DeviceTier.CONSTRAINED)
            val standard = AssetUploadLogic.maxIngestionBytes(kind, DeviceTier.STANDARD)
            val highEnd = AssetUploadLogic.maxIngestionBytes(kind, DeviceTier.HIGH_END)
            assertTrue("Expected constrained cap < standard cap for $kind", constrained in 1L until standard)
            assertEquals("Standard and high-end caps should match for $kind", standard, highEnd)
            assertEquals("Default overload must match STANDARD for $kind", standard, AssetUploadLogic.maxIngestionBytes(kind))
        }
        assertEquals(
            DeviceTierDefaults.CONSTRAINED_UPLOAD_MAX_MESH_BYTES,
            AssetUploadLogic.maxAnyIngestionBytes(DeviceTier.CONSTRAINED),
        )
        assertEquals(
            DeviceTierDefaults.DEFAULT_UPLOAD_MAX_MESH_BYTES,
            AssetUploadLogic.maxAnyIngestionBytes(DeviceTier.STANDARD),
        )
    }

    @Test
    fun parseAndValidateCustomMeshFileEnforcesConstrainedDeviceTierCap() {
        val oversizedForConstrained = ByteArray(DeviceTierDefaults.CONSTRAINED_UPLOAD_MAX_MESH_BYTES.toInt() + 1)
        try {
            val _ = AssetUploadLogic.parseAndValidateCustomMeshFile(
                bytes = oversizedForConstrained,
                fileName = "lod_low.glb",
                deviceTier = DeviceTier.CONSTRAINED,
            )
            fail("Expected IllegalArgumentException for mesh exceeding constrained tier cap")
        } catch (err: IllegalArgumentException) {
            assertTrue(
                "Expected upload limit error message, got: ${err.message}",
                err.message.orEmpty().contains("limit", ignoreCase = true),
            )
        }
    }

    @Test
    fun shouldRetainRawBytesAfterInspectionMatchesAssetKindRequirements() {
        val sampleDae = """
            <COLLADA version="1.4.1">
              <asset><up_axis>Z_UP</up_axis></asset>
              <library_geometries>
                <geometry id="g1" name="Tri">
                  <mesh>
                    <source id="p">
                      <float_array count="9">0 0 0 1 0 0 0 1 0</float_array>
                      <technique_common><accessor count="3" stride="3"/></technique_common>
                    </source>
                    <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                    <triangles count="1">
                      <input semantic="VERTEX" source="#v" offset="0"/>
                      <p>0 1 2</p>
                    </triangles>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val colladaInspection = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(sampleDae, "tri.dae")
        val directGltfInspection = AssetUploadLogic.prepareDirectGltfMesh(colladaInspection.glbBytes!!, "tri.glb")

        assertTrue(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.MESH, colladaInspection))
        assertFalse(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.MESH, directGltfInspection))
        assertFalse(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.IMAGE, null))
        assertFalse(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.SOUND, null))
        assertTrue(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.ANIMATION, null))
        assertTrue(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.MATERIAL, null))
        assertTrue(AssetUploadLogic.shouldRetainRawBytesAfterInspection(UploadAssetKind.TEXT, null))
    }

    @Test
    fun decodeAndEncodeImageForUploadRespectsConstrainedMaxDimension() {
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val pngBytes = java.io.ByteArrayOutputStream().use { out ->
            val _ = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        bmp.recycle()

        val (inspection, preview) = decodeAndEncodeImageForUpload(
            bytes = pngBytes,
            fileName = "photo_512.png",
            options = J2kEncodeOptions(maxDimension = 256),
        )
        try {
            assertEquals(512, inspection.widthPx)
            assertEquals(512, inspection.heightPx)
            assertEquals(256, inspection.encodedWidthPx)
            assertEquals(256, inspection.encodedHeightPx)
            assertNotNull(inspection.encodedJ2cBytes)
            val decoded = J2kDecoder.decode(inspection.encodedJ2cBytes!!)
            assertEquals(256, decoded.width)
            assertEquals(256, decoded.height)
        } finally {
            if (preview != null && !preview.isRecycled) preview.recycle()
        }
    }

    @Test
    fun applySingleAssetMemoryTrimHandlesNormalAggressiveAndActiveUploadGuards() {
        val previewBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val dummyModel = MeshUploadEncoder.ParsedModel(
            name = "custom",
            submeshes = emptyList(),
        )
        val customMeshOpts = MeshUploadOptions(
            mediumLod = MeshLodLevelOption(
                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                customModel = dummyModel,
                customFileName = "med.glb",
            ),
            physicsSource = MeshPhysicsSource.CUSTOM_FILE,
            customPhysicsModel = dummyModel,
            customPhysicsFileName = "phys.glb",
        )
        val rgba = ByteArray(16 * 16 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else 128.toByte() }
        val maps = PbrMaterialSynthesizer.synthesize(size = 16, rgbaBottomUp = rgba, params = PbrSynthesisParams())
        val confirmedBaseId = UUID.randomUUID()
        val partialPack = PbrPackUploadSession.fromSynthesizedMaps(packName = "Brick", maps = maps, maxDimension = 16).copy(
            confirmedTextureIds = mapOf(PbrPackMapSlot.BASE_COLOR to confirmedBaseId),
        )
        val textInspection = AssetUploadLogic.inspectText("hello".toByteArray(Charsets.UTF_8), "note.txt")

        try {
            // Active upload or transcode must NEVER be evicted even on AGGRESSIVE trim
            val activeUploadState = SingleAssetTrimSnapshot(
                kind = UploadAssetKind.SOUND,
                rawBytes = byteArrayOf(1, 2, 3),
                inspection = textInspection,
                meshUploadOptions = customMeshOpts,
                meshStage = MeshConversionStage.DIRECT_GLTF_READY,
                imagePreviewBitmap = previewBmp,
                arPreviewSubject = null,
                pbrPackSession = partialPack,
                uploading = true,
                transcodingBusy = false,
            )
            val duringUpload = applySingleAssetMemoryTrim(MemoryTrimTier.AGGRESSIVE, activeUploadState)
            assertNotNull(duringUpload.rawBytes)
            assertNotNull(duringUpload.inspection)
            assertTrue(duringUpload.meshUploadOptions.hasCustomModels())
            assertEquals(previewBmp, duringUpload.imagePreviewBitmap)
            assertNull(duringUpload.bitmapToRecycle)
            assertFalse(duringUpload.cancelMeshReencodeJob)
            assertFalse(duringUpload.invalidateQuotes)
            assertFalse(duringUpload.showMemoryTrimmedNotice)
            assertEquals(3, duringUpload.pbrPackSession?.encodedMapsJ2c?.size)

            val duringTranscode = applySingleAssetMemoryTrim(
                MemoryTrimTier.AGGRESSIVE,
                SingleAssetTrimSnapshot(
                    kind = UploadAssetKind.SOUND,
                    rawBytes = byteArrayOf(1, 2, 3),
                    inspection = textInspection,
                    meshUploadOptions = customMeshOpts,
                    meshStage = MeshConversionStage.DIRECT_GLTF_READY,
                    imagePreviewBitmap = previewBmp,
                    arPreviewSubject = null,
                    pbrPackSession = partialPack,
                    uploading = false,
                    transcodingBusy = true,
                ),
            )
            assertNotNull(duringTranscode.rawBytes)
            assertNotNull(duringTranscode.inspection)
            assertFalse(duringTranscode.showMemoryTrimmedNotice)

            // NORMAL trim: recycles idle preview bitmap and clears non-essential rawBytes (e.g. SOUND)
            val normalTrim = applySingleAssetMemoryTrim(
                MemoryTrimTier.NORMAL,
                SingleAssetTrimSnapshot(
                    kind = UploadAssetKind.SOUND,
                    rawBytes = byteArrayOf(1, 2, 3),
                    inspection = textInspection,
                    meshUploadOptions = customMeshOpts,
                    meshStage = MeshConversionStage.NO_FILE,
                    imagePreviewBitmap = previewBmp,
                    arPreviewSubject = null,
                    pbrPackSession = partialPack,
                    uploading = false,
                    transcodingBusy = false,
                ),
            )
            assertNull(normalTrim.rawBytes)
            assertEquals(textInspection, normalTrim.inspection)
            assertNull(normalTrim.imagePreviewBitmap)
            assertEquals(previewBmp, normalTrim.bitmapToRecycle)
            assertFalse(normalTrim.showMemoryTrimmedNotice)

            // AGGRESSIVE trim when idle: clears buffers, custom models, unconfirmed PBR maps, keeps confirmedTextureIds
            val aggressiveTrim = applySingleAssetMemoryTrim(
                MemoryTrimTier.AGGRESSIVE,
                SingleAssetTrimSnapshot(
                    kind = UploadAssetKind.MATERIAL,
                    rawBytes = byteArrayOf(1, 2, 3),
                    inspection = textInspection,
                    meshUploadOptions = customMeshOpts,
                    meshStage = MeshConversionStage.DIRECT_GLTF_READY,
                    imagePreviewBitmap = previewBmp,
                    arPreviewSubject = null,
                    pbrPackSession = partialPack,
                    uploading = false,
                    transcodingBusy = false,
                ),
            )
            assertNull(aggressiveTrim.rawBytes)
            assertNull(aggressiveTrim.inspection)
            assertFalse(aggressiveTrim.meshUploadOptions.hasCustomModels())
            assertEquals(MeshConversionStage.NO_FILE, aggressiveTrim.meshStage)
            assertNull(aggressiveTrim.imagePreviewBitmap)
            assertEquals(previewBmp, aggressiveTrim.bitmapToRecycle)
            assertTrue(aggressiveTrim.cancelMeshReencodeJob)
            assertTrue(aggressiveTrim.invalidateQuotes)
            assertTrue(aggressiveTrim.showMemoryTrimmedNotice)
            val trimmedPack = aggressiveTrim.pbrPackSession
            assertNotNull("Session with confirmedTextureIds must be preserved", trimmedPack)
            val preservedPack = requireNotNull(trimmedPack)
            assertEquals(mapOf(PbrPackMapSlot.BASE_COLOR to confirmedBaseId), preservedPack.confirmedTextureIds)
            assertFalse(preservedPack.encodedMapsJ2c.containsKey(PbrPackMapSlot.NORMAL))
            assertFalse(preservedPack.encodedMapsJ2c.containsKey(PbrPackMapSlot.ORM))
            assertFalse(preservedPack.hasAllRemainingPayloads)
        } finally {
            if (!previewBmp.isRecycled) previewBmp.recycle()
        }
    }
}
