package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.scene.DeviceTier
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.viewer.CreativeToolTrimEvent
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Narrow, session-free capabilities required by [LocalTextureSketchpadDialog] when launched from
 * [LocalTexturePickerSheet].
 */
@Stable
internal data class LocalTextureSketchpadSupport(
    val textureStore: LocalTextureStore,
    val deviceTier: DeviceTier,
    val memoryTrimEvents: StateFlow<CreativeToolTrimEvent>? = null,
    val onEvictLocalTextureIds: (Collection<UUID>) -> Unit = {},
    val onHotReloadLocalTexture: (
        (
            localTextureId: UUID,
            width: Int,
            height: Int,
            rgbaBottomUp: ByteArray,
            hasAlpha: Boolean,
            pngBytes: ByteArray,
        ) -> LocalTextureEntry?
    )? = null,
)

/**
 * Narrow non-session callbacks passed to [LocalTexturePickerSheet] so offline studio sheets can
 * use camera capture, memory-trim listeners, and the sketchpad without binding to a live
 * [app.linkpoint.core.ViewerSession] or exposing grid upload controls.
 */
@Stable
internal data class LocalTexturePickerDependencies(
    val hasRequestedCameraPermission: () -> Boolean = { false },
    val markCameraPermissionRequested: () -> Unit = {},
    val memoryTrimEvents: StateFlow<CreativeToolTrimEvent>? = null,
    val onRemoveLocalTexture: ((UUID) -> Unit)? = null,
    val onEvictLocalTextureIds: (Collection<UUID>) -> Unit = {},
    val sketchpadSupport: LocalTextureSketchpadSupport? = null,
) {
    companion object {
        fun live(host: ViewerHost): LocalTexturePickerDependencies = LocalTexturePickerDependencies(
            hasRequestedCameraPermission = host::hasRequestedCameraPermission,
            markCameraPermissionRequested = host::markCameraPermissionRequested,
            memoryTrimEvents = host.creativeToolTrimEvent,
            onRemoveLocalTexture = host::removeLocalTexture,
            onEvictLocalTextureIds = host::evictLocalTextureIds,
            sketchpadSupport = LocalTextureSketchpadSupport(
                textureStore = host.session.localTextures,
                deviceTier = host.deviceTier,
                memoryTrimEvents = host.creativeToolTrimEvent,
                onEvictLocalTextureIds = host::evictLocalTextureIds,
                onHotReloadLocalTexture = { id, width, height, rgba, hasAlpha, png ->
                    host.hotReloadLocalTexture(
                        localTextureId = id,
                        width = width,
                        height = height,
                        rgbaBottomUp = rgba,
                        hasAlpha = hasAlpha,
                        pngBytes = png,
                    )
                },
            ),
        )

        fun offline(
            textureStore: LocalTextureStore,
            deviceTier: DeviceTier,
            hasRequestedCameraPermission: () -> Boolean = { false },
            markCameraPermissionRequested: () -> Unit = {},
            memoryTrimEvents: StateFlow<CreativeToolTrimEvent>? = null,
        ): LocalTexturePickerDependencies = LocalTexturePickerDependencies(
            hasRequestedCameraPermission = hasRequestedCameraPermission,
            markCameraPermissionRequested = markCameraPermissionRequested,
            memoryTrimEvents = memoryTrimEvents,
            onRemoveLocalTexture = { id -> val _ = textureStore.removeTexture(id) },
            onEvictLocalTextureIds = {},
            sketchpadSupport = LocalTextureSketchpadSupport(
                textureStore = textureStore,
                deviceTier = deviceTier,
                memoryTrimEvents = memoryTrimEvents,
                onEvictLocalTextureIds = {},
                onHotReloadLocalTexture = null,
            ),
        )
    }
}

/**
 * Mode-scoped dependency contract for Build Studio material, texture, and media UI.
 *
 * Separates live grid session capabilities ([Live]) from offline studio project/cache lookups
 * ([Offline]) at compile time so offline material tabs never access `ViewerSession`, live PBR
 * scanner controls, grid upload promotion, or remote material/mesh fetchers.
 */
@Stable
internal sealed interface BuildMaterialEnvironment {
    val isLiveSession: Boolean
    val worldInput: WorldInput?
    val localTextureStore: LocalTextureStore?
    val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>>?
    val supportsUploadPromotion: Boolean
    val canApplyLocalTexture: Boolean
    val canRevertLocalTexture: Boolean
    val localTexturePickerDependencies: LocalTexturePickerDependencies

