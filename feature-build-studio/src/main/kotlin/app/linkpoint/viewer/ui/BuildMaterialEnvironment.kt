package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldInputController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Narrow, session-free capabilities required by [LocalTextureSketchpadDialog] when launched from
 * [LocalTexturePickerSheet].
 */
@Stable
data class LocalTextureSketchpadSupport(
    val textureStore: LocalTextureStore,
    val deviceTier: DeviceTier,
    val memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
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
data class LocalTexturePickerDependencies(
    val hasRequestedCameraPermission: () -> Boolean = { false },
    val markCameraPermissionRequested: () -> Unit = {},
    val memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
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
            memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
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
sealed interface BuildMaterialEnvironment {
    val isLiveSession: Boolean
    val worldInput: WorldInputController?
    val localTextureStore: LocalTextureStore?
    val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>>?
    val supportsUploadPromotion: Boolean
    val canApplyLocalTexture: Boolean
    val canRevertLocalTexture: Boolean
    val localTexturePickerDependencies: LocalTexturePickerDependencies
    val previewMemoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>?

    fun peekMeshFaceCount(assetId: UUID): Int?

    suspend fun loadPreviewTextureBitmap(
        textureId: UUID,
        maxDimensionPx: Int = BuildStudioTextureLogic.DEFAULT_UV_PREVIEW_MAX_PX,
    ): Bitmap?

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
        override val worldInput: WorldInputController = host.worldInput
        override val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>> =
            host.session.localTextures.activeEntries
        override val supportsUploadPromotion: Boolean = true
        override val canApplyLocalTexture: Boolean = true
        override val canRevertLocalTexture: Boolean = true
        override val localTexturePickerDependencies: LocalTexturePickerDependencies =
            LocalTexturePickerDependencies.live(host)
        override val previewMemoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent> =
            host.snapshotPreviewTrimEvent

        override fun peekMeshFaceCount(assetId: UUID): Int? = host.meshes.peek(assetId)?.faces?.size

        override suspend fun loadPreviewTextureBitmap(
            textureId: UUID,
            maxDimensionPx: Int,
        ): Bitmap? {
            val boundedMaxPx = maxDimensionPx.coerceIn(32, 512)
            if (LocalTextureRegistry.isLocalTextureId(textureId)) {
                val localData = localTextureStore?.resolveTextureData(textureId)
                    ?: host.session.localTextures.resolveTextureData(textureId)
                    ?: return null
                return withContext(Dispatchers.Default) {
                    val candidate = localData.toUiBitmap(maxDimensionPx = boundedMaxPx)
                    if (!currentCoroutineContext().isActive) {
                        if (candidate != null && !candidate.isRecycled) candidate.recycle()
                        null
                    } else {
                        candidate
                    }
                }
            }
            if (host.rlvaEnabled.value && !host.session.rlva.canViewTexture()) {
                return null
            }
            val decoded = try {
                host.textures.awaitTexture(textureId, targetMaxDimension = boundedMaxPx)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } ?: return null
            return withContext(Dispatchers.Default) {
                val candidate = decoded.toUiBitmap(maxDimensionPx = boundedMaxPx)
                if (!currentCoroutineContext().isActive) {
                    if (candidate != null && !candidate.isRecycled) candidate.recycle()
                    null
                } else {
                    candidate
                }
            }
        }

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
            host.legacyMaterials.request(materialId)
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
        private val previewBitmapLoader: (suspend (UUID, Int) -> Bitmap?)? = null,
    ) : BuildMaterialEnvironment {
        private val loadedMaterialCache = ConcurrentHashMap<UUID, GltfMaterial>()

        override val isLiveSession: Boolean = false
        override val worldInput: WorldInputController? = null
        override val sessionLocalTextureEntries: StateFlow<List<LocalTextureEntry>>? = null
        override val supportsUploadPromotion: Boolean = false
        override val canApplyLocalTexture: Boolean
            get() = onApplyLocalTextureOverride != null
        override val canRevertLocalTexture: Boolean
            get() = onClearLocalTextureOverride != null
        override val previewMemoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>?
            get() = localTexturePickerDependencies.memoryTrimEvents

        override fun peekMeshFaceCount(assetId: UUID): Int? = meshPeek(assetId)?.faces?.size

        override suspend fun loadPreviewTextureBitmap(
            textureId: UUID,
            maxDimensionPx: Int,
        ): Bitmap? {
            val boundedMaxPx = maxDimensionPx.coerceIn(32, 512)
            previewBitmapLoader?.let { loader ->
                return try {
                    loader(textureId, boundedMaxPx)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            }
            val localData = localTextureStore?.resolveTextureData(textureId) ?: return null
            return withContext(Dispatchers.Default) {
                val candidate = localData.toUiBitmap(maxDimensionPx = boundedMaxPx)
                if (!currentCoroutineContext().isActive) {
                    if (candidate != null && !candidate.isRecycled) candidate.recycle()
                    null
                } else {
                    candidate
                }
            }
        }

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
fun rememberOfflineBaseMaterialLookup(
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
fun rememberLiveBuildMaterialEnvironment(host: ViewerHost): BuildMaterialEnvironment.Live = remember(host) { BuildMaterialEnvironment.Live(host) }

@Composable
fun rememberOfflineBuildMaterialEnvironment(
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
