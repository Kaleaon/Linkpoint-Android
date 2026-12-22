package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import kotlinx.coroutines.CancellationException
import java.time.ZoneId
import java.util.UUID

/** Individual texture maps included in an on-device synthesized PBR material pack. */
enum class PbrPackMapSlot(
    val suffix: String,
    val label: String,
) {
    BASE_COLOR(suffix = "BaseColor", label = "Base Color"),
    NORMAL(suffix = "Normal", label = "Normal"),
    ORM(suffix = "ORM", label = "ORM (Occlusion / Roughness / Metallic)"),
}

/** Optional live prim face target to update via [ViewerSession.commitFaceMaterialEdit] after pack upload. */
data class PbrPackFaceTarget(
    val objectId: UUID,
    val side: Int,
)

/**
 * Stateful staging session for a multi-asset PBR material pack upload.
 *
 * Retains [confirmedTextureIds] across partial upload failures so retries only quote and upload
 * remaining textures without re-charging L$ for already confirmed maps.
 */
data class PbrPackUploadSession(
    val packName: String,
    val localMaterialId: UUID? = null,
    val params: PbrSynthesisParams = PbrSynthesisParams(),
    val encodedMapsJ2c: Map<PbrPackMapSlot, ByteArray>,
    val confirmedTextureIds: Map<PbrPackMapSlot, UUID> = emptyMap(),
    val quotedMaps: Map<PbrPackMapSlot, AssetUploadQuote> = emptyMap(),
    val quotedMaterial: AssetUploadQuote? = null,
    val faceTargets: List<PbrPackFaceTarget> = emptyList(),
    val applyToPreviewedFacesAfterUpload: Boolean = faceTargets.isNotEmpty(),
) {
    /** Texture slots that have not yet received a confirmed server UUID. */
    val remainingTextureSlots: List<PbrPackMapSlot>
        get() = PbrPackMapSlot.entries.filter { it !in confirmedTextureIds }

    /** True when all remaining unconfirmed textures and the material asset hold active server quotes. */
    val isFullyQuoted: Boolean
        get() = quotedMaterial != null &&
            quotedMaterial.uploaderUrl.isNotBlank() &&
            remainingTextureSlots.all { slot ->
                val q = quotedMaps[slot]
                q != null && q.uploaderUrl.isNotBlank()
            }

    /** Combined server-quoted L$ fee across all remaining unconfirmed textures plus the material asset. */
    val totalRemainingFeeLinden: Int
        get() {
            var total = quotedMaterial?.uploadPrice?.coerceAtLeast(0) ?: 0
            for (slot in remainingTextureSlots) {
                total += quotedMaps[slot]?.uploadPrice?.coerceAtLeast(0) ?: 0
            }
            return total
        }

    /** Total number of remaining uploads (unconfirmed textures + 1 material asset). */
    val remainingUploadCount: Int
        get() = remainingTextureSlots.size + 1

    /** Clear stale server quotes while preserving [confirmedTextureIds] across retries. */
    fun invalidateQuotes(): PbrPackUploadSession = copy(
        quotedMaps = emptyMap(),
        quotedMaterial = null,
    )

    /**
     * Build the final [GltfMaterial] once all three server texture UUIDs are confirmed.
     * Shares the packed ORM UUID across both [TextureSlot.METALLIC_ROUGHNESS] and
     * [TextureSlot.OCCLUSION] so [GltfMaterial.toGltfJson] references three textures instead of four.
     */
    fun buildFinalGltfMaterial(): GltfMaterial? {
        val baseId = confirmedTextureIds[PbrPackMapSlot.BASE_COLOR] ?: return null
        val normalId = confirmedTextureIds[PbrPackMapSlot.NORMAL] ?: return null
        val ormId = confirmedTextureIds[PbrPackMapSlot.ORM] ?: return null
        require(!LocalTextureRegistry.isLocalTextureId(baseId)) { "Base Color UUID must be a server asset UUID" }
        require(!LocalTextureRegistry.isLocalTextureId(normalId)) { "Normal UUID must be a server asset UUID" }
        require(!LocalTextureRegistry.isLocalTextureId(ormId)) { "ORM UUID must be a server asset UUID" }
        return GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallicFactor = 1f,
            roughnessFactor = 1f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseId,
                TextureSlot.NORMAL to normalId,
                TextureSlot.METALLIC_ROUGHNESS to ormId,
                TextureSlot.OCCLUSION to ormId,
            ),
            normalScale = 1f,
            occlusionStrength = 1f,
        )
    }

    companion object {
        /** Flip bottom-up RGBA8 (`v = 0` at row 0) to top-down row order for [J2kEncoder.encode]. */
        internal fun flipRgbaBottomUpToTopDown(rgba: ByteArray, width: Int, height: Int): ByteArray {
            val rowBytes = width * 4
            val out = ByteArray(height * rowBytes)
            for (y in 0 until height) {
                val srcOffset = (height - 1 - y) * rowBytes
                val dstOffset = y * rowBytes
                System.arraycopy(rgba, srcOffset, out, dstOffset, rowBytes)
            }
            return out
        }

        /** Encode three synthesized RGBA8 maps to JPEG2000 (`.j2c`) on a background thread. */
        fun fromSynthesizedMaps(
            packName: String,
            maps: SynthesizedPbrMaps,
            localMaterialId: UUID? = null,
            faceTargets: List<PbrPackFaceTarget> = emptyList(),
        ): PbrPackUploadSession {
            val opts = J2kEncodeOptions(maxDimension = LocalTextureRegistry.MAX_DIMENSION, resizeToPowerOfTwo = true)
            val baseJ2c = J2kEncoder.encode(
                width = maps.size,
                height = maps.size,
                components = 4,
                pixels = flipRgbaBottomUpToTopDown(maps.baseColorRgbaBottomUp, maps.size, maps.size),
                options = opts,
            ).bytes
            val normalJ2c = J2kEncoder.encode(
                width = maps.size,
                height = maps.size,
                components = 4,
                pixels = flipRgbaBottomUpToTopDown(maps.normalRgbaBottomUp, maps.size, maps.size),
                options = opts,
            ).bytes
            val ormJ2c = J2kEncoder.encode(
                width = maps.size,
                height = maps.size,
                components = 4,
                pixels = flipRgbaBottomUpToTopDown(maps.ormRgbaBottomUp, maps.size, maps.size),
                options = opts,
            ).bytes
            return PbrPackUploadSession(
                packName = packName.trim().ifBlank { "PBR Material" }.take(52),
                localMaterialId = localMaterialId,
                params = maps.params,
                encodedMapsJ2c = mapOf(
                    PbrPackMapSlot.BASE_COLOR to baseJ2c,
                    PbrPackMapSlot.NORMAL to normalJ2c,
                    PbrPackMapSlot.ORM to ormJ2c,
                ),
                faceTargets = faceTargets,
                applyToPreviewedFacesAfterUpload = faceTargets.isNotEmpty(),
            )
        }
    }
}