    fun peekMeshFaceCount(assetId: UUID): Int?

    fun peekBaseMaterial(materialId: UUID): GltfMaterial?

    suspend fun loadBaseMaterial(materialId: UUID): Result<GltfMaterial?>

    fun prefetchBaseMaterial(materialId: UUID)

    fun peekLegacyMaterial(materialId: UUID): LegacyMaterial?

    fun requestLegacyMaterial(materialId: UUID)

    fun applyLocalTextureOverride(localId: Long, faceIdx: Int, textureId: UUID): Boolean

    fun clearLocalTextureOverride(localId: Long, faceIdx: Int)

    fun promoteLocalTextureToUpload(localId: UUID)

    fun isActiveSwatchSession(swatchSession: BuildStudioMaterialSwatchSession): Boolean

    @Stable
    class Live(
        val host: ViewerHost,
        override val localTextureStore: LocalTextureStore? = host.studioLocalAssetStore,
    ) : BuildMaterialEnvironment {
        override val isLiveSession: Boolean = true
        override val worldInput: WorldInput = host.worldInput
        override val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>> =
            host.session.localTextures.activeEntries
        override val supportsUploadPromotion: Boolean = true
        override val canApplyLocalTexture: Boolean = true
        override val canRevertLocalTexture: Boolean = true
        override val localTexturePickerDependencies: LocalTexturePickerDependencies =
            LocalTexturePickerDependencies.live(host)

        override fun peekMeshFaceCount(assetId: UUID): Int? = host.meshes.peek(assetId)?.faces?.size

        override fun peekBaseMaterial(materialId: UUID): GltfMaterial? = host.materials.peek(materialId)

        override suspend fun loadBaseMaterial(materialId: UUID): Result<GltfMaterial?> {
            host.materials.peek(materialId)?.let { return Result.success(it) }
            val deferred = host.materials.request(materialId) ?: return Result.success(null)
            return deferred.await().map { it }
        }

        override fun prefetchBaseMaterial(materialId: UUID) {
            val _ = host.materials.request(materialId)
        }

        override fun peekLegacyMaterial(materialId: UUID): LegacyMaterial? = host.legacyMaterials.peek(materialId)

        override fun requestLegacyMaterial(materialId: UUID) {
            val _ = host.legacyMaterials.request(materialId)
        }

        override fun applyLocalTextureOverride(localId: Long, faceIdx: Int, textureId: UUID): Boolean = host.session.applyLocalTextureOverride(localId, faceIdx, textureId)

        override fun clearLocalTextureOverride(localId: Long, faceIdx: Int) {
            host.session.clearLocalTextureOverride(localId, faceIdx)
        }

        override fun promoteLocalTextureToUpload(localId: UUID) {
            host.promoteLocalTextureToUpload(localId)
        }

        override fun isActiveSwatchSession(swatchSession: BuildStudioMaterialSwatchSession): Boolean = host.liveBuildStudioSwatches() === swatchSession
    }

