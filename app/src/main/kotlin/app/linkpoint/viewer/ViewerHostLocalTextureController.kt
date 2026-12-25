package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalPbrFacePromotion
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureData
import app.linkpoint.viewer.ui.AndroidLocalTexturePngCodec
import java.io.File
import java.util.UUID

/**
 * Cohesive domain controller for studio and session Local Textures & Local PBR Materials,
 * delegated from [ViewerHost] to keep [ViewerHost] under its file-size ceiling.
 */
internal class ViewerHostLocalTextureController(
    private val host: ViewerHost,
) {
    /** Synchronize [ViewerHost.studioLocalAssetStore] budget limits with [tier] and active memory profile. */
    fun syncStudioLocalAssetStoreBudget(tier: DeviceTier) {
        val localBudget = LocalTextureRegistry.budgetForTier(tier)
        val trimResult = host.studioLocalAssetStore.updateBudget(
            maxDimension = localBudget.maxDimension,
            maxEntries = localBudget.maxEntries,
            maxTotalBytes = minOf(localBudget.maxTotalBytes, host.memoryBudgetProfile.localTextureCacheBytes),
            maxDiskEntries = localBudget.maxDiskEntries,
            maxDiskBytes = localBudget.maxDiskBytes,
        )
        if (trimResult.evictedTextureIds.isNotEmpty()) {
            evictLocalTextureIds(trimResult.evictedTextureIds)
        }
    }

    /**
     * Handle automatic disk eviction of persisted studio local textures by restoring any bound
     * prim faces / BoM channels in [ViewerSession] and evicting GPU/pool allocations.
     */
    fun handleStudioLocalTexturesDiskEvicted(evictedIds: Collection<UUID>) {
        if (evictedIds.isEmpty()) return
        host.session.handleStudioLocalTexturesEvicted(evictedIds)
        evictLocalTextureIds(evictedIds)
    }

    /** Resolve decoded RGBA8 mip-chain [TextureData] for a synthetic local texture UUID. */
    fun resolveLocalTextureData(localTextureId: UUID): TextureData? {
        if (LocalTextureRegistry.isLocalTextureId(localTextureId)) {
            host.studioLocalAssetStore.ensureLoaded()
        }
        return host.studioLocalAssetStore.resolveTextureData(localTextureId)
            ?: host.session.localTextures.resolveTextureData(localTextureId)
    }

    /** Look up local texture metadata from the active studio store or session registry. */
    fun resolveLocalTextureEntry(localTextureId: UUID): LocalTextureEntry? {
        if (LocalTextureRegistry.isLocalTextureId(localTextureId)) {
            host.studioLocalAssetStore.ensureLoaded()
        }
        return host.studioLocalAssetStore.get(localTextureId)
            ?: host.session.localTextures.get(localTextureId)
    }

    /** Read persisted PNG bytes directly from disk without re-encoding, falling back to session RAM. */
    fun readLocalTexturePngBytes(localTextureId: UUID): ByteArray? {
        if (LocalTextureRegistry.isLocalTextureId(localTextureId)) {
            host.studioLocalAssetStore.ensureLoaded()
        }
        return host.studioLocalAssetStore.readPngBytes(localTextureId)
            ?: host.session.localTextures.readPngBytes(localTextureId)
    }

    /**
     * Route an active studio or session Local Texture into Upload Studio (`AssetUploadScreen`)
     * pre-filled for two-step L$ fee quoting and confirmed grid upload.
     */
    fun promoteLocalTextureToUpload(localTextureId: UUID): Boolean {
        val entry = resolveLocalTextureEntry(localTextureId) ?: return false
        host.cleanupStagedPendingUpload(host.pendingInboundUpload.value)
        host.pendingInboundUpload.value = PendingInboundUpload.LocalTexturePromotion(
            localTextureId = entry.id,
            displayName = entry.displayName,
        )
        host.requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        return true
    }

    /**
     * Complete promotion of [localTextureId] after Upload Studio receives a confirmed [serverAssetId],
     * replacing all bound prim face overrides with [serverAssetId] and evicting the synthetic GPU texture.
     */
    fun completeLocalTexturePromotion(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): PromotionDispatchStatus {
        val dispatch = host.session.promoteLocalTextureToServerAsset(localTextureId, serverAssetId)
        evictLocalTextureIds(listOf(localTextureId))
        return dispatch
    }

    /**
     * Route an active session Local PBR Material pack into Upload Studio (`AssetUploadScreen`)
     * pre-filled for upfront multi-asset quoting and confirmed grid upload.
     */
    fun promoteLocalPbrMaterialToUpload(localMaterialId: UUID): Boolean {
        val entry = host.session.localTextures.getPbrMaterial(localMaterialId) ?: return false
        host.cleanupStagedPendingUpload(host.pendingInboundUpload.value)
        host.pendingInboundUpload.value = PendingInboundUpload.LocalPbrMaterialPromotion(
            localMaterialId = entry.id,
            displayName = entry.displayName,
        )
        host.requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        return true
    }

    /**
     * Complete promotion of a Local PBR Material pack after Upload Studio receives a confirmed
     * [serverMaterialAssetId], evicting the synthetic component GPU textures and returning the
     * previously bound prim faces.
     */
    fun completeLocalPbrMaterialPromotion(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): List<LocalPbrFacePromotion> {
        val (removedTexIds, promotions) = host.session.promoteLocalPbrMaterialToServerAsset(
            localMaterialId = localMaterialId,
            serverMaterialAssetId = serverMaterialAssetId,
        )
        evictLocalTextureIds(removedTexIds)
        return promotions
    }

    /** Remove a session Local PBR Material, restore affected prim faces locally, and evict its GPU textures. */
    fun removeLocalPbrMaterial(localMaterialId: UUID) {
        val removedTexIds = host.session.removeLocalPbrMaterial(localMaterialId)
        evictLocalTextureIds(removedTexIds)
    }

    /** Remove a Local Texture, restore affected prim faces locally, and evict its GPU allocation. */
    fun removeLocalTexture(localTextureId: UUID) {
        host.session.removeLocalTexture(localTextureId)
        evictLocalTextureIds(listOf(localTextureId))
    }

    /**
     * Update an existing synthetic Local Texture's pixel data and mip chain in place, then evict
     * only the updated synthetic UUID (plus any budget-evicted entries) from the shared texture
     * pool and active GPU renderer so bound prim faces and BoM channels hot-reload live without
     * minting a new synthetic UUID.
     */
    fun hotReloadLocalTexture(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
    ): LocalTextureEntry? {
        val result = host.session.localTextures.updatePixels(
            localTextureId = localTextureId,
            width = width,
            height = height,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = hasAlpha,
            pngBytes = pngBytes,
        ) ?: return null
        val (updated, evicted) = result
        val toEvict = if (evicted.isEmpty()) {
            listOf(updated.id)
        } else {
            ArrayList<UUID>(evicted.size + 1).apply {
                val _ = add(updated.id)
                val _ = addAll(evicted)
            }
        }
        evictLocalTextureIds(toEvict)
        if (host.session.localTextures.bomBindingsForTexture(updated.id).isNotEmpty()) {
            host.session.scene.notifyAppearanceRevision()
        }
        return updated
    }

    /**
     * Bind a client-only Local Texture preview to one of the user's own Bakes on Mesh channels
     * without mutating server-baked UUIDs or sending simulator packets.
     */
    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = host.session.applyLocalBomOverride(bakedSlot, localTextureId)

    /** Clear a client-only Bakes on Mesh preview override on [bakedSlot]. */
    fun clearLocalBomOverride(bakedSlot: Int): Boolean = host.session.clearLocalBomOverride(bakedSlot)

    /** Evict specific synthetic Local Texture UUIDs from both the shared pool and active GPU renderer. */
    fun evictLocalTextureIds(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        for (id in ids) {
            host.textures.evictLocalPrepared(id)
            val _ = host.sharedRenderPool.removeTexture(id)
        }
        val _ = host.activeRenderEngineRegistry.dispatchEvictTextures(ids)
    }

    /**
     * Clear only transient online face and BoM bindings and GPU allocations on logout or region
     * change, preserving persisted [ViewerHost.studioLocalAssetStore] PNG files and metadata on
     * disk.
     */
    fun clearSessionLocalTextureBindings() {
        val boundIds = host.session.clearLocalTextureBindings()
        host.textures.evictAllLocalPrepared()
        for (id in boundIds) {
            val _ = host.sharedRenderPool.removeTexture(id)
        }
        val _ = host.activeRenderEngineRegistry.dispatchEvictLocalTextures()
    }

    /** Clear all session-scoped Local Textures and evict their GPU allocations cleanly. */
    fun clearAllLocalTextures() {
        val cleared = host.session.clearLocalTextures()
        host.textures.evictAllLocalPrepared()
        for (id in cleared) {
            val _ = host.sharedRenderPool.removeTexture(id)
        }
        val _ = host.activeRenderEngineRegistry.dispatchEvictLocalTextures()
    }

    companion object {
        fun createStudioLocalAssetStore(
            filesDir: File,
            deviceTier: DeviceTier,
            localTextureCacheBytes: Long,
        ): StudioLocalAssetStore {
            val tierBudget = LocalTextureRegistry.budgetForTier(deviceTier)
            return StudioLocalAssetStore(
                projectDir = File(File(filesDir, "studio_local_assets"), "default"),
                maxEntries = tierBudget.maxEntries,
                maxTotalBytes = minOf(tierBudget.maxTotalBytes, localTextureCacheBytes),
                maxDimension = tierBudget.maxDimension,
                maxDiskEntries = tierBudget.maxDiskEntries,
                maxDiskBytes = tierBudget.maxDiskBytes,
                pngCodec = AndroidLocalTexturePngCodec,
                autoLoad = false,
            )
        }
    }
}