/** Transport abstraction for quoting and uploading PBR pack assets, enabling deterministic JVM unit tests. */
interface PbrPackUploadTransport {
    suspend fun requestTextureUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
    ): AssetUploadQuote

    suspend fun requestMaterialUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
    ): AssetUploadQuote

    suspend fun confirmTextureUpload(
        quote: AssetUploadQuote,
        j2cBytes: ByteArray,
    ): UploadedAssetResult

    suspend fun uploadMaterialAsset(
        name: String,
        gltfJsonBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
        quote: AssetUploadQuote,
    ): UploadedAssetResult

    suspend fun commitFaceMaterialEdit(
        objectId: UUID,
        side: Int,
        material: GltfMaterial,
    ): Boolean
}

/** Default production [PbrPackUploadTransport] backed by [ViewerSession]. */
class ViewerSessionPbrPackUploadTransport(
    private val session: ViewerSession,
) : PbrPackUploadTransport {
    override suspend fun requestTextureUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
    ): AssetUploadQuote = session.requestTextureUploadQuote(
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )

    override suspend fun requestMaterialUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
    ): AssetUploadQuote = session.requestMaterialUploadQuote(
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )

    override suspend fun confirmTextureUpload(
        quote: AssetUploadQuote,
        j2cBytes: ByteArray,
    ): UploadedAssetResult {
        val result = session.confirmAssetUpload(quote = quote, payload = j2cBytes)
        return UploadedAssetResult(
            assetId = result.assetId,
            inventoryItemId = result.inventoryItemId,
            folderId = result.folderId,
        )
    }

    override suspend fun uploadMaterialAsset(
        name: String,
        gltfJsonBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
        quote: AssetUploadQuote,
    ): UploadedAssetResult = session.uploadMaterialAsset(
        name = name,
        gltfMaterialBytes = gltfJsonBytes,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
        quote = quote,
    )

    override suspend fun commitFaceMaterialEdit(
        objectId: UUID,
        side: Int,
        material: GltfMaterial,
    ): Boolean = session.commitFaceMaterialEdit(objectId = objectId, side = side, material = material)
}

