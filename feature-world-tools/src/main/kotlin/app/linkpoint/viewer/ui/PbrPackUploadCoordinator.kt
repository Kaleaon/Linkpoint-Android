package app.linkpoint.viewer.ui

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.ZoneId
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Individual texture maps included in an on-device synthesized PBR material pack. */
enum class PbrPackMapSlot(
    val suffix: String,
    @param:StringRes val labelRes: Int,
) {
    BASE_COLOR(suffix = "BaseColor", labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_base_color", "Base Color")),
    NORMAL(suffix = "Normal", labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_normal", "Normal")),
    ORM(suffix = "ORM", labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_occlusion", "Occlusion")),
}

/** Upload stage within a multi-asset PBR material pack upload. */
enum class PbrPackUploadStage(
    @param:StringRes val labelRes: Int,
) {
    BASE_COLOR(labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_base_color", "Base Color")),
    NORMAL(labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_normal", "Normal")),
    ORM(labelRes = ViewerResourceBridge.stringResByName("upload_pbr_channel_occlusion", "Occlusion")),
    MATERIAL(labelRes = ViewerResourceBridge.stringResByName("upload_pbr_stage_material", "Material")),
    ;

    companion object {
        fun fromSlot(slot: PbrPackMapSlot): PbrPackUploadStage = when (slot) {
            PbrPackMapSlot.BASE_COLOR -> BASE_COLOR
            PbrPackMapSlot.NORMAL -> NORMAL
            PbrPackMapSlot.ORM -> ORM
        }
    }
}

/**
 * Typed failure reason for a PBR material pack upload stage.
 * Keeps underlying [Throwable] instances for logging only and out of user-facing strings.
 */
sealed interface PbrPackUploadFailureReason {
    @get:StringRes
    val messageRes: Int

    data object MissingTextureQuote : PbrPackUploadFailureReason {
        override val messageRes: Int = FeatureWorldToolsR.string.upload_pbr_error_missing_texture_quote
    }

    data object MissingTexturePayload : PbrPackUploadFailureReason {
        override val messageRes: Int = FeatureWorldToolsR.string.upload_pbr_error_missing_texture_payload
    }

    data object IncompleteTextureSet : PbrPackUploadFailureReason {
        override val messageRes: Int = FeatureWorldToolsR.string.upload_pbr_error_incomplete_texture_set
    }

    data object MissingMaterialQuote : PbrPackUploadFailureReason {
        override val messageRes: Int = FeatureWorldToolsR.string.upload_pbr_error_missing_material_quote
    }

    data class TransportError(
        val cause: Throwable,
    ) : PbrPackUploadFailureReason {
        override val messageRes: Int = FeatureWorldToolsR.string.upload_pbr_error_transport_failed
    }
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

    /** True when every remaining unconfirmed texture slot still holds encoded J2C payload bytes. */
    val hasAllRemainingPayloads: Boolean
        get() = remainingTextureSlots.all { slot -> encodedMapsJ2c[slot]?.isNotEmpty() == true }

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
        /**
         * Flip bottom-up RGBA8 (`v = 0` at row 0) to top-down row order for [J2kEncoder.encode],
         * writing into [dst] so callers encoding multiple equal-sized maps can reuse one scratch
         * buffer instead of allocating separate full-frame copies per map.
         */
        internal fun flipRgbaBottomUpToTopDown(
            rgba: ByteArray,
            width: Int,
            height: Int,
            dst: ByteArray = ByteArray(height * width * 4),
        ): ByteArray {
            val rowBytes = width * 4
            val expectedBytes = height * rowBytes
            require(dst.size >= expectedBytes) {
                "Destination scratch buffer (${dst.size} B) is smaller than required $expectedBytes B"
            }
            for (y in 0 until height) {
                val srcOffset = (height - 1 - y) * rowBytes
                val dstOffset = y * rowBytes
                System.arraycopy(rgba, srcOffset, dst, dstOffset, rowBytes)
            }
            return dst
        }

        /** Encode three synthesized RGBA8 maps to JPEG2000 (`.j2c`) on a background thread. */
        fun fromSynthesizedMaps(
            packName: String,
            maps: SynthesizedPbrMaps,
            localMaterialId: UUID? = null,
            faceTargets: List<PbrPackFaceTarget> = emptyList(),
            maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
            encodeJ2c: (width: Int, height: Int, pixels: ByteArray, options: J2kEncodeOptions) -> ByteArray =
                { width, height, pixels, options ->
                    J2kEncoder.encode(
                        width = width,
                        height = height,
                        components = 4,
                        pixels = pixels,
                        options = options,
                    ).bytes
                },
        ): PbrPackUploadSession {
            val opts = J2kEncodeOptions(
                maxDimension = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION),
                resizeToPowerOfTwo = true,
            )
            val sharedFlipScratch = ByteArray(maps.size * maps.size * 4)
            val baseJ2c = encodeJ2c(
                maps.size,
                maps.size,
                flipRgbaBottomUpToTopDown(maps.baseColorRgbaBottomUp, maps.size, maps.size, sharedFlipScratch),
                opts,
            )
            val normalJ2c = encodeJ2c(
                maps.size,
                maps.size,
                flipRgbaBottomUpToTopDown(maps.normalRgbaBottomUp, maps.size, maps.size, sharedFlipScratch),
                opts,
            )
            val ormJ2c = encodeJ2c(
                maps.size,
                maps.size,
                flipRgbaBottomUpToTopDown(maps.ormRgbaBottomUp, maps.size, maps.size, sharedFlipScratch),
                opts,
            )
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

    /**
     * Reconcile inventory folders and L$ balance once after pack uploads settle.
     * Default no-op preserves source compatibility for test doubles.
     */
    suspend fun reconcileAfterUploads(touchedFolderIds: Set<UUID>) {}

    /**
     * Commit [material] across multiple previewed prim face targets in one batched request.
     * Default loop fallback preserves source compatibility for test doubles implementing only
     * [commitFaceMaterialEdit].
     */
    suspend fun commitFaceMaterialBatch(
        targets: List<PbrPackFaceTarget>,
        material: GltfMaterial,
    ): Int {
        var appliedFaces = 0
        for (target in targets) {
            val applied = try {
                commitFaceMaterialEdit(
                    objectId = target.objectId,
                    side = target.side,
                    material = material,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
            if (applied) appliedFaces++
        }
        return appliedFaces
    }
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
        val result = session.confirmAssetUpload(
            quote = quote,
            payload = j2cBytes,
            syncFolder = false,
            refreshBalanceAfter = false,
        )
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
    ): UploadedAssetResult {
        val result = session.confirmAssetUpload(
            quote = quote,
            payload = gltfJsonBytes,
            syncFolder = false,
            refreshBalanceAfter = false,
        )
        return UploadedAssetResult(
            assetId = result.assetId,
            inventoryItemId = result.inventoryItemId,
            folderId = result.folderId,
        )
    }

    override suspend fun commitFaceMaterialEdit(
        objectId: UUID,
        side: Int,
        material: GltfMaterial,
    ): Boolean = session.commitFaceMaterialEdit(objectId = objectId, side = side, material = material)

    override suspend fun reconcileAfterUploads(touchedFolderIds: Set<UUID>) {
        val foldersToSync = touchedFolderIds.filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
        if (foldersToSync.isNotEmpty()) {
            try {
                session.fetchInventoryFolders(foldersToSync)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep optimistic inventory entries if follow-up folder sync transiently fails.
            }
        }
        try {
            session.refreshBalance()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Do not fail a completed upload if follow-up balance refresh transiently fails.
        }
    }

    override suspend fun commitFaceMaterialBatch(
        targets: List<PbrPackFaceTarget>,
        material: GltfMaterial,
    ): Int = session.commitFacesMaterialEditBatch(
        targets = targets.map { it.objectId to it.side },
        material = material,
    )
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
        val failedStage: PbrPackUploadStage,
        val reason: PbrPackUploadFailureReason,
        val cause: Throwable? = (reason as? PbrPackUploadFailureReason.TransportError)?.cause,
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

    private data class PendingTextureUpload(
        val slot: PbrPackMapSlot,
        val quote: AssetUploadQuote,
        val payload: ByteArray,
    )

    private sealed interface TextureUploadOutcome {
        data class Succeeded(val result: UploadedAssetResult) : TextureUploadOutcome
        data class Failed(val error: Exception) : TextureUploadOutcome
    }

    /**
     * Request server quotes upfront for all unconfirmed texture maps plus the `AT_MATERIAL` asset
     * with bounded concurrency via [Semaphore], preserving canonical [PbrPackMapSlot.entries] order.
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
        maxConcurrency: Int = BULK_UPLOAD_CONCURRENCY_STANDARD,
    ): PbrPackUploadSession {
        val cleanName = packName.trim().ifBlank { "PBR Material" }.take(52)
        val cleanDesc = description.take(127)
        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        val remainingSlots = session.remainingTextureSlots
        val (quotedMaps, materialQuote) = coroutineScope {
            val textureDeferreds = remainingSlots.map { slot ->
                val mapName = "${cleanName}_${slot.suffix}".take(63)
                slot to async {
                    semaphore.withPermit {
                        transport.requestTextureUploadQuote(
                            name = mapName,
                            description = cleanDesc,
                            targetFolderId = targetFolderId,
                            nextOwnerMask = nextOwnerMask,
                        )
                    }
                }
            }
            val materialDeferred = async {
                semaphore.withPermit {
                    transport.requestMaterialUploadQuote(
                        name = cleanName.take(63),
                        description = cleanDesc,
                        targetFolderId = targetFolderId,
                        nextOwnerMask = nextOwnerMask,
                    )
                }
            }
            val orderedMaps = LinkedHashMap<PbrPackMapSlot, AssetUploadQuote>(remainingSlots.size)
            for ((slot, deferred) in textureDeferreds) {
                orderedMaps[slot] = deferred.await()
            }
            orderedMaps to materialDeferred.await()
        }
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
        maxConcurrency: Int = BULK_UPLOAD_CONCURRENCY_STANDARD,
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
        val pendingUploads = ArrayList<PendingTextureUpload>(PbrPackMapSlot.entries.size)

        // Pre-validate every unconfirmed texture slot before starting any network upload.
        for (slot in PbrPackMapSlot.entries) {
            if (slot in confirmed) continue
            val stage = PbrPackUploadStage.fromSlot(slot)
            val quote = remainingQuotedMaps[slot]
                ?: return PbrPackUploadResult.Failed(
                    session = session.copy(confirmedTextureIds = confirmed, quotedMaps = remainingQuotedMaps),
                    failedStage = stage,
                    reason = PbrPackUploadFailureReason.MissingTextureQuote,
                )
            val payload = session.encodedMapsJ2c[slot]?.takeIf { it.isNotEmpty() }
                ?: return PbrPackUploadResult.Failed(
                    session = session.copy(confirmedTextureIds = confirmed, quotedMaps = remainingQuotedMaps),
                    failedStage = stage,
                    reason = PbrPackUploadFailureReason.MissingTexturePayload,
                )
            val _ = pendingUploads.add(PendingTextureUpload(slot = slot, quote = quote, payload = payload))
        }

        val touchedFolderIds = LinkedHashSet<UUID>()
        var anyUploadSucceeded = false
        suspend fun reconcileIfNeeded() {
            if (!anyUploadSucceeded) return
            try {
                transport.reconcileAfterUploads(touchedFolderIds)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Never fail an upload attempt when post-upload inventory/balance reconciliation fails.
            }
        }

        if (pendingUploads.isNotEmpty()) {
            val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
            val outcomes = supervisorScope {
                val deferreds = pendingUploads.map { pending ->
                    pending.slot to async {
                        semaphore.withPermit {
                            try {
                                val uploaded = transport.confirmTextureUpload(
                                    quote = pending.quote,
                                    j2cBytes = pending.payload,
                                )
                                TextureUploadOutcome.Succeeded(uploaded)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (err: Exception) {
                                TextureUploadOutcome.Failed(err)
                            }
                        }
                    }
                }
                deferreds.map { (slot, deferred) -> slot to deferred.await() }
            }

            var firstFailure: Pair<PbrPackMapSlot, Exception>? = null
            for ((slot, outcome) in outcomes) {
                when (outcome) {
                    is TextureUploadOutcome.Succeeded -> {
                        confirmed[slot] = outcome.result.assetId
                        val _ = remainingQuotedMaps.remove(slot)
                        anyUploadSucceeded = true
                        if (outcome.result.folderId != Messages.NULL_UUID) {
                            val _ = touchedFolderIds.add(outcome.result.folderId)
                        }
                    }

                    is TextureUploadOutcome.Failed -> {
                        if (firstFailure == null) {
                            firstFailure = slot to outcome.error
                        }
                    }
                }
            }

            if (firstFailure != null) {
                reconcileIfNeeded()
                return PbrPackUploadResult.Failed(
                    session = session.copy(
                        confirmedTextureIds = confirmed,
                        quotedMaps = remainingQuotedMaps,
                    ).invalidateQuotes(),
                    failedStage = PbrPackUploadStage.fromSlot(firstFailure.first),
                    reason = PbrPackUploadFailureReason.TransportError(firstFailure.second),
                )
            }
        }

        val sessionWithTextures = session.copy(
            confirmedTextureIds = confirmed,
            quotedMaps = remainingQuotedMaps,
        )
        val finalMaterial = sessionWithTextures.buildFinalGltfMaterial()
            ?: run {
                reconcileIfNeeded()
                return PbrPackUploadResult.Failed(
                    session = sessionWithTextures.invalidateQuotes(),
                    failedStage = PbrPackUploadStage.MATERIAL,
                    reason = PbrPackUploadFailureReason.IncompleteTextureSet,
                )
            }
        val materialQuote = sessionWithTextures.quotedMaterial
            ?: run {
                reconcileIfNeeded()
                return PbrPackUploadResult.Failed(
                    session = sessionWithTextures.invalidateQuotes(),
                    failedStage = PbrPackUploadStage.MATERIAL,
                    reason = PbrPackUploadFailureReason.MissingMaterialQuote,
                )
            }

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
            reconcileIfNeeded()
            return PbrPackUploadResult.Failed(
                session = sessionWithTextures.invalidateQuotes(),
                failedStage = PbrPackUploadStage.MATERIAL,
                reason = PbrPackUploadFailureReason.TransportError(err),
            )
        }
        anyUploadSucceeded = true
        if (materialResult.folderId != Messages.NULL_UUID) {
            val _ = touchedFolderIds.add(materialResult.folderId)
        }
        reconcileIfNeeded()

        val appliedFaces = if (
            sessionWithTextures.applyToPreviewedFacesAfterUpload &&
            sessionWithTextures.faceTargets.isNotEmpty()
        ) {
            try {
                transport.commitFaceMaterialBatch(
                    targets = sessionWithTextures.faceTargets,
                    material = finalMaterial,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }

        return PbrPackUploadResult.Success(
            session = sessionWithTextures.invalidateQuotes(),
            materialResult = materialResult,
            finalMaterial = finalMaterial,
            appliedFaceCount = appliedFaces,
        )
    }

    /** Encodes a registered local PBR material entry into a staged [PbrPackUploadSession]. */
    fun stageLocalPbrMaterial(
        host: ViewerHost,
        localMaterialId: UUID,
        encodeJ2c: (width: Int, height: Int, pixels: ByteArray, options: J2kEncodeOptions) -> ByteArray =
            { width, height, pixels, options ->
                J2kEncoder.encode(
                    width = width,
                    height = height,
                    components = 4,
                    pixels = pixels,
                    options = options,
                ).bytes
            },
    ): PbrPackUploadSession? {
        val pbrEntry = host.session.localTextures.getPbrMaterial(localMaterialId) ?: return null
        val baseTex = host.session.localTextures.get(pbrEntry.baseColorTextureId) ?: return null
        val normalTex = host.session.localTextures.get(pbrEntry.normalTextureId) ?: return null
        val ormTex = host.session.localTextures.get(pbrEntry.ormTextureId) ?: return null
        val opts = J2kEncodeOptions(
            maxDimension = host.session.localTextures.maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION),
            resizeToPowerOfTwo = true,
        )

        var sharedFlipScratch: ByteArray? = null
        fun encodeLocalTex(tex: LocalTextureEntry): ByteArray {
            val raw = tex.textureData.levels.first()
            val topDown = if (tex.textureData.isTopDown) {
                raw
            } else {
                val requiredBytes = tex.textureData.width * tex.textureData.height * 4
                val scratch = sharedFlipScratch?.takeIf { it.size == requiredBytes }
                    ?: ByteArray(requiredBytes).also { sharedFlipScratch = it }
                PbrPackUploadSession.flipRgbaBottomUpToTopDown(
                    rgba = raw,
                    width = tex.textureData.width,
                    height = tex.textureData.height,
                    dst = scratch,
                )
            }
            return encodeJ2c(
                tex.textureData.width,
                tex.textureData.height,
                topDown,
                opts,
            )
        }

        val targets = host.session.localTextures.activePbrBindings.value
            .filter { it.localMaterialId == pbrEntry.id }
            .mapNotNull { binding ->
                host.session.scene.get(binding.localId)?.fullId?.let { fullId ->
                    PbrPackFaceTarget(objectId = fullId, side = binding.faceIndex)
                }
            }
        return PbrPackUploadSession(
            packName = pbrEntry.displayName.take(52),
            localMaterialId = pbrEntry.id,
            params = pbrEntry.params,
            encodedMapsJ2c = mapOf(
                PbrPackMapSlot.BASE_COLOR to encodeLocalTex(baseTex),
                PbrPackMapSlot.NORMAL to encodeLocalTex(normalTex),
                PbrPackMapSlot.ORM to encodeLocalTex(ormTex),
            ),
            faceTargets = targets,
            applyToPreviewedFacesAfterUpload = targets.isNotEmpty(),
        )
    }

    suspend fun quotePackForUi(
        host: ViewerHost,
        session: PbrPackUploadSession,
        packName: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int,
        ctx: Context,
    ): Triple<PbrPackUploadSession, AssetUploadQuote, String> {
        val quotedPack = quoteRemainingAssets(
            session = session,
            transport = ViewerSessionPbrPackUploadTransport(host.session),
            packName = packName,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
            maxConcurrency = bulkUploadConcurrencyForTier(host.deviceTierState.value),
        )
        val materialQuote = requireNotNull(quotedPack.quotedMaterial)
        val combinedQuote = materialQuote.copy(
            name = quotedPack.packName,
            uploadPrice = quotedPack.totalRemainingFeeLinden,
        )
        val notice = ctx.resources.getQuantityString(
            FeatureWorldToolsR.plurals.upload_pbr_pack_quoted_notice,
            quotedPack.remainingUploadCount,
            quotedPack.remainingUploadCount,
            AssetUploadLogic.formatLindenOrPlaceholder(quotedPack.totalRemainingFeeLinden),
            quotedPack.packName,
        )
        return Triple(quotedPack, combinedQuote, notice)
    }

    data class PbrPackUploadUiOutcome(
        val nextSession: PbrPackUploadSession?,
        val receipt: UploadedAssetReceipt? = null,
        val statusNotice: String? = null,
        val uploadError: String? = null,
    )

    internal suspend fun executePackUploadForUi(
        host: ViewerHost,
        packSession: PbrPackUploadSession,
        ledger: List<PaymentNotice>,
        guardrailConfig: LindenSpendGuardrailConfig,
        description: String,
        targetFolderId: UUID?,
        targetFolderName: String,
        nextOwnerMask: Int,
        ctx: Context,
    ): PbrPackUploadUiOutcome = when (
        val outcome = executeUpload(
            session = packSession,
            transport = ViewerSessionPbrPackUploadTransport(host.session),
            ledger = ledger,
            guardrailConfig = guardrailConfig,
            description = description,
            targetFolderId = targetFolderId,
            nextOwnerMask = nextOwnerMask,
            maxConcurrency = bulkUploadConcurrencyForTier(host.deviceTierState.value),
        )
    ) {
        is PbrPackUploadResult.Success -> {
            outcome.session.localMaterialId?.let { localMatId ->
                val _ = host.completeLocalPbrMaterialPromotion(
                    localMaterialId = localMatId,
                    serverMaterialAssetId = outcome.materialResult.assetId,
                )
            }
            val folderLabel = host.session.inventory.value.folders[outcome.materialResult.folderId]?.name ?: targetFolderName
            val notice = if (outcome.appliedFaceCount > 0) {
                ctx.resources.getQuantityString(
                    FeatureWorldToolsR.plurals.upload_pbr_pack_uploaded_applied_notice,
                    outcome.appliedFaceCount,
                    outcome.session.packName,
                    outcome.appliedFaceCount,
                )
            } else {
                ctx.getString(FeatureWorldToolsR.string.upload_pbr_pack_uploaded_notice, outcome.session.packName, folderLabel)
            }
            PbrPackUploadUiOutcome(
                nextSession = null,
                receipt = UploadedAssetReceipt(
                    kind = UploadAssetKind.MATERIAL,
                    name = outcome.session.packName,
                    assetId = outcome.materialResult.assetId,
                    convertedFromCollada = false,
                ),
                statusNotice = notice,
            )
        }

        is PbrPackUploadResult.BlockedByGuardrails -> PbrPackUploadUiOutcome(
            nextSession = outcome.session,
            uploadError = ctx.getString(
                FeatureWorldToolsR.string.upload_pbr_guardrail_blocked,
                AssetUploadLogic.formatLindenOrPlaceholder(outcome.session.totalRemainingFeeLinden),
            ),
        )

        is PbrPackUploadResult.Failed -> {
            outcome.cause?.let { err ->
                Log.w(TAG, "PBR pack upload failed at stage=${outcome.failedStage.name}", err)
            }
            PbrPackUploadUiOutcome(
                nextSession = outcome.session,
                uploadError = formatUploadFailureForUi(
                    ctx = ctx,
                    stage = outcome.failedStage,
                    reason = outcome.reason,
                ),
            )
        }
    }

    internal fun formatUploadFailureForUi(
        ctx: Context,
        stage: PbrPackUploadStage,
        reason: PbrPackUploadFailureReason,
    ): String = ctx.getString(
        FeatureWorldToolsR.string.upload_pbr_pack_partial_retry,
        ctx.getString(stage.labelRes),
        ctx.getString(reason.messageRes),
    )

    private const val TAG: String = "PbrPackUploadCoordinator"

    fun launchConfirmedPackUpload(
        scope: CoroutineScope,
        host: ViewerHost,
        packSession: PbrPackUploadSession,
        combinedQuote: AssetUploadQuote,
        ledger: List<PaymentNotice>,
        guardrailConfig: LindenSpendGuardrailConfig,
        description: String,
        targetFolderId: UUID?,
        targetFolderName: String,
        nextOwnerMask: Int,
        ctx: Context,
        onStart: () -> Unit,
        onComplete: (PbrPackUploadUiOutcome) -> Unit,
        onFinally: () -> Unit,
    ) {
        onStart()
        host.reportAssetUploadQuoteState(UploadQuoteState.Uploading(combinedQuote))
        scope.launch {
            try {
                onComplete(
                    executePackUploadForUi(
                        host = host,
                        packSession = packSession,
                        ledger = ledger,
                        guardrailConfig = guardrailConfig,
                        description = description,
                        targetFolderId = targetFolderId,
                        targetFolderName = targetFolderName,
                        nextOwnerMask = nextOwnerMask,
                        ctx = ctx,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                onFinally()
                host.reportAssetUploadQuoteState(UploadQuoteState.Idle)
            }
        }
    }
}

@Composable
fun PbrScannerDialogHost(
    visible: Boolean,
    maxDimension: Int,
    onDismiss: () -> Unit,
    onPbrCaptured: (SynthesizedPbrMaps, String) -> Unit,
    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
) {
    if (!visible) return
    FeatureWorldToolsHostBridge.modals.CameraTextureCaptureDialog(
        mode = CameraCaptureMode.PBR_MATERIAL,
        maxDimension = maxDimension,
        memoryTrimEvents = memoryTrimEvents,
        onDismiss = onDismiss,
        onCaptured = { bmp, _ ->
            if (!bmp.isRecycled) bmp.recycle()
            onDismiss()
        },
        onPbrCaptured = { maps, capturedName ->
            onDismiss()
            val label = capturedName.substringBeforeLast('.').ifBlank {
                "pbr_scan_${System.currentTimeMillis() / 1000L}"
            }
            onPbrCaptured(maps, label)
        },
    )
}

@Composable
fun PbrMaterialFilePickerRow(
    fileName: String,
    kindLabel: String,
    onScanPbrMaterial: () -> Unit,
    onPickDocument: () -> Unit,
) {
    AdaptiveCardActionBar(
        actions = listOf(
            AdaptiveCardButtonAction(
                label = stringResource(FeatureWorldToolsR.string.upload_pbr_scan_button),
                onClick = onScanPbrMaterial,
                icon = LinkpointIcons.Media.CameraSnapshot,
                testTag = "upload_scan_pbr_btn",
            ),
            AdaptiveCardButtonAction(
                label = if (fileName.isBlank()) {
                    stringResource(FeatureWorldToolsR.string.upload_choose_file, kindLabel)
                } else {
                    stringResource(FeatureWorldToolsR.string.upload_selected_file, fileName)
                },
                onClick = onPickDocument,
                variant = ThemedButtonVariant.OUTLINED,
                icon = LinkpointIcons.Inventory.FolderOpen,
                testTag = "upload_pick_file_btn",
            ),
        ),
        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    )
}

@Composable
fun PbrPackUploadSummaryCard(
    pack: PbrPackUploadSession,
    onToggleApplyAfterUpload: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_pbr_pack_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.upload_pbr_pack_card_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
            )
            for (slot in PbrPackMapSlot.entries) {
                val confirmedId = pack.confirmedTextureIds[slot]
                val bytesSize = pack.encodedMapsJ2c[slot]?.size ?: 0
                val mapLabel = stringResource(slot.labelRes)
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.65f,
                    valueWeight = 0.35f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = "$mapLabel · ${AssetUploadLogic.formatByteSize(bytesSize)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurface,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = if (confirmedId != null) {
                                stringResource(FeatureWorldToolsR.string.upload_pbr_map_confirmed)
                            } else {
                                stringResource(FeatureWorldToolsR.string.upload_pbr_map_pending)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (confirmedId != null) lp.ok else contentCs.onSurfaceVariant,
                            modifier = valueModifier,
                        )
                    },
                )
            }
            if (pack.faceTargets.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val applyAfterLabel = stringResource(FeatureWorldToolsR.string.upload_pbr_apply_after_upload)
                    Text(
                        text = applyAfterLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedSwitch(
                        checked = pack.applyToPreviewedFacesAfterUpload,
                        onCheckedChange = onToggleApplyAfterUpload,
                        modifier = Modifier
                            .testTag("upload_pbr_apply_after_switch")
                            .semantics { contentDescription = applyAfterLabel },
                    )
                }
            }
        }
    }
}
