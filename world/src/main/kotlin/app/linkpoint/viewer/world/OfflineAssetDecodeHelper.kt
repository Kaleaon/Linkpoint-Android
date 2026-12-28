package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.LlMesh
import kotlinx.coroutines.CancellationException

/**
 * Tier-aware decode policy shared by offline Build Studio and offline Dressing Room loaders so
 * offline sculpt maps and meshes match live-world [AssetStreamingTier] and
 * [app.linkpoint.core.scene.SculptFetcher] memory budgets.
 */
data class OfflineAssetDecodePolicy(
    val sculptMaxDimension: Int,
    val sculptMaxSourcePixels: Long,
    val preferredMeshLod: String,
    val meshMaxInflatedBytes: Int,
) {
    companion object {
        /** Matches [app.linkpoint.core.scene.SculptFetcher]'s default 64×64 sculpt cap. */
        const val SCULPT_MAX_DIMENSION: Int = 64

        /** Preferred mesh LOD on memory-constrained Android devices. */
        const val CONSTRAINED_PREFERRED_MESH_LOD: String = "medium_lod"

        /** Preferred mesh LOD on standard and high-end Android devices. */
        const val STANDARD_PREFERRED_MESH_LOD: String = "high_lod"

        fun forDeviceTier(deviceTier: DeviceTier): OfflineAssetDecodePolicy {
            val streamingTier = AssetStreamingTier.fromDeviceTier(deviceTier)
            val preferredMeshLod = if (deviceTier == DeviceTier.CONSTRAINED) {
                CONSTRAINED_PREFERRED_MESH_LOD
            } else {
                STANDARD_PREFERRED_MESH_LOD
            }
            return OfflineAssetDecodePolicy(
                sculptMaxDimension = SCULPT_MAX_DIMENSION,
                sculptMaxSourcePixels = streamingTier.sculptMaxSourcePixels.coerceAtLeast(1L),
                preferredMeshLod = preferredMeshLod,
                meshMaxInflatedBytes = streamingTier.meshMaxInflatedBytes.coerceAtLeast(1),
            )
        }
    }
}

/**
 * Pure-Kotlin offline decoder for cached sculpt maps and `.llmesh` assets.
 *
 * Strictly read-only on caller-supplied bytes with zero network calls, preserving
 * [CancellationException] propagation while returning `null` on corrupt or oversized assets.
 */
object OfflineAssetDecoder {
    fun decodeMesh(
        bytes: ByteArray,
        policy: OfflineAssetDecodePolicy,
    ): LlMesh.Decoded? = decodeMesh(
        bytes = bytes,
        preferredLod = policy.preferredMeshLod,
        maxInflatedBytes = policy.meshMaxInflatedBytes,
    )

    fun decodeMesh(
        bytes: ByteArray,
        preferredLod: String?,
        maxInflatedBytes: Int,
    ): LlMesh.Decoded? = decodeMesh(
        bytes = bytes,
        preferredLod = preferredLod,
        maxInflatedBytes = maxInflatedBytes,
        meshDecode = LlMesh::decode,
    )

    internal fun decodeMesh(
        bytes: ByteArray,
        preferredLod: String?,
        maxInflatedBytes: Int,
        meshDecode: (ByteArray, String?, Int) -> LlMesh.Decoded,
    ): LlMesh.Decoded? = try {
        meshDecode(bytes, preferredLod, maxInflatedBytes.coerceAtLeast(1))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    fun decodeSculpt(
        bytes: ByteArray,
        policy: OfflineAssetDecodePolicy,
    ): J2kImage? = decodeSculpt(
        bytes = bytes,
        maxSourcePixels = policy.sculptMaxSourcePixels,
        maxDimension = policy.sculptMaxDimension,
    )

    fun decodeSculpt(
        bytes: ByteArray,
        maxSourcePixels: Long,
        maxDimension: Int = OfflineAssetDecodePolicy.SCULPT_MAX_DIMENSION,
    ): J2kImage? = decodeSculpt(
        bytes = bytes,
        maxSourcePixels = maxSourcePixels,
        maxDimension = maxDimension,
        j2kDecode = J2kDecoder::decode,
    )

    internal fun decodeSculpt(
        bytes: ByteArray,
        maxSourcePixels: Long,
        maxDimension: Int,
        j2kDecode: (ByteArray, Int, Long) -> J2kImage,
    ): J2kImage? = try {
        val targetDim = maxDimension.coerceAtLeast(1)
        val decoded = j2kDecode(
            bytes,
            J2kHeader.discardLevelsFor(bytes, targetDim),
            maxSourcePixels.coerceAtLeast(1L),
        )
        val sized = TextureOps.downsampleToMaxDimension(decoded, targetDim, TextureUsage.LINEAR_DATA)
        if (sized.width > 0 && sized.height > 0 && sized.components > 0) sized else null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}
