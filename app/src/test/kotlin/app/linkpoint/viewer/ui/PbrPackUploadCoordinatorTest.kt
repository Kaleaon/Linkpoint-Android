package app.linkpoint.viewer.ui

import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PbrPackUploadCoordinatorTest {

    private fun sampleSession(
        faceTargets: List<PbrPackFaceTarget> = emptyList(),
    ): PbrPackUploadSession {
        val rgba = ByteArray(16 * 16 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else 128.toByte() }
        val maps = PbrMaterialSynthesizer.synthesize(size = 16, rgbaBottomUp = rgba, params = PbrSynthesisParams())
        return PbrPackUploadSession.fromSynthesizedMaps(
            packName = "Scanned Stone",
            maps = maps,
            faceTargets = faceTargets,
        )
    }

    private class FakePbrTransport(
        private val textureFee: Int = 10,
        private val materialFee: Int = 10,
        private val failTextureAtCall: Int? = null,
        private val failMaterialUpload: Boolean = false,
    ) : PbrPackUploadTransport {
        val quotedTextureNames = mutableListOf<String>()
        val quotedMaterialNames = mutableListOf<String>()
        val uploadedTextureNames = mutableListOf<String>()
        var uploadedMaterialJson: String? = null
        val committedFaces = mutableListOf<Pair<UUID, Int>>()
        private var textureUploadCount = 0

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
        ): AssetUploadQuote {
            quotedTextureNames += name
            return AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/tex/${quotedTextureNames.size}",
                uploadPrice = textureFee,
            )
        }

        override suspend fun requestMaterialUploadQuote(
            name: String,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
        ): AssetUploadQuote {
            quotedMaterialNames += name
            return AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 25,
                folderId = targetFolderId ?: UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = nextOwnerMask,
                uploaderUrl = "https://sim.example/upload/mat/${quotedMaterialNames.size}",
                uploadPrice = materialFee,
            )
        }

        override suspend fun confirmTextureUpload(
            quote: AssetUploadQuote,
            j2cBytes: ByteArray,
        ): UploadedAssetResult {
            textureUploadCount++
            if (failTextureAtCall == textureUploadCount) {
                throw IllegalStateException("Simulated transient upload failure on ${quote.name}")
            }
            uploadedTextureNames += quote.name
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfJsonBytes: ByteArray,
            description: String,
            targetFolderId: UUID?,
            nextOwnerMask: Int,
            quote: AssetUploadQuote,
        ): UploadedAssetResult {
            if (failMaterialUpload) {
                throw IllegalStateException("Simulated material upload failure")
            }
            uploadedMaterialJson = gltfJsonBytes.toString(Charsets.UTF_8)
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun commitFaceMaterialEdit(
            objectId: UUID,
            side: Int,
            material: GltfMaterial,
        ): Boolean {
            committedFaces += objectId to side
            return true
        }
    }

    @Test
    fun `quotes all assets upfront, uploads textures before shared-ORM glTF material, and applies to face`() = runTest {
        val objectId = UUID.randomUUID()
        val transport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val initial = sampleSession(faceTargets = listOf(PbrPackFaceTarget(objectId, 2)))

        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(initial, transport)
        assertTrue(quoted.isFullyQuoted)
        assertEquals(3, transport.quotedTextureNames.size)
        assertEquals(1, transport.quotedMaterialNames.size)
        assertEquals(4, quoted.remainingUploadCount)
        assertEquals(40, quoted.totalRemainingFeeLinden)

        val result = PbrPackUploadCoordinator.executeUpload(quoted, transport)
        assertTrue("Expected Success, got $result", result is PbrPackUploadResult.Success)
        val success = result as PbrPackUploadResult.Success

        assertEquals(3, transport.uploadedTextureNames.size)
        assertEquals(1, success.appliedFaceCount)
        assertEquals(listOf(objectId to 2), transport.committedFaces)

        // Verify ORM texture UUID is shared across METALLIC_ROUGHNESS and OCCLUSION in final glTF JSON
        val ormId = success.finalMaterial.textures[TextureSlot.METALLIC_ROUGHNESS]
        assertNotNull(ormId)
        assertEquals(ormId, success.finalMaterial.textures[TextureSlot.OCCLUSION])
        val gltfJson = requireNotNull(transport.uploadedMaterialJson)
        val parsed = GltfMaterial.parseGltf(gltfJson)
        assertEquals(ormId, parsed.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(ormId, parsed.textures[TextureSlot.OCCLUSION])
    }

    @Test
    fun `enforces LindenSpendGuardrails hard block on combined pack L$ total before transmitting`() = runTest {
        val transport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val quoted = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), transport)
        assertEquals(40, quoted.totalRemainingFeeLinden)

        val strictConfig = LindenSpendGuardrailConfig(
            dailyCapLinden = 30,
            mode = SpendGuardrailMode.HARD_BLOCK,
        )
        val outcome = PbrPackUploadCoordinator.executeUpload(
            session = quoted,
            transport = transport,
            guardrailConfig = strictConfig,
        )
        assertTrue("Expected BlockedByGuardrails, got $outcome", outcome is PbrPackUploadResult.BlockedByGuardrails)
        assertTrue("No texture uploads should execute when blocked by guardrails", transport.uploadedTextureNames.isEmpty())
        assertEquals(null, transport.uploadedMaterialJson)
    }

    @Test
    fun `partial upload failure retains confirmed texture UUIDs so retry skips already uploaded maps`() = runTest {
        // Fail on 3rd texture upload (ORM), after BaseColor and Normal succeed
        val failingTransport = FakePbrTransport(textureFee = 10, materialFee = 10, failTextureAtCall = 3)
        val quoted1 = PbrPackUploadCoordinator.quoteRemainingAssets(sampleSession(), failingTransport)
        val failed = PbrPackUploadCoordinator.executeUpload(quoted1, failingTransport)

        assertTrue("Expected Failed, got $failed", failed is PbrPackUploadResult.Failed)
        val partialSession = (failed as PbrPackUploadResult.Failed).session
        assertEquals(2, partialSession.confirmedTextureIds.size)
        assertTrue(PbrPackMapSlot.BASE_COLOR in partialSession.confirmedTextureIds)
        assertTrue(PbrPackMapSlot.NORMAL in partialSession.confirmedTextureIds)
        assertFalse(PbrPackMapSlot.ORM in partialSession.confirmedTextureIds)
        assertEquals(listOf(PbrPackMapSlot.ORM), partialSession.remainingTextureSlots)

        // Retry with healthy transport: should quote & upload ONLY ORM + Material (L$20, not L$40)
        val retryTransport = FakePbrTransport(textureFee = 10, materialFee = 10)
        val quoted2 = PbrPackUploadCoordinator.quoteRemainingAssets(partialSession, retryTransport)
        assertEquals(1, retryTransport.quotedTextureNames.size)
        assertEquals(1, retryTransport.quotedMaterialNames.size)
        assertEquals(20, quoted2.totalRemainingFeeLinden)

        val retryOutcome = PbrPackUploadCoordinator.executeUpload(quoted2, retryTransport)
        assertTrue("Expected Success on retry, got $retryOutcome", retryOutcome is PbrPackUploadResult.Success)
        assertEquals(1, retryTransport.uploadedTextureNames.size)
        val finalMat = (retryOutcome as PbrPackUploadResult.Success).finalMaterial
        assertEquals(partialSession.confirmedTextureIds[PbrPackMapSlot.BASE_COLOR], finalMat.textures[TextureSlot.BASE_COLOR])
        assertEquals(partialSession.confirmedTextureIds[PbrPackMapSlot.NORMAL], finalMat.textures[TextureSlot.NORMAL])
    }
}