/** Outcome of executing a quoted PBR pack upload via [PbrPackUploadCoordinator]. */
sealed class PbrPackUploadResult {
    data class Success(
        val session: PbrPackUploadSession,
        val materialResult: UploadedAssetResult,
        val finalMaterial: GltfMaterial,
        val appliedFaceCount: Int,
    ) : PbrPackUploadResult()

    data class BlockedByGuardrails(
        val session: PbrPackUploadSession,
        val evaluation: SpendGuardrailEvaluation,
    ) : PbrPackUploadResult()

    data class Failed(
        val session: PbrPackUploadSession,
        val failedStage: String,
        val error: Throwable,
    ) : PbrPackUploadResult()
}

/**
 * Multi-asset PBR material pack upload coordinator.
 *
 * - Quotes all remaining unconfirmed textures plus the `AT_MATERIAL` asset upfront.
 * - Evaluates the combined L$ total against [LindenSpendGuardrails].
 * - Uploads textures first, immediately retaining each confirmed server UUID so retries skip
 *   already-uploaded maps and avoid duplicate L$ charges.
 * - Serializes the final [GltfMaterial] via [GltfMaterial.toGltfJson] (sharing one ORM texture
 *   index across `metallicRoughnessTexture` and `occlusionTexture`) and uploads via
 *   `uploadMaterialAsset`.
 * - Optionally applies the newly uploaded material to previewed prim faces via
 *   `commitFaceMaterialEdit`.
 */
object PbrPackUploadCoordinator {

    /**
     * Request server quotes upfront for all unconfirmed texture maps plus the `AT_MATERIAL` asset.
     */
    suspend fun quoteRemainingAssets(
        session: PbrPackUploadSession,
        transport: PbrPackUploadTransport,
        packName: String = session.packName,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = AssetUploadLogic.nextOwnerPermissionsMask(
            modify = true,
            copy = true,
            transfer = false,
        ),
    ): PbrPackUploadSession {
        val cleanName = packName.trim().ifBlank { "PBR Material" }.take(52)
        val cleanDesc = description.take(127)
        val quotedMaps = LinkedHashMap<PbrPackMapSlot, AssetUploadQuote>()
        for (slot in session.remainingTextureSlots) {
            val mapName = "${cleanName}_${slot.suffix}".take(63)
            quotedMaps[slot] = transport.requestTextureUploadQuote(
                name = mapName,
                description = cleanDesc,
                targetFolderId = targetFolderId,
                nextOwnerMask = nextOwnerMask,
            )
        }
        val materialQuote = transport.requestMaterialUploadQuote(
            name = cleanName.take(63),
            description = cleanDesc,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
        )
        return session.copy(
            packName = cleanName,
            quotedMaps = quotedMaps,
            quotedMaterial = materialQuote,
        )
    }

    /**
     * Evaluate the combined L$ fee of all remaining unconfirmed textures plus the material asset
     * against [LindenSpendGuardrails].
     */
    fun evaluateSpendGuardrails(
        session: PbrPackUploadSession,
        ledger: List<PaymentNotice>,
        config: LindenSpendGuardrailConfig,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): SpendGuardrailEvaluation = LindenSpendGuardrailEvaluator.evaluate(
        amount = session.totalRemainingFeeLinden,
        targetId = PaymentTarget.ASSET_UPLOAD_TARGET_ID,
        targetName = session.packName,
        ledger = ledger,
        config = config,
        checkDuplicate = false,
        nowMs = nowMs,
        zoneId = zoneId,
    )