    @Stable
    class Offline(
        override val localTextureStore: LocalTextureStore? = null,
        private val projectBaseMaterialProvider: (UUID) -> GltfMaterial? = { null },
        private val resolvedBaseMaterialPeek: (UUID) -> GltfMaterial? = { null },
        private val asyncBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)? = null,
        private val meshPeek: (UUID) -> LlMesh.Decoded? = { null },
        private val onApplyLocalTextureOverride: ((localId: Long, faceIdx: Int, textureId: UUID) -> Boolean)? = null,
        private val onClearLocalTextureOverride: ((localId: Long, faceIdx: Int) -> Unit)? = null,
        override val localTexturePickerDependencies: LocalTexturePickerDependencies =
            LocalTexturePickerDependencies(),
    ) : BuildMaterialEnvironment {
        private val loadedMaterialCache = ConcurrentHashMap<UUID, GltfMaterial>()

        override val isLiveSession: Boolean = false
        override val worldInput: WorldInput? = null
        override val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>>? = null
        override val supportsUploadPromotion: Boolean = false
        override val canApplyLocalTexture: Boolean
            get() = onApplyLocalTextureOverride != null
        override val canRevertLocalTexture: Boolean
            get() = onClearLocalTextureOverride != null

        override fun peekMeshFaceCount(assetId: UUID): Int? = meshPeek(assetId)?.faces?.size

        override fun peekBaseMaterial(materialId: UUID): GltfMaterial? = projectBaseMaterialProvider(materialId)
            ?: resolvedBaseMaterialPeek(materialId)
            ?: loadedMaterialCache[materialId]

        override suspend fun loadBaseMaterial(materialId: UUID): Result<GltfMaterial?> {
            peekBaseMaterial(materialId)?.let { return Result.success(it) }
            val lookup = asyncBaseMaterialLookup ?: return Result.success(null)
            val resolved = try {
                withContext(Dispatchers.IO) { lookup(materialId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (resolved != null) {
                loadedMaterialCache[materialId] = resolved
            }
            return Result.success(resolved)
        }

        override fun prefetchBaseMaterial(materialId: UUID) = Unit

        override fun peekLegacyMaterial(materialId: UUID): LegacyMaterial? = null

        override fun requestLegacyMaterial(materialId: UUID) = Unit

        override fun applyLocalTextureOverride(localId: Long, faceIdx: Int, textureId: UUID): Boolean = onApplyLocalTextureOverride?.invoke(localId, faceIdx, textureId) ?: false

        override fun clearLocalTextureOverride(localId: Long, faceIdx: Int) {
            onClearLocalTextureOverride?.invoke(localId, faceIdx)
        }

        override fun promoteLocalTextureToUpload(localId: UUID) = Unit

        override fun isActiveSwatchSession(swatchSession: BuildStudioMaterialSwatchSession): Boolean = true
    }
}

@Composable
internal fun rememberOfflineBaseMaterialLookup(
    explicitLookup: (suspend (UUID) -> GltfMaterial?)?,
    controllerKey: Any?,
    host: ViewerHost?,
    gridKey: String,
    projectBaseMaterialProvider: (UUID) -> GltfMaterial?,
): suspend (UUID) -> GltfMaterial? = explicitLookup ?: remember(controllerKey, host, gridKey, projectBaseMaterialProvider) {
    val cache = host?.caches
    val effectiveGrid = GridCacheKey.sanitize(gridKey)
    val lookup: suspend (UUID) -> GltfMaterial? = { matId: UUID ->
        projectBaseMaterialProvider(matId)
            ?: cache?.let { caches ->
                withContext(Dispatchers.IO) {
                    caches.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$matId")
                        ?.let { runCatching { GltfMaterial.parseAsset(it) }.getOrNull() }
                }
            }
    }
    lookup
}

@Composable
internal fun rememberLiveBuildMaterialEnvironment(host: ViewerHost): BuildMaterialEnvironment.Live = remember(host) { BuildMaterialEnvironment.Live(host) }

@Composable
internal fun rememberOfflineBuildMaterialEnvironment(
    textureStore: LocalTextureStore,
    deviceTier: DeviceTier,
    host: ViewerHost?,
    projectBaseMaterialProvider: (UUID) -> GltfMaterial?,
    resolvedBaseMaterialPeek: (UUID) -> GltfMaterial?,
    asyncBaseMaterialLookup: (suspend (UUID) -> GltfMaterial?)?,
    meshPeek: (UUID) -> LlMesh.Decoded?,
    onApplyLocalTextureOverride: (localId: Long, faceIdx: Int, textureId: UUID) -> Boolean,
    onClearLocalTextureOverride: (localId: Long, faceIdx: Int) -> Unit,
): BuildMaterialEnvironment.Offline = remember(
    textureStore,
    deviceTier,
    host,
    projectBaseMaterialProvider,
    resolvedBaseMaterialPeek,
    asyncBaseMaterialLookup,
    meshPeek,
    onApplyLocalTextureOverride,
    onClearLocalTextureOverride,
) {
    BuildMaterialEnvironment.Offline(
        localTextureStore = textureStore,
        projectBaseMaterialProvider = projectBaseMaterialProvider,
        resolvedBaseMaterialPeek = resolvedBaseMaterialPeek,
        asyncBaseMaterialLookup = asyncBaseMaterialLookup,
        meshPeek = meshPeek,
        onApplyLocalTextureOverride = onApplyLocalTextureOverride,
        onClearLocalTextureOverride = onClearLocalTextureOverride,
        localTexturePickerDependencies = LocalTexturePickerDependencies.offline(
            textureStore = textureStore,
            deviceTier = deviceTier,
            hasRequestedCameraPermission = { host?.hasRequestedCameraPermission() ?: false },
            markCameraPermissionRequested = { host?.markCameraPermissionRequested() },
            memoryTrimEvents = host?.creativeToolTrimEvent,
        ),
    )
}
