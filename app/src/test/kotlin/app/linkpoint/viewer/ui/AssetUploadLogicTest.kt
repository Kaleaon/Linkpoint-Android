package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.ColladaToGltfOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetUploadLogicTest {

    private val minimalCollada = """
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

    @Test
    fun detectsAssetKindsFromExtensionAndMagicBytes() {
        assertEquals(UploadAssetKind.MESH, AssetUploadLogic.detectKind("chair.dae", minimalCollada, UploadAssetKind.IMAGE))
        assertEquals(UploadAssetKind.MESH, AssetUploadLogic.detectKind("model.glb", byteArrayOf(0x67, 0x6C, 0x54, 0x46), UploadAssetKind.SOUND))
        assertEquals(UploadAssetKind.IMAGE, AssetUploadLogic.detectKind("albedo.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47), UploadAssetKind.MESH))
        assertEquals(UploadAssetKind.ANIMATION, AssetUploadLogic.detectKind("dance.bvh", "HIERARCHY\nROOT Hips".toByteArray(), UploadAssetKind.MESH))
        assertEquals(UploadAssetKind.SOUND, AssetUploadLogic.detectKind("chime.wav", "RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(), UploadAssetKind.MESH))
        assertEquals(
            UploadAssetKind.MATERIAL,
            AssetUploadLogic.detectKind("wood.gltf", """{"materials":[{"pbrMetallicRoughness":{}}]}""".toByteArray(), UploadAssetKind.MESH),
        )
        assertEquals(UploadAssetKind.TEXT, AssetUploadLogic.detectKind("door.lsl", "default { state_entry() {} }".toByteArray(), UploadAssetKind.MESH))
    }

    @Test
    fun colladaUploadIsGatedUntilGltfConversionCompletes() {
        val mesh = AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
            daeBytes = minimalCollada,
            fileName = "chair.dae",
            options = ColladaToGltfOptions(convertToYUp = true),
        )
        assertTrue(mesh.isColladaSource)
        assertNotNull(mesh.glbBytes)
        assertNotNull(mesh.conversionResult)
        assertTrue(mesh.llMeshBytes.isNotEmpty())

        // Pending conversion MUST block grid upload
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
            ),
        )

        // Converting in progress MUST block grid upload
        assertFalse(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
            ),
        )

        // Completed Collada -> glTF conversion unlocks grid upload
        assertTrue(
            AssetUploadLogic.isReadyForGridUpload(
                kind = UploadAssetKind.MESH,
                meshStage = MeshConversionStage.GLTF_READY,
                inspection = mesh,
                rawBytes = minimalCollada,
                parseError = null,
            ),
        )
    }

    @Test
    fun inspectsWavPcmAndBvhAnimationHeaders() {
        // 1 second of mono 44100Hz 16-bit PCM WAV (88200 bytes data)
        val dataSize = 88200
        val wav = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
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

        val sound = AssetUploadLogic.inspectSound(wav, "beep.wav")
        assertEquals(1, sound.channels)
        assertEquals(44100, sound.sampleRateHz)
        assertEquals(16, sound.bitsPerSample)
        assertEquals(1.0f, sound.durationSec)
        assertNull(sound.warning)

        val bvh = """
            HIERARCHY
            ROOT hip
            {
              JOINT torso
              {
              }
            }
            MOTION
            Frames: 60
            Frame Time: 0.0333333
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val anim = AssetUploadLogic.inspectAnimation(bvh, "wave.bvh")
        assertEquals(2, anim.jointCount)
        assertEquals(60, anim.frameCount)
        assertNotNull(anim.durationSec)
        assertNull(anim.warning)
    }

    @Test
    fun nextOwnerPermissionsMaskEnforcesCopyOrTransfer() {
        val fullPerm = AssetUploadLogic.nextOwnerPermissionsMask(modify = true, copy = true, transfer = true)
        assertEquals(
            AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_MODIFY or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
            fullPerm,
        )

        val fallback = AssetUploadLogic.nextOwnerPermissionsMask(modify = false, copy = false, transfer = false)
        assertTrue((fallback and AssetUploadLogic.PERM_TRANSFER) != 0)
        assertEquals(0, fallback and AssetUploadLogic.PERM_MODIFY)
        assertEquals(0, fallback and AssetUploadLogic.PERM_COPY)
    }
}