    /**
     * Execute a quoted PBR pack upload.
     *
     * Enforces [LindenSpendGuardrails] hard blocks before transmitting any bytes. Retains every
     * confirmed server texture UUID in the returned [PbrPackUploadSession] even when a subsequent
     * texture or material upload fails, so retrying never re-charges L$ for completed textures.
     */
    suspend fun executeUpload(
        session: PbrPackUploadSession,
        transport: PbrPackUploadTransport,
        ledger: List<PaymentNotice> = emptyList(),
        guardrailConfig: LindenSpendGuardrailConfig = LindenSpendGuardrailConfig(),
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = AssetUploadLogic.nextOwnerPermissionsMask(
            modify = true,
            copy = true,
            transfer = false,
        ),
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): PbrPackUploadResult {
        val guardrailEval = evaluateSpendGuardrails(
            session = session,
            ledger = ledger,
            config = guardrailConfig,
            nowMs = nowMs,
            zoneId = zoneId,
        )
        if (guardrailEval.isHardBlocked) {
            return PbrPackUploadResult.BlockedByGuardrails(
                session = session,
                evaluation = guardrailEval,
            )
        }

        val confirmed = LinkedHashMap<PbrPackMapSlot, UUID>(session.confirmedTextureIds)
        val remainingQuotedMaps = LinkedHashMap<PbrPackMapSlot, AssetUploadQuote>(session.quotedMaps)

        for (slot in PbrPackMapSlot.entries) {
            if (slot in confirmed) continue
            val quote = remainingQuotedMaps[slot]
                ?: return PbrPackUploadResult.Failed(
                    session = session.copy(confirmedTextureIds = confirmed, quotedMaps = remainingQuotedMaps),
                    failedStage = slot.label,
                    error = IllegalStateException("Missing server fee quote for ${slot.label}"),
                )
            val payload = session.encodedMapsJ2c[slot]
                ?: return PbrPackUploadResult.Failed(
                    session = session.copy(confirmedTextureIds = confirmed, quotedMaps = remainingQuotedMaps),
                    failedStage = slot.label,
                    error = IllegalStateException("Missing encoded J2C payload for ${slot.label}"),
                )
            try {
                val uploaded = transport.confirmTextureUpload(quote = quote, j2cBytes = payload)
                confirmed[slot] = uploaded.assetId
                val _ = remainingQuotedMaps.remove(slot)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                return PbrPackUploadResult.Failed(
                    session = session.copy(
                        confirmedTextureIds = confirmed,
                        quotedMaps = remainingQuotedMaps,
                    ).invalidateQuotes(),
                    failedStage = slot.label,
                    error = err,
                )
            }
        }

        val sessionWithTextures = session.copy(
            confirmedTextureIds = confirmed,
            quotedMaps = remainingQuotedMaps,
        )
        val finalMaterial = sessionWithTextures.buildFinalGltfMaterial()
            ?: return PbrPackUploadResult.Failed(
                session = sessionWithTextures.invalidateQuotes(),
                failedStage = "Material",
                error = IllegalStateException("Incomplete confirmed PBR texture set"),
            )
        val materialQuote = sessionWithTextures.quotedMaterial
            ?: return PbrPackUploadResult.Failed(
                session = sessionWithTextures.invalidateQuotes(),
                failedStage = "Material",
                error = IllegalStateException("Missing server fee quote for Material"),
            )

        val gltfBytes = finalMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
        val materialResult = try {
            transport.uploadMaterialAsset(
                name = sessionWithTextures.packName.take(63),
                gltfJsonBytes = gltfBytes,
                description = description.take(127),
                targetFolderId = targetFolderId,
                nextOwnerMask = nextOwnerMask,
                quote = materialQuote,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            return PbrPackUploadResult.Failed(
                session = sessionWithTextures.invalidateQuotes(),
                failedStage = "Material",
                error = err,
            )
        }

        var appliedFaces = 0
        if (sessionWithTextures.applyToPreviewedFacesAfterUpload) {
            for (target in sessionWithTextures.faceTargets) {
                val applied = try {
                    transport.commitFaceMaterialEdit(
                        objectId = target.objectId,
                        side = target.side,
                        material = finalMaterial,
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    false
                }
                if (applied) appliedFaces++
            }
        }

        return PbrPackUploadResult.Success(
            session = sessionWithTextures.invalidateQuotes(),
            materialResult = materialResult,
            finalMaterial = finalMaterial,
            appliedFaceCount = appliedFaces,
        )
    }
}
