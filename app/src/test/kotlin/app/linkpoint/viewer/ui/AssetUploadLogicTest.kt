package app.linkpoint.viewer.ui

import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.UploadQuoteExpiredException
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.ColladaToGltfConverter
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.io.encoding.Base64

class AssetUploadLogicTest {
    private val minimalCollada =
        """
        <COLLADA version="1.4.1">
          <asset><up_axis>Z_UP</up_axis></asset>
          <library_geometries>
            <geometry id="g1" name="Quad">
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

    private fun sampleQuote(uploadPrice: Int = 18): AssetUploadQuote = AssetUploadQuote(
        assetType = "mesh",
        inventoryType = "object",
        assetTypeCode = 49,
        invTypeCode = 6,
        folderId = UUID.randomUUID(),
        name = "Chair",
        description = "Uploaded from Linkpoint",
        nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
        uploaderUrl = "https://sim.example.test/upload/1234",
        uploadPrice = uploadPrice,
        downloadCost = 1.4,
        physicsCost = 0.6,
        serverCost = 0.5,
    )

    @Test
    fun detectsAssetKindsFromExtensionAndMagicBytes() {
        assertEquals(
            UploadAssetKind.MESH,
            AssetUploadLogic.detectKind("chair.dae", minimalCollada, UploadAssetKind.IMAGE),
        )
        assertEquals(
            UploadAssetKind.MESH,
            AssetUploadLogic.detectKind("model.glb", byteArrayOf(0x67, 0x6C, 0x54, 0x46), UploadAssetKind.SOUND),
        )
        assertEquals(
            UploadAssetKind.IMAGE,
            AssetUploadLogic.detectKind(
                "albedo.png",
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                UploadAssetKind.MESH,
            ),
        )
        assertEquals(
            UploadAssetKind.ANIMATION,
            AssetUploadLogic.detectKind("dance.bvh", "HIERARCHY\nROOT Hips".toByteArray(), UploadAssetKind.MESH),
        )
        assertEquals(
            UploadAssetKind.SOUND,
            AssetUploadLogic.detectKind(
                "chime.wav",
                "RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(),
                UploadAssetKind.MESH,
            ),
        )
        assertEquals(
            UploadAssetKind.MATERIAL,
            AssetUploadLogic.detectKind(
                "wood.gltf",
                """{"materials":[{"pbrMetallicRoughness":{}}]}""".toByteArray(),
                UploadAssetKind.MESH,
            ),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKind("door.lsl", "default { state_entry() {} }".toByteArray(), UploadAssetKind.MESH),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKind("greeter.slua", "local x = 1\nll.Say(0, 'hi')".toByteArray(), UploadAssetKind.MESH),
        )
        assertEquals(
            UploadAssetKind.TEXT,
            AssetUploadLogic.detectKind("controller.luau", "local function run()\nend".toByteArray(), UploadAssetKind.MESH),
        )
        assertEquals(6, UploadAssetKind.MESH.defaultFolderType)
    }

    @Test
    fun inspectTextDistinguishesSluaLslAndPlainNotecards() {
        val sluaBytes = "-- SLua\nlocal function main()\n    ll.Say(0, \"hello\")\nend\n".toByteArray(Charsets.UTF_8)
        val sluaInspection = AssetUploadLogic.inspectText(sluaBytes, "greeter.slua")
        assertTrue(sluaInspection.isSluaScript)
        assertFalse(sluaInspection.isLslScript)
        assertTrue(sluaInspection.isScript)

        val luauInspection = AssetUploadLogic.inspectText("local n = 1".toByteArray(Charsets.UTF_8), "helper.luau")
        assertTrue(luauInspection.isSluaScript)
        assertFalse(luauInspection.isLslScript)
        assertTrue(luauInspection.isScript)

        val lslBytes = "default\n{\n    state_entry() { llSay(0, \"hi\"); }\n}\n".toByteArray(Charsets.UTF_8)
        val lslInspection = AssetUploadLogic.inspectText(lslBytes, "door.lsl")
        assertTrue(lslInspection.isLslScript)
        assertFalse(lslInspection.isSluaScript)
        assertTrue(lslInspection.isScript)

        val notecardBytes = "Welcome to our sim!\nPlease enjoy your stay.\n".toByteArray(Charsets.UTF_8)
        val notecardInspection = AssetUploadLogic.inspectText(notecardBytes, "welcome.txt")
        assertFalse(notecardInspection.isLslScript)
        assertFalse(notecardInspection.isSluaScript)
        assertFalse(notecardInspection.isScript)
    }

    @Test
    fun uploadReadinessBlocksUntilTranscodingAndServerFeeQuoteWithSufficientBalanceSucceed() {
        val mesh = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = minimalCollada,
            fileName = "chair.dae",
            options = ColladaToGltfOptions(convertToYUp = true),
        )
        assertTrue(mesh.isColladaSource)
        assertNotNull(mesh.glbBytes)
        assertNotNull(mesh.conversionResult)
        assertTrue(mesh.llMeshBytes.isNotEmpty())

        // Multi-LOD LLMesh round-trips cleanly through LlMesh.decode
        val decodedMesh = LlMesh.decode(mesh.llMeshBytes)
        assertTrue(decodedMesh.faces.isNotEmpty())
        assertTrue(mesh.lodPackage.mediumTriangles >= 1)
        assertTrue(mesh.lodPackage.lowTriangles >= 1)
        assertTrue(mesh.lodPackage.lowestTriangles >= 1)
        assertTrue(mesh.lodPackage.physicsHullVertices >= 3)

        val quote = sampleQuote(uploadPrice = 18)

        // Pending conversion MUST block both quote and grid upload
        assertFalse(
            AssetUploadLogic.isPayloadReadyForQuote(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
            ),
        )
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(quote),
                balanceLinden = 420,
            ),
        )

        // Transcoding done unlocks Step 1 (quote), but unquoted state MUST block Step 2 (confirm)
        assertTrue(
            AssetUploadLogic.isPayloadReadyForQuote(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
            ),
        )
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Idle,
                balanceLinden = 420,
            ),
        )

        // Insufficient balance or unknown balance MUST disable paid confirmation
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(quote),
                balanceLinden = 10,
            ),
        )
        assertEquals(8, AssetUploadLogic.balanceShortfall(10, quote))
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(quote),
                balanceLinden = null,
            ),
        )

        // Completed transcoding + server quote + sufficient balance unlocks confirmation
        assertTrue(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(quote),
                balanceLinden = 420,
            ),
        )
        assertEquals(402, AssetUploadLogic.remainingBalance(420, quote))
        assertEquals(0, AssetUploadLogic.balanceShortfall(420, quote))

        // Free upload (uploadPrice == 0) is allowed even if balance is null
        assertTrue(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
                quoteState = UploadQuoteState.Quoted(sampleQuote(uploadPrice = 0)),
                balanceLinden = null,
            ),
        )
    }

    @Test
    fun unknownBalancesAndUnquotedFeesRenderPlaceholderDash() {
        assertEquals("—", AssetUploadLogic.formatLindenOrPlaceholder(null, java.util.Locale.US))
        assertEquals("L$ 18", AssetUploadLogic.formatLindenOrPlaceholder(18, java.util.Locale.US))
        assertEquals("L$ 1,250", AssetUploadLogic.formatLindenOrPlaceholder(1250, java.util.Locale.US))
        assertNull(AssetUploadLogic.remainingBalance(null, sampleQuote(18)))
        assertNull(AssetUploadLogic.remainingBalance(420, null))
    }

    @Test
    fun encodesJ2cImageAndBvhAnimationWithCleanRoundTrip() {
        // 16x16 RGBA image -> .j2c -> J2kDecoder round-trip
        val w = 16
        val h = 16
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            rgba[i * 4] = ((i * 3) and 0xFF).toByte()
            rgba[i * 4 + 1] = ((i * 5) and 0xFF).toByte()
            rgba[i * 4 + 2] = ((i * 7) and 0xFF).toByte()
            rgba[i * 4 + 3] = if (i % 2 == 0) 0 else 255.toByte()
        }
        val imgInspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            sourceBytes = rgba,
            fileName = "icon.png",
            widthPx = w,
            heightPx = h,
            components = 4,
            pixels = rgba,
        )
        assertNotNull(imgInspection.encodedJ2cBytes)
        assertTrue(imgInspection.hasAlpha)
        assertEquals(16, imgInspection.encodedWidthPx)
        assertEquals(16, imgInspection.encodedHeightPx)
        val decodedImg = J2kDecoder.decode(imgInspection.encodedJ2cBytes!!)
        assertEquals(4, decodedImg.components)
        assertArrayEquals(rgba, decodedImg.data)

        // BVH -> .anim v1.0 -> AnimDecoder round-trip
        val bvh = """
            HIERARCHY
            ROOT hip
            {
              OFFSET 0.0 0.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT torso
              {
                OFFSET 0.0 10.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 5.0 0.0
                }
              }
            }
            MOTION
            Frames: 4
            Frame Time: 0.1
            0 0 0 0 0 0 0 0 0
            0 1 0 10 0 0 0 15 0
            0 2 0 20 0 0 0 30 0
            0 1 0 10 0 0 0 15 0
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val animInspection = AssetUploadLogic.inspectAnimation(
            bytes = bvh,
            fileName = "wave.bvh",
            bvhOptions = BvhEncodeOptions(priority = 4, loop = true),
        )
        assertTrue(animInspection.isBvhSource)
        assertNotNull(animInspection.encodedAnimBytes)
        assertNull(animInspection.warning)
        val decodedAnim = AnimDecoder.decode(animInspection.encodedAnimBytes!!)
        assertEquals(4, decodedAnim.basePriority)
        assertTrue(decodedAnim.loop)
        assertTrue(decodedAnim.joints.isNotEmpty())
    }

    @Test
    fun inspectAnimationCompilesPoserBvhWithSlBasisZeroHipDeltaAndStrippedUnmovedLimbs() {
        val poserBvh = """
            HIERARCHY
            ROOT hips
            {
              OFFSET 0.0 40.0 0.0
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT spine1
              {
                OFFSET 0.0 10.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 5.0 0.0
                }
              }
              JOINT lThigh
              {
                OFFSET 4.0 -2.0 0.0
                CHANNELS 3 Zrotation Xrotation Yrotation
                End Site
                {
                  OFFSET 0.0 -18.0 0.0
                }
              }
            }
            MOTION
            Frames: 3
            Frame Time: 0.25
            0.0 40.0 0.0  0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0
            0.0 42.0 0.0  0.0 0.0 90.0  0.0 90.0 0.0  0.0 0.0 0.0
            0.0 40.0 0.0  0.0 0.0 0.0   0.0 0.0 0.0   0.0 0.0 0.0
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val inspection = AssetUploadLogic.inspectAnimation(
            bytes = poserBvh,
            fileName = "poser_wave.bvh",
            bvhOptions = BvhEncodeOptions(priority = 4, loop = false),
        )
        assertTrue(inspection.isBvhSource)
        assertNull(inspection.warning)
        assertEquals(2, inspection.frameCount)
        assertEquals(0.25f, inspection.durationSec!!, 1e-4f)
        assertEquals(2, inspection.jointCount)
        assertNotNull(inspection.encodedAnimBytes)

        val decoded = AnimDecoder.decode(inspection.encodedAnimBytes!!)
        assertEquals(listOf("mPelvis", "mChest"), decoded.joints.map { it.name })
        // Frame 0 is stripped; emitted key 0 is BVH frame 1 (+2in over 40in baseline) and key 1 returns to zero delta.
        assertEquals(2f * 0.0254f, decoded.joints[0].positions[0].position.z, 1e-3f)
        assertEquals(0f, decoded.joints[0].positions[1].position.z, 1e-3f)
        // Yaw (Yrotation=90) -> SL Z; pitch (Xrotation=90) -> SL Y.
        assertEquals(0.7071f, decoded.joints[0].rotations[0].rotation.z, 1e-2f)
        assertEquals(0.7071f, decoded.joints[1].rotations[0].rotation.y, 1e-2f)
    }

    @Test
    fun inspectsWavPcmAndRequiresTranscodedVorbisBeforeQuote() {
        val dataSize = 88200
        val wav =
            ByteBuffer
                .allocate(44 + dataSize)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt(36 + dataSize)
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1) // PCM
                    putShort(1) // mono
                    putInt(44100)
                    putInt(88200) // byte rate
                    putShort(2) // block align
                    putShort(16) // bits per sample
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(dataSize)
                }.array()

        // Without Vorbis transcoding, WAV is NOT ready for quote
        val unencodedSound = AssetUploadLogic.inspectSound(wav, "beep.wav", transcoded = null)
        assertEquals(1, unencodedSound.channels)
        assertEquals(44100, unencodedSound.sampleRateHz)
        assertEquals(16, unencodedSound.bitsPerSample)
        assertEquals(1.0f, unencodedSound.durationSec)
        assertNull(unencodedSound.warning)
        assertFalse(unencodedSound.isGridUploadable)
        assertFalse(
            AssetUploadLogic.isPayloadReadyForQuote(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = unencodedSound,
                rawBytes = wav,
                parseError = null,
            ),
        )

        // With transcoded Ogg Vorbis bytes attached, WAV IS ready for quote
        val encodedSound = AssetUploadLogic.inspectSound(
            wav,
            "beep.wav",
            transcoded = TranscodedAudioResult(
                oggVorbisBytes = "OggS\u0000\u0002vorbis".toByteArray(Charsets.US_ASCII),
                durationSec = 1.0f,
                sampleRateHz = 44100,
                channels = 1,
                wasAlreadyOgg = false,
            ),
        )
        assertTrue(encodedSound.wasTranscoded)
        assertTrue(encodedSound.isGridUploadable)
        assertTrue(
            AssetUploadLogic.isPayloadReadyForQuote(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = encodedSound,
                rawBytes = wav,
                parseError = null,
            ),
        )
    }

    private fun buildSyntheticOgg(
        sampleRate: Int,
        totalSamples: Long,
        channels: Int = 1,
    ): ByteArray {
        val bb = ByteBuffer.allocate(27 + 1 + 30).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("OggS".toByteArray(Charsets.US_ASCII))
        bb.put(0) // version
        bb.put(2) // BOS
        bb.putLong(totalSamples)
        bb.putInt(1) // serial
        bb.putInt(0) // seq
        bb.putInt(0) // crc
        bb.put(1) // 1 segment
        bb.put(30) // 30 bytes
        bb.put(1) // Vorbis id packet
        bb.put("vorbis".toByteArray(Charsets.ISO_8859_1))
        bb.putInt(0) // version
        bb.put(channels.toByte())
        bb.putInt(sampleRate)
        bb.putInt(0)
        bb.putInt(128_000)
        bb.putInt(0)
        bb.put(0xB8.toByte())
        bb.put(1)
        return bb.array()
    }

    @Test
    fun soundReadinessValidatesOggViaOggInfoAndRejectsInvalidOgg() {
        val soundQuote = UploadQuoteState.Quoted(sampleQuote(uploadPrice = 10))
        val validOgg = buildSyntheticOgg(sampleRate = 44_100, totalSamples = 44_100L * 5L)
        val validInfo = AssetUploadLogic.inspectSound(validOgg, "chime.ogg")
        assertTrue(validInfo.isGridUploadable)
        assertNull(validInfo.warningIssue)
        assertEquals(44_100, validInfo.sampleRateHz)
        assertEquals(5.0f, validInfo.durationSec)
        assertTrue(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = validInfo,
                rawBytes = validOgg,
                parseError = null,
                quoteState = soundQuote,
                balanceLinden = 100,
            ),
        )

        val wrongRateOgg = buildSyntheticOgg(sampleRate = 48_000, totalSamples = 48_000L * 2L)
        val wrongRateInfo = AssetUploadLogic.inspectSound(wrongRateOgg, "wrong_rate.ogg")
        assertFalse(wrongRateInfo.isGridUploadable)
        assertNotNull(wrongRateInfo.warningIssue)
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = wrongRateInfo,
                rawBytes = wrongRateOgg,
                parseError = null,
                quoteState = soundQuote,
                balanceLinden = 100,
            ),
        )

        val tooLongOgg = buildSyntheticOgg(sampleRate = 44_100, totalSamples = 44_100L * 35L)
        val tooLongInfo = AssetUploadLogic.inspectSound(tooLongOgg, "too_long.ogg")
        assertFalse(tooLongInfo.isGridUploadable)
        assertNotNull(tooLongInfo.warningIssue)
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = tooLongInfo,
                rawBytes = tooLongOgg,
                parseError = null,
                quoteState = soundQuote,
                balanceLinden = 100,
            ),
        )

        val corruptOgg = "OggS-not-vorbis".toByteArray(Charsets.US_ASCII)
        val corruptInfo = AssetUploadLogic.inspectSound(corruptOgg, "corrupt.ogg")
        assertFalse(corruptInfo.isGridUploadable)
        assertNotNull(corruptInfo.warningIssue)
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.SOUND,
                meshStage = MeshConversionStage.NO_FILE,
                inspection = corruptInfo,
                rawBytes = corruptOgg,
                parseError = null,
                quoteState = soundQuote,
                balanceLinden = 100,
            ),
        )
    }

    @Test
    fun meshKindRoutesToObjectsSystemFolderType6() {
        assertEquals(6, UploadAssetKind.MESH.defaultFolderType)
        assertEquals("Objects", UploadAssetKind.MESH.defaultFolderLabel)
    }

    @Test
    fun nextOwnerPermissionsMaskEnforcesCopyOrTransfer() {
        val fullPerm = AssetUploadLogic.nextOwnerPermissionsMask(modify = true, copy = true, transfer = true)
        assertEquals(
            AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_MODIFY or AssetUploadLogic.PERM_COPY or
                AssetUploadLogic.PERM_TRANSFER,
            fullPerm,
        )

        val fallback = AssetUploadLogic.nextOwnerPermissionsMask(modify = false, copy = false, transfer = false)
        assertTrue((fallback and AssetUploadLogic.PERM_TRANSFER) != 0)
        assertEquals(0, fallback and AssetUploadLogic.PERM_MODIFY)
        assertEquals(0, fallback and AssetUploadLogic.PERM_COPY)
    }

    @Test
    fun dynamicMeshFeeQuoteTransitionsCancellationAndExpiredUploader() {
        // Unquoted 3D mesh displays dynamic quote prompt (null fee) instead of hardcoded L$10
        assertTrue(UploadAssetKind.MESH.usesDynamicFeeQuote)
        assertNull(AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, UploadQuoteState.Idle))
        assertNull(AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, UploadQuoteState.Quoting))

        // Simulator returns dynamic L$23 mesh quote -> transitions to Confirming and exposes L$23
        val dynamicQuote = sampleQuote(uploadPrice = 23)
        val confirming = AssetUploadLogic.transitionAfterQuoteResult(Result.success(dynamicQuote))
        assertTrue(confirming is UploadQuoteState.Confirming)
        assertEquals(23, AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, confirming))

        // Cancelling the payment modal keeps the quoted fee for review without uploading or debiting L$
        val afterCancel = AssetUploadLogic.transitionAfterCancel(confirming)
        assertTrue(afterCancel is UploadQuoteState.Quoted)
        assertEquals(23, AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, afterCancel))

        // Expired uploader URL (including wrapped cause from coroutine stacktrace recovery) routes to Expired
        val wrappedExpired = RuntimeException("outer", UploadQuoteExpiredException("Upload quote expired (HTTP 410)."))
        val expiredState = AssetUploadLogic.transitionAfterUploadFailure(wrappedExpired)
        assertTrue(expiredState is UploadQuoteState.Expired)
        assertNull(AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, expiredState))

        // Non-expiry upload failure routes to Failed
        val failedState = AssetUploadLogic.transitionAfterUploadFailure(IllegalStateException("Network timeout"))
        assertTrue(failedState is UploadQuoteState.Failed)
        assertEquals("Network timeout", (failedState as UploadQuoteState.Failed).message)
    }

    @Test
    fun uploadFeeBalanceGuardEnforcesSufficientBalanceAndAllowsFreeOpenSimZeroFee() {
        // Sufficient balance allows confirmation
        assertEquals(
            PaymentValidationResult.Valid(23),
            AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 23, currentBalance = 100),
        )
        assertTrue(
            LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                PaymentModalStep.CONFIRM,
                AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 23, currentBalance = 100),
            ),
        )

        // Insufficient balance blocks confirmation
        val insufficient = AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 23, currentBalance = 10)
        assertEquals(PaymentValidationResult.InsufficientBalance(available = 10, requested = 23), insufficient)
        assertFalse(LindenPaymentModalDefaults.canTransmitMoneyTransfer(PaymentModalStep.CONFIRM, insufficient))
        assertEquals(R.string.commerce_linden_payment_error_insufficient_balance, LindenPaymentModalDefaults.validationMessageRes(insufficient))
        assertEquals(
            "L$ 23|L$ 10",
            LindenPaymentModalDefaults.validationMessage(
                validation = insufficient,
                resolveString = { _, args -> args.joinToString("|") },
                locale = Locale.US,
            ),
        )

        // Unavailable balance blocks paid upload confirmation
        val unavailable = AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 10, currentBalance = null)
        assertEquals(PaymentValidationResult.BalanceUnavailable, unavailable)
        assertFalse(LindenPaymentModalDefaults.canTransmitMoneyTransfer(PaymentModalStep.CONFIRM, unavailable))

        // Free OpenSimulator grid (upload_price = 0) allows explicit L$0 confirmation even with 0 or unknown balance
        assertEquals(
            PaymentValidationResult.Valid(0),
            AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 0, currentBalance = 0),
        )
        assertEquals(
            PaymentValidationResult.Valid(0),
            AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = 0, currentBalance = null),
        )
        val freeQuote = sampleQuote(uploadPrice = 0)
        assertEquals(0, AssetUploadLogic.quoteFeeForDisplay(UploadAssetKind.MESH, UploadQuoteState.Confirming(freeQuote)))

        // Negative quoted fee is rejected
        assertEquals(
            PaymentValidationResult.InvalidAmount,
            AssetUploadLogic.validateUploadFeeBalance(quotedFeeLinden = -1, currentBalance = 100),
        )
    }

    @Test
    fun studioAndPhototoolsUploadsRouteThroughAssetUploadFeeModal() {
        fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath"), File("viewer-host/$relativePath"), File("../viewer-host/$relativePath")).firstOrNull { it.exists() } ?: File("app/$relativePath")

        val meshDialogSrc = listOf("MeshUploadDialog.kt", "AssetUploadLogic.kt").joinToString("\n") { resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/$it").readText() }
        assertTrue("MeshUploadDialog must request dynamic mesh upload quote", meshDialogSrc.contains("requestMeshUploadQuote("))
        assertTrue("MeshUploadDialog must open AssetUploadFee confirmation modal", meshDialogSrc.contains("PaymentTarget.AssetUploadFee("))
        assertTrue("MeshUploadDialog must pass quoted upload to session", meshDialogSrc.contains("quote = quote"))

        val worldScreenSrc = listOf(
            "WorldScreen.kt",
            "WorldScreenStateHost.kt",
            "WorldOverlaySheetHost.kt",
            "WorldTheaterAndSnapshotOverlays.kt",
        ).joinToString("\n") { resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/$it").readText() }
        assertTrue("WorldScreen must wire onUploadSnapshotToSl", worldScreenSrc.contains("onUploadSnapshotToSl = { triggerUploadSnapshotToSl() }"))
        assertTrue("WorldScreen snapshot upload must open SnapshotPreviewSheet", worldScreenSrc.contains("SnapshotPreviewSheet("))

        val snapshotSheetSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/SnapshotPreviewSheet.kt").readText()
        assertTrue("SnapshotPreviewSheet must request dynamic snapshot upload quote", snapshotSheetSrc.contains("requestSnapshotUploadQuote("))
        assertTrue("SnapshotPreviewSheet must confirm upload only after explicit confirmation", snapshotSheetSrc.contains("confirmAssetUpload("))
    }

    @Test
    fun uploadErrorLiveRegionDeduplicatesAgainstQuoteTrayFailures() {
        val errMsg = "Upload quote expired (HTTP 410)."
        assertFalse(
            "Suppress duplicate live region when quote_error_text already announces the same Expired message",
            AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
                uploadError = errMsg,
                quoteState = UploadQuoteState.Expired(errMsg),
            ),
        )
        assertFalse(
            "Suppress duplicate live region when quote_error_text already announces the same Failed message",
            AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
                uploadError = "Network timeout",
                quoteState = UploadQuoteState.Failed("Network timeout"),
            ),
        )
        assertTrue(
            "Announce standalone uploadError when quote tray is Idle",
            AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
                uploadError = "Encoded payload is empty; re-select the asset file.",
                quoteState = UploadQuoteState.Idle,
            ),
        )
        assertTrue(
            "Announce uploadError when it differs from quote tray failure message",
            AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
                uploadError = "Could not save .glb: disk full",
                quoteState = UploadQuoteState.Failed("Network timeout"),
            ),
        )
        assertFalse(
            "Do not announce null or blank uploadError",
            AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
                uploadError = "   ",
                quoteState = UploadQuoteState.Idle,
            ),
        )
    }

    @Test
    fun stripEncodedBytesClearsPayloadArraysWhilePreservingInspectionMetadata() {
        val image = AssetInspection.Image(
            formatLabel = "PNG",
            widthPx = 640,
            heightPx = 480,
            byteSize = 1024,
            isPowerOfTwo = false,
            encodedJ2cBytes = byteArrayOf(0xFF.toByte(), 0x4F, 0x01, 0x02),
            encodedWidthPx = 512,
            encodedHeightPx = 512,
            hasAlpha = true,
            wasResizedForPot = true,
        )
        val strippedImage = AssetUploadLogic.stripEncodedBytes(image) as AssetInspection.Image
        assertNull(strippedImage.encodedJ2cBytes)
        assertEquals(512, strippedImage.encodedWidthPx)
        assertEquals(512, strippedImage.encodedHeightPx)
        assertTrue(strippedImage.hasAlpha)
        assertTrue(strippedImage.wasResizedForPot)

        val anim = AssetInspection.Animation(
            formatLabel = "BVH",
            jointCount = 12,
            frameCount = 60,
            durationSec = 2.0f,
            priority = 4,
            warning = null,
            byteSize = 2048,
            isBvhSource = true,
            loop = true,
            encodedAnimBytes = byteArrayOf(1, 0, 0, 0),
        )
        val strippedAnim = AssetUploadLogic.stripEncodedBytes(anim) as AssetInspection.Animation
        assertNull(strippedAnim.encodedAnimBytes)
        assertEquals(2.0f, strippedAnim.durationSec)
        assertEquals(12, strippedAnim.jointCount)
        assertTrue(strippedAnim.loop)

        val sound = AssetInspection.Sound(
            formatLabel = "OGG",
            channels = 1,
            sampleRateHz = 44_100,
            bitsPerSample = 16,
            durationSec = 3.5f,
            warning = null,
            byteSize = 4096,
            encodedVorbisBytes = byteArrayOf(0x4F, 0x67, 0x67, 0x53),
            wasTranscoded = true,
            isGridUploadable = true,
        )
        val strippedSound = AssetUploadLogic.stripEncodedBytes(sound) as AssetInspection.Sound
        assertNull(strippedSound.encodedVorbisBytes)
        assertEquals(3.5f, strippedSound.durationSec)
        assertTrue(strippedSound.isGridUploadable)
        assertTrue(strippedSound.wasTranscoded)

        val text = AssetInspection.Text(
            isLslScript = true,
            isSluaScript = false,
            lineCount = 5,
            charCount = 80,
            previewSnippet = "default {}",
            byteSize = 80,
        )
        assertEquals(text, AssetUploadLogic.stripEncodedBytes(text))
    }

    @Test
    fun bulkUploadItemIsCompatibleWithSpooledPayloadWithoutHeapBytes() {
        val spooled = BulkUploadItem(
            id = 1,
            sourceUri = "content://test/brick.png",
            spooledPayloadPath = "/tmp/spool/item_1.bin",
            encodedByteSize = 512L,
            fileName = "brick.png",
            assetName = "brick",
            kind = UploadAssetKind.IMAGE,
            status = BulkUploadItemStatus.READY,
            payloadBytes = null,
        )
        assertTrue(spooled.hasPayload)
        assertTrue(spooled.isCompatible)
        assertTrue(spooled.isUploadableNow)

        val uploadedAndCleared = spooled.copy(
            status = BulkUploadItemStatus.UPLOADED,
            spooledPayloadPath = null,
            encodedByteSize = 0L,
            payloadBytes = null,
        )
        assertFalse(uploadedAndCleared.hasPayload)
        assertFalse(uploadedAndCleared.isUploadableNow)
        val summary = AssetUploadLogic.summarizeBulkQueue(listOf(uploadedAndCleared))
        assertEquals(1, summary.uploadedCount)
        assertEquals(0, summary.compatibleCount)
        assertEquals(0, summary.skippedCount)
    }

    @Test
    fun resolveSingleAssetPayloadBytesSerializesLlsdXmlAssetResourcesForMesh() {
        val mesh = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = minimalCollada,
            fileName = "quad.dae",
            options = ColladaToGltfOptions(),
        )

        val payload = AssetUploadLogic.resolveSingleAssetPayloadBytes(UploadAssetKind.MESH, mesh, null)
        assertNotNull("Mesh payload must not be null", payload)
        val parsed = Llsd.parseXml(payload!!).asLlsdMap()
        assertNotNull("Mesh Step 2 payload must parse as LLSD XML map", parsed)
        assertEquals("MUT_Unspecified", parsed!!["metric"])
        val meshList = parsed["mesh_list"].asLlsdList()
        assertNotNull(meshList)
        assertArrayEquals(mesh.llMeshBytes, meshList!!.single() as ByteArray)
        assertTrue(parsed["texture_list"].asLlsdList()!!.isEmpty())
        assertEquals(1, parsed["instance_list"].asLlsdList()!!.size)

        // When Step 1 cached the exact serialized XML bytes, Step 2 reuses them verbatim.
        val cachedXml = MeshUploadEncoder.serializeAssetResourcesXml(
            MeshUploadEncoder.buildAssetResources(
                model = mesh.parsedModel,
                llMeshBytes = mesh.llMeshBytes,
                boundsSize = mesh.lodPackage.boundsSize,
                options = mesh.meshUploadOptions.copy(scaleMultiplier = 2.0f),
            ),
        )
        val cachedMesh = mesh.copy(quotedAssetResourcesXml = cachedXml)
        val resolvedFromCache = AssetUploadLogic.resolveSingleAssetPayloadBytes(UploadAssetKind.MESH, cachedMesh, null)
        assertArrayEquals(cachedXml, resolvedFromCache)
    }

    @Test
    fun resolveMeshEmbeddedTexturesRunsLazilyCachesAndPassesThroughJ2c() = runTest {
        val baseMesh = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = minimalCollada,
            fileName = "quad.dae",
            options = ColladaToGltfOptions(),
        )
        val rawPngStub = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val existingJ2c = J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 3,
            pixels = ByteArray(4 * 4 * 3) { 0x40 },
        ).bytes
        val transcodedJ2c = J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 3,
            pixels = ByteArray(4 * 4 * 3) { 0x7F },
        ).bytes
        val meshWithEmbedded = baseMesh.copy(embeddedTextures = listOf(rawPngStub, existingJ2c))

        var transcodeCalls = 0
        val transcoder: suspend (Int, ByteArray) -> ByteArray = { _, _ ->
            transcodeCalls += 1
            transcodedJ2c
        }

        // Disabled includeTextures skips transcoding completely
        val (unchangedMesh, skippedTextures) = AssetUploadLogic.resolveMeshEmbeddedTexturesForUpload(
            mesh = meshWithEmbedded,
            includeTextures = false,
            textureTranscoder = transcoder,
        )
        assertEquals(0, transcodeCalls)
        assertTrue(skippedTextures.isEmpty())
        assertNull(unchangedMesh.transcodedEmbeddedTextures)

        // Enabled includeTextures transcodes only the raw PNG and passes through the existing .j2c
        val (cachedMesh, activeTextures) = AssetUploadLogic.resolveMeshEmbeddedTexturesForUpload(
            mesh = meshWithEmbedded,
            includeTextures = true,
            textureTranscoder = transcoder,
        )
        assertEquals(1, transcodeCalls)
        assertEquals(2, activeTextures.size)
        assertArrayEquals(transcodedJ2c, activeTextures[0])
        assertArrayEquals(existingJ2c, activeTextures[1])
        assertTrue(activeTextures.all { MeshUploadEncoder.isJpeg2000Codestream(it) })

        // Subsequent resolution reuses cached transcoded textures without transcoding again
        val (_, reusedTextures) = AssetUploadLogic.resolveMeshEmbeddedTexturesForUpload(
            mesh = cachedMesh,
            includeTextures = true,
            textureTranscoder = transcoder,
        )
        assertEquals(1, transcodeCalls)
        assertEquals(2, reusedTextures.size)

        // Re-encoding geometry options preserves cached transcoded textures and clears stale quote XML
        val reencoded = AssetUploadLogic.reencodePreparedMesh(
            current = cachedMesh.copy(quotedAssetResourcesXml = byteArrayOf(1, 2, 3)),
            meshUploadOptions = MeshUploadOptions(includeTextures = true, scaleMultiplier = 1.5f),
        )
        assertNotNull(reencoded.transcodedEmbeddedTextures)
        assertNull(reencoded.quotedAssetResourcesXml)
        val step2Payload = AssetUploadLogic.resolveSingleAssetPayloadBytes(UploadAssetKind.MESH, reencoded, null)
        val parsed = Llsd.parseXml(step2Payload!!).asLlsdMap()!!
        val texList = parsed["texture_list"].asLlsdList()!!
        assertEquals(2, texList.size)
        assertTrue(texList.all { MeshUploadEncoder.isJpeg2000Codestream(it as ByteArray) })
    }

    private fun buildEmbeddedGltfBox(sx: Float, sy: Float, sz: Float): ByteArray {
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val mergedPos = ArrayList<Float>()
        val mergedNorm = ArrayList<Float>()
        val mergedIdx = ArrayList<Int>()
        var vertBase = 0
        for (face in box.faces) {
            var i = 0
            while (i + 2 < face.positions.size) {
                mergedPos += face.positions[i] * sx
                mergedPos += face.positions[i + 1] * sy
                mergedPos += face.positions[i + 2] * sz
                i += 3
            }
            for (n in face.normals) mergedNorm += n
            for (idx in face.indices) mergedIdx += (vertBase + idx)
            vertBase += face.vertexCount
        }
        val posBytes = ByteBuffer.allocate(mergedPos.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (v in mergedPos) putFloat(v)
        }.array()
        val normBytes = ByteBuffer.allocate(mergedNorm.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (v in mergedNorm) putFloat(v)
        }.array()
        val idxBytes = ByteBuffer.allocate(mergedIdx.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (i in mergedIdx) putShort(i.toShort())
        }.array()
        val combined = posBytes + normBytes + idxBytes
        val b64 = Base64.Default.encode(combined)
        return """
            {
              "asset": { "version": "2.0" },
              "meshes": [{
                "name": "YUpBox",
                "primitives": [{
                  "attributes": { "POSITION": 0, "NORMAL": 1 },
                  "indices": 2
                }]
              }],
              "buffers": [{ "uri": "data:application/octet-stream;base64,$b64", "byteLength": ${combined.size} }],
              "bufferViews": [
                { "buffer": 0, "byteOffset": 0, "byteLength": ${posBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size}, "byteLength": ${normBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size + normBytes.size}, "byteLength": ${idxBytes.size} }
              ],
              "accessors": [
                { "bufferView": 0, "componentType": 5126, "count": ${mergedPos.size / 3}, "type": "VEC3" },
                { "bufferView": 1, "componentType": 5126, "count": ${mergedNorm.size / 3}, "type": "VEC3" },
                { "bufferView": 2, "componentType": 5123, "count": ${mergedIdx.size}, "type": "SCALAR" }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    @Test
    fun offlineStudioColladaRoundTripsUprightInLlMeshAndPreservesYUpGlbExport() {
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val exported = PrimToColladaExporter.exportPrimMesh(
            mesh = box,
            name = "UprightBox",
            scale = Vec3(2f, 3f, 4f),
        )

        // Default convertToYUp = true produces a Y-up .glb for export AND Z-up (2, 3, 4) LLMesh bounds.
        val prepared = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = exported.daeBytes,
            fileName = "UprightBox.dae",
            options = ColladaToGltfOptions(convertToYUp = true, applyUnitScale = true),
        )
        assertEquals(2f, prepared.lodPackage.boundsSize[0], 1e-3f)
        assertEquals(3f, prepared.lodPackage.boundsSize[1], 1e-3f)
        assertEquals(4f, prepared.lodPackage.boundsSize[2], 1e-3f)
        assertTrue(prepared.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in prepared.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in prepared.diagnostics.anomalies)

        // Exported .glb remains valid glTF 2.0 Y-up (2, 4, 3).
        val exportedGlb = requireNotNull(prepared.glbBytes)
        val rawGlbPkg = MeshUploadEncoder.encodeMultiLodPackage(
            MeshUploadEncoder.parseGlb(exportedGlb, "UprightBox.glb", convertYUpToZUp = false),
        )
        assertEquals(2f, rawGlbPkg.boundsSize[0], 1e-3f)
        assertEquals(4f, rawGlbPkg.boundsSize[1], 1e-3f)
        assertEquals(3f, rawGlbPkg.boundsSize[2], 1e-3f)

        // convertToYUp = false on Z_UP COLLADA also yields (2, 3, 4) without double rotation.
        val preparedNoYUp = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = exported.daeBytes,
            fileName = "UprightBox.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = true),
        )
        assertEquals(2f, preparedNoYUp.lodPackage.boundsSize[0], 1e-3f)
        assertEquals(3f, preparedNoYUp.lodPackage.boundsSize[1], 1e-3f)
        assertEquals(4f, preparedNoYUp.lodPackage.boundsSize[2], 1e-3f)

        // Re-encoding an already-prepared mesh does not double-rotate.
        val reencoded = AssetUploadLogic.reencodePreparedMesh(
            prepared,
            MeshUploadOptions(scaleMultiplier = 1.0f),
        )
        assertEquals(2f, reencoded.lodPackage.boundsSize[0], 1e-3f)
        assertEquals(3f, reencoded.lodPackage.boundsSize[1], 1e-3f)
        assertEquals(4f, reencoded.lodPackage.boundsSize[2], 1e-3f)
    }

    @Test
    fun directGltfAndGlbAndCustomMeshFilesNormalizeToMatchingZUpBounds() {
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val daeExport = PrimToColladaExporter.exportPrimMesh(
            mesh = box,
            name = "ScaledBox",
            scale = Vec3(2f, 3f, 4f),
        )
        // Standard glTF 2.0 Y-up .glb of size (2, 4, 3) -> Z-up (2, 3, 4).
        val yUpGlbBytes = ColladaToGltfConverter.convert(
            daeBytes = daeExport.daeBytes,
            fileName = "ScaledBox.dae",
            options = ColladaToGltfOptions(convertToYUp = true, applyUnitScale = true),
        ).glbBytes
        val yUpGltfBytes = buildEmbeddedGltfBox(sx = 2f, sy = 4f, sz = 3f)

        val directGlb = AssetUploadLogic.prepareDirectGltfMesh(yUpGlbBytes, "ScaledBox.glb")
        assertEquals(2f, directGlb.lodPackage.boundsSize[0], 1e-3f)
        assertEquals(3f, directGlb.lodPackage.boundsSize[1], 1e-3f)
        assertEquals(4f, directGlb.lodPackage.boundsSize[2], 1e-3f)
        assertTrue(directGlb.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in directGlb.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in directGlb.diagnostics.anomalies)

        val directGltf = AssetUploadLogic.prepareDirectGltfMesh(yUpGltfBytes, "ScaledBox.gltf")
        assertEquals(2f, directGltf.lodPackage.boundsSize[0], 1e-3f)
        assertEquals(3f, directGltf.lodPackage.boundsSize[1], 1e-3f)
        assertEquals(4f, directGltf.lodPackage.boundsSize[2], 1e-3f)
        assertTrue(directGltf.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in directGltf.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in directGltf.diagnostics.anomalies)

        // Custom LOD / physics files across .dae, .glb, and .gltf all normalize to Z-up (2, 3, 4).
        val customDae = AssetUploadLogic.parseAndValidateCustomMeshFile(daeExport.daeBytes, "lod_med.dae")
        val customGlb = AssetUploadLogic.parseAndValidateCustomMeshFile(yUpGlbBytes, "lod_low.glb")
        val customGltf = AssetUploadLogic.parseAndValidateCustomMeshFile(yUpGltfBytes, "physics.gltf")
        for (model in listOf(customDae, customGlb, customGltf)) {
            val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)
            assertEquals(2f, pkg.boundsSize[0], 1e-3f)
            assertEquals(3f, pkg.boundsSize[1], 1e-3f)
            assertEquals(4f, pkg.boundsSize[2], 1e-3f)
        }
    }
}
