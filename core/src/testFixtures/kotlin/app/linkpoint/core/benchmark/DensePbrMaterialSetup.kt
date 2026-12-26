package app.linkpoint.core.benchmark

import app.linkpoint.core.LiveLatencyRecorder
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import java.util.UUID

/**
 * Separates pre-measurement `dense-pbr` PBR material verification/provisioning from timed
 * read-path asset fetch (`viewer_asset` / `asset_fetch`) measurement.
 *
 * When a loaded `dense-pbr` OAR already carries the expected PBR material bindings on scene
 * objects, [prepare] completes with zero runtime uploads. When bindings are missing (for
 * example on stock OpenSim 0.9.3.0, which does not echo `PARAMS_RENDER_MATERIAL (0x80)` from
 * OAR load), [prepare] either fails fast (when [failFastOnMissingBindings] is enabled) or
 * executes and times an explicit pre-measurement setup phase before read-path timers begin.
 */
object DensePbrMaterialSetup {
    const val SETUP_OPERATION_NAME: String = "pbr_material_setup"

    data class Result(
        val materialIds: List<UUID>,
        val bindingsPreloaded: Boolean,
        val provisionedCount: Int,
        val setupDurationNs: Long,
    ) {
        val setupDurationMs: Double
            get() = LiveLatencyRecorder.nanosToElapsedMs(setupDurationNs)
    }

    fun encodeGltfMaterialAsset(material: GltfMaterial): ByteArray = LlsdBinary.encode(
        mapOf(
            "version" to "1.1",
            "type" to GltfMaterial.ASSET_TYPE,
            "data" to material.toGltfJson(),
        ),
    )

    fun buildSyntheticMaterial(
        index: Int,
        sampleTextureIds: List<UUID>,
    ): GltfMaterial {
        val textures = sampleTextureIds.ifEmpty { listOf(FaceAppearance.BLANK_ID) }
        val baseTex = textures[(index * 3) % textures.size]
        val normalTex = textures[(index * 3 + 1) % textures.size]
        val mrTex = textures[(index * 3 + 2) % textures.size]
        return GltfMaterial(
            baseColor = floatArrayOf(0.85f, 0.75f + (index % 3) * 0.08f, 0.65f + (index % 2) * 0.2f, 1f),
            metallicFactor = if (index % 2 == 0) 0.85f else 0.15f,
            roughnessFactor = 0.2f + (index % 4) * 0.2f,
            alphaMode = if (index == 5) AlphaMode.BLEND else AlphaMode.OPAQUE,
            textures =
            mapOf(
                TextureSlot.BASE_COLOR to baseTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.METALLIC_ROUGHNESS to mrTex,
            ),
        )
    }

    suspend fun prepare(
        expectedMaterialCount: Int,
        existingMaterialIds: List<UUID>,
        sampleTextureIds: List<UUID>,
        targetObjectIds: List<UUID>,
        failFastOnMissingBindings: Boolean = false,
        nanoTime: () -> Long = System::nanoTime,
        awaitUploadCapabilities: suspend () -> Unit = {},
        uploadMaterial: suspend (name: String, gltfMaterialBytes: ByteArray) -> UUID,
        commitFaceMaterial: suspend (objectId: UUID, faces: List<Int>, material: GltfMaterial) -> Unit,
    ): Result {
        require(expectedMaterialCount >= 0) {
            "expectedMaterialCount must be >= 0 (was $expectedMaterialCount)"
        }
        val distinctExisting = existingMaterialIds.distinct()
        if (distinctExisting.size >= expectedMaterialCount) {
            return Result(
                materialIds = distinctExisting,
                bindingsPreloaded = true,
                provisionedCount = 0,
                setupDurationNs = 0L,
            )
        }
        if (failFastOnMissingBindings) {
            throw IllegalStateException(
                "Loaded dense-pbr OAR lacks expected PBR material bindings: found ${distinctExisting.size}, " +
                    "expected >= $expectedMaterialCount (fail-fast mode enabled).",
            )
        }

        val setupStartNs = nanoTime()
        awaitUploadCapabilities()
        val resolvedIds = distinctExisting.toMutableList()
        val missingCount = expectedMaterialCount - distinctExisting.size
        for (offset in 0 until missingCount) {
            val materialIndex = distinctExisting.size + offset
            val material = buildSyntheticMaterial(materialIndex, sampleTextureIds)
            val uploadedId =
                uploadMaterial(
                    "DensePbrMaterial-$materialIndex",
                    encodeGltfMaterialAsset(material),
                )
            if (targetObjectIds.isNotEmpty()) {
                val targetObjectId = targetObjectIds[materialIndex % targetObjectIds.size]
                commitFaceMaterial(targetObjectId, listOf(0), material)
            }
            if (uploadedId !in resolvedIds) {
                resolvedIds += uploadedId
            }
        }
        val setupElapsedNs = (nanoTime() - setupStartNs).coerceAtLeast(0L)
        return Result(
            materialIds = resolvedIds,
            bindingsPreloaded = false,
            provisionedCount = missingCount,
            setupDurationNs = setupElapsedNs,
        )
    }
}
