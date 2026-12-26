package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.PixelCopy
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.wireOverrideSlot
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.HydratedOfflineAvatar
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin pre-flight decision for [OfflineDressingRoomRenderer] reusing
 * [RenderBackendProbe.evaluatePreFlight] so OpenGL ES 2.0 devices or broken Filament runtimes
 * fall back safely to 2D lookbook thumbnails without touching native JNI.
 */
data class DressingRoomPreFlightDecision(
    val activeBackend: RenderEngineBackend,
    val activeFilamentApi: FilamentBackendApi,
    val fallbackReason: RenderFallbackReason?,
) {
    val isFilamentSupported: Boolean
        get() = activeBackend == RenderEngineBackend.FILAMENT
}

fun evaluateDressingRoomPreFlight(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): DressingRoomPreFlightDecision {
    val status = RenderBackendProbe.evaluatePreFlight(
        requested = requestedBackend,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        filamentApiPreference = filamentApiPreference,
        vulkanCapability = vulkanCapability,
        filamentInitError = filamentInitError,
        vulkanRuntimeFallbackActive = vulkanRuntimeFallbackActive,
        vulkanRuntimeFallbackLatch = vulkanRuntimeFallbackLatch,
    )
    return DressingRoomPreFlightDecision(
        activeBackend = status.activeBackend,
        activeFilamentApi = status.activeFilamentApi,
        fallbackReason = status.fallbackReason,
    )
}

fun evaluateDressingRoomPreFlight(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
): DressingRoomPreFlightDecision {
    val (glesMajor, glesMinor) = RenderBackendProbe.detectDeviceGlEsVersion(context)
    val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(context, allowEglProbe = false)
    val activeLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(context)
    return evaluateDressingRoomPreFlight(
        vulkanCapability = vulkanCapability,
        glesMajor = glesMajor,
        glesMinor = glesMinor,
        requestedBackend = requestedBackend,
        filamentApiPreference = filamentApiPreference,
        filamentInitError = filamentInitError,
        vulkanRuntimeFallbackActive = activeLatch != null,
        vulkanRuntimeFallbackLatch = activeLatch,
    )
}

/**
 * Pure-Kotlin touch-orbit and pinch-zoom camera state for the offline 3D dressing room.
 * Uses Second Life's Z-up world convention where the avatar stands at the origin facing `+X`.
 */
data class DressingRoomCameraState(
    val yawDeg: Float = DEFAULT_YAW_DEG,
    val pitchDeg: Float = DEFAULT_PITCH_DEG,
    val distanceMeters: Float = DEFAULT_DISTANCE_METERS,
    val targetZ: Float = DEFAULT_TARGET_Z,
) {
    fun orbit(deltaX: Float, deltaY: Float): DressingRoomCameraState {
        val nextYaw = (yawDeg - deltaX * ORBIT_SENSITIVITY_DEG_PER_PX) % 360f
        val nextPitch = (pitchDeg + deltaY * ORBIT_SENSITIVITY_DEG_PER_PX).coerceIn(MIN_PITCH_DEG, MAX_PITCH_DEG)
        return copy(yawDeg = nextYaw, pitchDeg = nextPitch)
    }

    fun zoom(scaleFactor: Float): DressingRoomCameraState {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) return this
        val nextDistance = (distanceMeters / scaleFactor).coerceIn(MIN_DISTANCE_METERS, MAX_DISTANCE_METERS)
        return copy(distanceMeters = nextDistance)
    }

    fun eyePosition(): Vec3 {
        val yawRad = Math.toRadians(yawDeg.toDouble())
        val pitchRad = Math.toRadians(pitchDeg.toDouble())
        val horiz = distanceMeters * cos(pitchRad)
        val ex = (horiz * cos(yawRad)).toFloat()
        val ey = (horiz * sin(yawRad)).toFloat()
        val ez = targetZ + (distanceMeters * sin(pitchRad)).toFloat()
        return Vec3(ex, ey, ez)
    }

    fun targetPosition(): Vec3 = Vec3(0f, 0f, targetZ)

    companion object {
        const val DEFAULT_YAW_DEG: Float = 0f
        const val DEFAULT_PITCH_DEG: Float = 8f
        const val DEFAULT_DISTANCE_METERS: Float = 2.6f
        const val DEFAULT_TARGET_Z: Float = 0.08f
        const val MIN_PITCH_DEG: Float = -40f
        const val MAX_PITCH_DEG: Float = 60f
        const val MIN_DISTANCE_METERS: Float = 0.85f
        const val MAX_DISTANCE_METERS: Float = 5.0f
        const val ORBIT_SENSITIVITY_DEG_PER_PX: Float = 0.35f

        fun reset(): DressingRoomCameraState = DressingRoomCameraState()
    }
}

/**
 * Quick pose presets available in the offline 3D dressing room, backed by [AvatarPoser.BUILT_IN_PRESETS].
 */
enum class DressingRoomPosePreset(val poserPresetId: String?) {
    NEUTRAL(null),
    RELAXED("relaxed"),
    WAVE("wave"),
    HEROIC("heroic"),
    EDITORIAL("editorial"),
    ;

    fun resolveBoneOverrides(): Map<String, Quat> {
        val presetId = poserPresetId ?: return emptyMap()
        val preset = AvatarPoser.BUILT_IN_PRESETS.firstOrNull { it.id == presetId } ?: return emptyMap()
        val out = LinkedHashMap<String, Quat>(preset.rotations.size)
        for ((boneName, rotDeg) in preset.rotations) {
            out[boneName] = rotDeg.toQuat()
        }
        return out
    }
}

/**
 * Three-point studio lighting presets (directional key light + point fill/rim lights + ambient SH +
 * prefiltered studio reflections cubemap + backdrop) for inspecting outfits offline without live
 * region EEP data.
 */
enum class DressingRoomLightingPreset(
    val keyDirection: FloatArray,
    val keyColor: FloatArray,
    val keyIntensity: Float,
    val fillDirection: FloatArray,
    val fillColor: FloatArray,
    val fillIntensity: Float,
    val rimDirection: FloatArray,
    val rimColor: FloatArray,
    val rimIntensity: Float,
    val ambientSh: FloatArray,
    val backdropRgba: FloatArray,
) {
    SOFT_STUDIO(
        keyDirection = normalizeStudioVec(-0.55f, -0.45f, -0.70f),
        keyColor = floatArrayOf(1.00f, 0.98f, 0.95f),
        keyIntensity = 95_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        fillDirection = normalizeStudioVec(-0.40f, 0.75f, -0.52f),
        fillColor = floatArrayOf(0.82f, 0.89f, 1.00f),
        fillIntensity = 38_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        rimDirection = normalizeStudioVec(0.75f, 0.20f, -0.62f),
        rimColor = floatArrayOf(0.92f, 0.96f, 1.00f),
        rimIntensity = 52_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        ambientSh = floatArrayOf(0.42f, 0.44f, 0.48f),
        backdropRgba = floatArrayOf(0.11f, 0.13f, 0.17f, 1.0f),
    ),
    WARM_PORTRAIT(
        keyDirection = normalizeStudioVec(-0.60f, -0.50f, -0.62f),
        keyColor = floatArrayOf(1.00f, 0.88f, 0.74f),
        keyIntensity = 105_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        fillDirection = normalizeStudioVec(-0.35f, 0.70f, -0.62f),
        fillColor = floatArrayOf(0.95f, 0.86f, 0.80f),
        fillIntensity = 34_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        rimDirection = normalizeStudioVec(0.70f, -0.30f, -0.64f),
        rimColor = floatArrayOf(1.00f, 0.78f, 0.56f),
        rimIntensity = 60_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        ambientSh = floatArrayOf(0.45f, 0.39f, 0.34f),
        backdropRgba = floatArrayOf(0.16f, 0.12f, 0.11f, 1.0f),
    ),
    RIM_DRAMA(
        keyDirection = normalizeStudioVec(-0.45f, -0.70f, -0.55f),
        keyColor = floatArrayOf(0.95f, 0.97f, 1.00f),
        keyIntensity = 85_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        fillDirection = normalizeStudioVec(-0.30f, 0.80f, -0.50f),
        fillColor = floatArrayOf(0.45f, 0.58f, 0.82f),
        fillIntensity = 20_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        rimDirection = normalizeStudioVec(0.82f, 0.25f, -0.51f),
        rimColor = floatArrayOf(0.70f, 0.86f, 1.00f),
        rimIntensity = 92_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        ambientSh = floatArrayOf(0.24f, 0.28f, 0.36f),
        backdropRgba = floatArrayOf(0.06f, 0.08f, 0.12f, 1.0f),
    ),
    NEUTRAL_DAYLIGHT(
        keyDirection = normalizeStudioVec(-0.50f, -0.35f, -0.79f),
        keyColor = floatArrayOf(1.00f, 1.00f, 1.00f),
        keyIntensity = 110_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        fillDirection = normalizeStudioVec(-0.45f, 0.65f, -0.61f),
        fillColor = floatArrayOf(0.94f, 0.96f, 1.00f),
        fillIntensity = 48_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        rimDirection = normalizeStudioVec(0.72f, 0.15f, -0.68f),
        rimColor = floatArrayOf(0.98f, 0.99f, 1.00f),
        rimIntensity = 40_000f / STUDIO_SUNNY16_EXPOSURE_SCALE,
        ambientSh = floatArrayOf(0.50f, 0.52f, 0.55f),
        backdropRgba = floatArrayOf(0.18f, 0.20f, 0.23f, 1.0f),
    ),
}

private fun normalizeStudioVec(x: Float, y: Float, z: Float): FloatArray = normalizeStudioLightVec(x, y, z)

/**
 * Audit summary of cached vs. missing/evicted disk assets for an [OutfitAppearanceSnapshot].
 */
data class DressingRoomAssetAudit(
    val totalMeshes: Int = 0,
    val cachedMeshes: Int = 0,
    val totalTextures: Int = 0,
    val cachedTextures: Int = 0,
    val totalMaterials: Int = 0,
    val cachedMaterials: Int = 0,
) {
    val missingMeshes: Int get() = (totalMeshes - cachedMeshes).coerceAtLeast(0)
    val missingTextures: Int get() = (totalTextures - cachedTextures).coerceAtLeast(0)
    val missingMaterials: Int get() = (totalMaterials - cachedMaterials).coerceAtLeast(0)
    val totalReferenced: Int get() = totalMeshes + totalTextures + totalMaterials
    val totalCached: Int get() = cachedMeshes + cachedTextures + cachedMaterials
    val totalMissing: Int get() = missingMeshes + missingTextures + missingMaterials
    val hasMissingAssets: Boolean get() = totalMissing > 0
}

/**
 * Pure-Kotlin texture decode budget resolved from [DeviceTier], [DeviceTierDefaults], and
 * [TextureMemoryTier] for offline dressing room asset loading.
 */
data class DressingRoomTextureBudget(
    val maxTextureDim: Int,
    val maxSourcePixels: Long,
    val maxDecodedBytes: Long,
) {
    companion object {
        fun forDeviceTier(deviceTier: DeviceTier): DressingRoomTextureBudget {
            val textureTier = TextureMemoryTier.fromDeviceTier(deviceTier)
            val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
            val maxDim = minOf(
                OfflineDressingRoomAssetLoader.MAX_OFFLINE_TEXTURE_DIM,
                tierDefaults.maxTextureDimension,
                textureTier.maxDimension,
            )
            return DressingRoomTextureBudget(
                maxTextureDim = maxDim,
                maxSourcePixels = textureTier.maxSourcePixels,
                maxDecodedBytes = textureTier.maxDecodedCacheBytes,
            )
        }
    }
}

/**
 * Decoded offline assets resolved purely from [AssetCacheManager] buckets for one outfit snapshot.
 */
data class OfflineDecodedOutfitAssets(
    val audit: DressingRoomAssetAudit,
    val meshes: Map<UUID, LlMesh.Decoded>,
    val materials: Map<UUID, GltfMaterial>,
    val textures: Map<UUID, TextureData>,
    val nonEssentialPbrTextureIds: Set<UUID> = emptySet(),
) {
    /**
     * Returns a copy with all decoded CPU-side RGBA8 [TextureData] buffers cleared once they have
     * been uploaded to Filament GPU textures, keeping only meshes, materials, audit, and PBR
     * metadata.
     */
    fun withoutTextureBuffers(): OfflineDecodedOutfitAssets = if (textures.isEmpty()) this else copy(textures = emptyMap())

    /** Alias for [withoutTextureBuffers] retained for callers referencing CPU texture release. */
    fun withoutCpuTextures(): OfflineDecodedOutfitAssets = withoutTextureBuffers()
}

/** Tier-scaled cap on resident GPU textures uploaded by [OfflineDressingRoomRenderer]. */
fun maxOfflineGpuTexturesForTier(deviceTier: DeviceTier): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> 16
    DeviceTier.STANDARD -> 32
    DeviceTier.HIGH_END -> 48
}

/**
 * Snapshot-aware texture UUID resolver for the offline dressing room.
 *
 * Maps Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels to concrete baked texture UUIDs using
 * [OutfitAppearanceSnapshot.bakedSlotTextures] and [AvatarAppearanceResolver.bakedTextureFor],
 * and filters out null, unset, blank, invisible, and unresolved sentinel UUIDs so invalid IDs
 * never enter disk cache lookups, audit counts, or GPU upload keys.
 */
internal class OfflineSnapshotTextureResolver(
    private val snapshot: OutfitAppearanceSnapshot,
) {
    private val parsedAvatarTe: TextureEntry? by lazy(LazyThreadSafetyMode.NONE) {
        if (snapshot.textureEntryBytes.isNotEmpty()) {
            runCatching { TextureEntry.parse(snapshot.textureEntryBytes) }.getOrNull()
        } else {
            null
        }
    }

    private val synthAppearance: AvatarAppearanceState by lazy(LazyThreadSafetyMode.NONE) {
        AvatarAppearanceState(
            avatarId = snapshot.avatarId,
            textures = parsedAvatarTe,
            textureEntryBytes = snapshot.textureEntryBytes,
            visualParams = snapshot.visualParams,
            appearanceVersion = snapshot.appearanceVersion,
            cofVersion = snapshot.cofVersion,
            hoverHeight = snapshot.hoverHeight.toVec3(),
            authoritativeTexturesReceived = parsedAvatarTe != null,
            authoritativeAppearanceReceived = true,
            persistedVisualParams = snapshot.persistedVisualParams,
        )
    }

    fun resolve(rawId: UUID?): UUID? {
        if (rawId == null) return null
        val bomSlot = AvatarTextureSlots.BOM_UUID_TO_SLOT[rawId]
        val candidate = if (bomSlot != null) {
            snapshot.bakedSlotTextures[bomSlot]?.takeUnless { AvatarTextureSlots.isUnsetTexture(it) }
                ?: AvatarAppearanceResolver.bakedTextureFor(bomSlot, synthAppearance, parsedAvatarTe)
        } else {
            rawId
        }
        return candidate?.takeIf(::isConcreteOfflineTextureId)
    }

    private fun isConcreteOfflineTextureId(id: UUID): Boolean = id != FaceAppearance.NULL_ID &&
        id != FaceAppearance.BLANK_ID &&
        !AvatarTextureSlots.isUnsetTexture(id) &&
        !AvatarTextureSlots.isInvisibleTexture(id) &&
        !AvatarTextureSlots.isBomSentinel(id)
}

/**
 * Strictly offline, read-only asset resolver that reads meshes, `.anim` keyframes, textures, and
 * glTF PBR materials from [AssetCacheManager] per-grid buckets without touching any network socket.
 */
object OfflineDressingRoomAssetLoader {
    const val MAX_OFFLINE_TEXTURE_DIM: Int = 512

    internal fun resolveGridCacheKey(
        snapshotGridKey: String,
        fallbackGridKey: String,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): String {
        val candidate = snapshotGridKey.trim().ifEmpty { fallbackGridKey.trim() }
        if (candidate.isEmpty()) return GridCacheKey.DEFAULT
        val resolved = gridCacheKeyResolver(candidate).trim()
        if (resolved.isNotEmpty()) return GridCacheKey.sanitize(resolved)
        val fallback = fallbackGridKey.trim()
        if (fallback.isNotEmpty()) {
            val resolvedFallback = gridCacheKeyResolver(fallback).trim()
            if (resolvedFallback.isNotEmpty()) return GridCacheKey.sanitize(resolvedFallback)
            return GridCacheKey.sanitize(fallback)
        }
        return GridCacheKey.sanitize(candidate)
    }

    fun auditSnapshot(
        snapshot: OutfitAppearanceSnapshot,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): DressingRoomAssetAudit {
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = snapshot.gridKey,
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        val refs = snapshot.referencedAssets()
        var cachedMeshes = 0
        for (id in refs.meshIds) {
            if (assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$id")) {
                cachedMeshes++
            }
        }
        val textureResolver = OfflineSnapshotTextureResolver(snapshot)
        var cachedMaterials = 0
        val extraPbrTextureIds = LinkedHashSet<UUID>()
        for (id in refs.materialIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$id")
            if (bytes != null) {
                cachedMaterials++
                runCatching { GltfMaterial.parseAsset(bytes) }.getOrNull()?.let { mat ->
                    for (texId in mat.textures.values) {
                        textureResolver.resolve(texId)?.let { resolved ->
                            val _ = extraPbrTextureIds.add(resolved)
                        }
                    }
                }
            }
        }
        for (att in snapshot.attachments) {
            for (override in att.materialOverrides.values) {
                override.textures.forEachIndexed { wireIdx, rawTexId ->
                    if (wireOverrideSlot(wireIdx) == null) return@forEachIndexed
                    textureResolver.resolve(rawTexId)?.let { resolved ->
                        val _ = extraPbrTextureIds.add(resolved)
                    }
                }
            }
        }
        val allTextureIds = LinkedHashSet<UUID>(refs.textureIds.size + extraPbrTextureIds.size).apply {
            addAll(refs.textureIds)
            addAll(extraPbrTextureIds)
        }
        var cachedTextures = 0
        for (id in allTextureIds) {
            if (assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")) {
                cachedTextures++
            }
        }
        return DressingRoomAssetAudit(
            totalMeshes = refs.meshIds.size,
            cachedMeshes = cachedMeshes,
            totalTextures = allTextureIds.size,
            cachedTextures = cachedTextures,
            totalMaterials = refs.materialIds.size,
            cachedMaterials = cachedMaterials,
        )
    }

    fun loadDecodedAssets(
        snapshot: OutfitAppearanceSnapshot,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        maxTextureDim: Int = MAX_OFFLINE_TEXTURE_DIM,
        maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
        maxDecodedBytes: Long = TextureMemoryTier.STANDARD.maxDecodedCacheBytes,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): OfflineDecodedOutfitAssets {
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = snapshot.gridKey,
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        val refs = snapshot.referencedAssets()
        val meshes = LinkedHashMap<UUID, LlMesh.Decoded>()
        for (id in refs.meshIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "mesh_$id")
                ?: continue
            runCatching { LlMesh.decode(bytes) }.getOrNull()?.let { decoded ->
                meshes[id] = decoded
            }
        }

        val textureResolver = OfflineSnapshotTextureResolver(snapshot)
        val materials = LinkedHashMap<UUID, GltfMaterial>()
        val pbrBaseColorTextureIds = LinkedHashSet<UUID>()
        val pbrAuxTextureIds = LinkedHashSet<UUID>()
        for (id in refs.materialIds) {
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.GLTF_ASSETS, "mat_$id")
                ?: continue
            runCatching { GltfMaterial.parseAsset(bytes) }.getOrNull()?.let { mat ->
                materials[id] = mat
                for ((slot, texId) in mat.textures) {
                    val resolved = textureResolver.resolve(texId) ?: continue
                    if (slot == TextureSlot.BASE_COLOR) {
                        val _ = pbrBaseColorTextureIds.add(resolved)
                    } else {
                        val _ = pbrAuxTextureIds.add(resolved)
                    }
                }
            }
        }
        for (att in snapshot.attachments) {
            for (override in att.materialOverrides.values) {
                override.textures.forEachIndexed { wireIdx, rawTexId ->
                    val slot = wireOverrideSlot(wireIdx) ?: return@forEachIndexed
                    val resolved = textureResolver.resolve(rawTexId) ?: continue
                    if (slot == TextureSlot.BASE_COLOR) {
                        val _ = pbrBaseColorTextureIds.add(resolved)
                    } else {
                        val _ = pbrAuxTextureIds.add(resolved)
                    }
                }
            }
        }
        for (legacyMat in snapshot.legacyMaterials.values) {
            textureResolver.resolve(legacyMat.normMap)?.let { resolved ->
                val _ = pbrAuxTextureIds.add(resolved)
            }
            textureResolver.resolve(legacyMat.specMap)?.let { resolved ->
                val _ = pbrAuxTextureIds.add(resolved)
            }
        }

        // Priority order:
        // 1. BoM baked textures (already ordered first inside refs.textureIds by OutfitAppearanceSnapshot.referencedAssets)
        // 2. Attachment diffuse textures (remaining non-auxiliary refs.textureIds) and glTF/override BASE_COLOR textures
        // 3. Non-essential glTF/override PBR auxiliary maps (NORMAL, METALLIC_ROUGHNESS, EMISSIVE, OCCLUSION, SPECULAR)
        val primaryTextureIds = LinkedHashSet<UUID>(refs.textureIds.size + pbrBaseColorTextureIds.size).apply {
            for (texId in refs.textureIds) {
                if (texId !in refs.auxiliaryPbrTextureIds) {
                    val _ = add(texId)
                }
            }
            addAll(pbrBaseColorTextureIds)
        }
        val nonEssentialPbrTextureIds = LinkedHashSet<UUID>(pbrAuxTextureIds.size).apply {
            for (texId in pbrAuxTextureIds) {
                if (texId !in primaryTextureIds) {
                    val _ = add(texId)
                }
            }
        }
        val allTextureIds = LinkedHashSet<UUID>(primaryTextureIds.size + nonEssentialPbrTextureIds.size).apply {
            addAll(primaryTextureIds)
            addAll(nonEssentialPbrTextureIds)
        }

        val textures = LinkedHashMap<UUID, TextureData>()
        val targetMax = maxTextureDim.coerceAtLeast(64)
        val safeMaxSourcePixels = maxSourcePixels.coerceAtLeast(1L)
        val safeMaxDecodedBytes = maxDecodedBytes.coerceAtLeast(0L)
        var decodedBytes = 0L
        for (id in allTextureIds) {
            if (decodedBytes >= safeMaxDecodedBytes) break
            val bytes = assetCacheManager.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
                ?: continue
            val decoded = runCatching {
                val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
                val img = J2kDecoder.decode(
                    bytes = bytes,
                    discardLevels = discardLevels,
                    maxSourcePixels = safeMaxSourcePixels,
                )
                val sized = TextureOps.downsampleToMaxDimension(img, targetMax)
                val topDown = TextureOps.toTopDownRgba(sized)
                TextureData(
                    width = sized.width,
                    height = sized.height,
                    hasAlpha = topDown.hasAlpha,
                    levels = listOf(topDown.rgba),
                    isFullyTransparent = topDown.isFullyTransparent,
                    isTopDown = true,
                )
            }.getOrNull() ?: continue
            val texBytes = decoded.levels.sumOf { it.size.toLong() }
            if (decodedBytes + texBytes > safeMaxDecodedBytes) {
                break
            }
            textures[id] = decoded
            decodedBytes += texBytes
        }

        val audit = DressingRoomAssetAudit(
            totalMeshes = refs.meshIds.size,
            cachedMeshes = meshes.size,
            totalTextures = allTextureIds.size,
            cachedTextures = textures.size,
            totalMaterials = refs.materialIds.size,
            cachedMaterials = materials.size,
        )
        return OfflineDecodedOutfitAssets(
            audit = audit,
            meshes = meshes,
            materials = materials,
            textures = textures,
            nonEssentialPbrTextureIds = nonEssentialPbrTextureIds,
        )
    }

    /** Resolves an `.anim` asset from [BundledAnims] or local `MESHES_ASSETS` disk cache only. */
    fun hasCachedAnimation(
        animId: UUID,
        gridKey: String,
        assetCacheManager: AssetCacheManager,
        gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    ): Boolean {
        if (BundledAnims.contains(animId)) return true
        val effectiveGrid = resolveGridCacheKey(
            snapshotGridKey = "",
            fallbackGridKey = gridKey,
            gridCacheKeyResolver = gridCacheKeyResolver,
        )
        return assetCacheManager.hasCachedEntryForGrid(effectiveGrid, CacheBucket.MESHES_ASSETS, "anim_$animId")
    }
}

/** Composite GPU cache key separating sRGB color uploads from linear PBR data uploads. */
data class DressingRoomTextureKey(
    val id: UUID,
    val colorSpace: TextureColorSpace,
)

fun dressingRoomTextureColorSpace(slot: TextureSlot): TextureColorSpace = when (slot) {
    TextureSlot.BASE_COLOR,
    TextureSlot.EMISSIVE,
    TextureSlot.SPECULAR,
    TextureSlot.SHEEN_COLOR,
    -> TextureColorSpace.SRGB

    TextureSlot.NORMAL,
    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.OCCLUSION,
    TextureSlot.CLEARCOAT,
    TextureSlot.CLEARCOAT_ROUGHNESS,
    TextureSlot.CLEARCOAT_NORMAL,
    TextureSlot.SHEEN_ROUGHNESS,
    TextureSlot.ANISOTROPY,
    -> TextureColorSpace.LINEAR
}

fun dressingRoomTextureInternalFormat(
    colorSpace: TextureColorSpace,
    supportsSrgbTextureUpload: Boolean,
): Texture.InternalFormat = when (colorSpace) {
    TextureColorSpace.SRGB -> if (supportsSrgbTextureUpload) {
        Texture.InternalFormat.SRGB8_A8
    } else {
        Texture.InternalFormat.RGBA8
    }

    TextureColorSpace.LINEAR -> Texture.InternalFormat.RGBA8
}

fun dressingRoomRequiresShaderSrgbDecode(
    colorSpace: TextureColorSpace,
    supportsSrgbTextureUpload: Boolean,
): Boolean = colorSpace == TextureColorSpace.SRGB && !supportsSrgbTextureUpload

fun collectDressingRoomTextureKeys(
    snapshot: OutfitAppearanceSnapshot,
    materials: Map<UUID, GltfMaterial>,
): Set<DressingRoomTextureKey> {
    val textureResolver = OfflineSnapshotTextureResolver(snapshot)
    val refs = snapshot.referencedAssets()
    val keys = LinkedHashSet<DressingRoomTextureKey>()
    for (id in refs.textureIds) {
        if (id !in refs.auxiliaryPbrTextureIds) {
            val _ = keys.add(DressingRoomTextureKey(id, TextureColorSpace.SRGB))
        }
    }
    for (mat in materials.values) {
        for ((slot, id) in mat.textures) {
            val resolved = textureResolver.resolve(id) ?: continue
            val _ = keys.add(DressingRoomTextureKey(resolved, dressingRoomTextureColorSpace(slot)))
        }
    }
    for (att in snapshot.attachments) {
        for (override in att.materialOverrides.values) {
            override.textures.forEachIndexed { wireIdx, rawTexId ->
                val slot = wireOverrideSlot(wireIdx) ?: return@forEachIndexed
                val resolved = textureResolver.resolve(rawTexId) ?: continue
                val _ = keys.add(DressingRoomTextureKey(resolved, dressingRoomTextureColorSpace(slot)))
            }
        }
    }
    for (legacyMat in snapshot.legacyMaterials.values) {
        textureResolver.resolve(legacyMat.normMap)?.let { resolved ->
            val _ = keys.add(DressingRoomTextureKey(resolved, TextureColorSpace.LINEAR))
        }
        textureResolver.resolve(legacyMat.specMap)?.let { resolved ->
            val _ = keys.add(DressingRoomTextureKey(resolved, TextureColorSpace.LINEAR))
        }
    }
    return keys
}

/**
 * Color-space-aware texture cache for [OfflineDressingRoomRenderer].
 *
 * Allows the same asset [UUID] to coexist as both a hardware/shader-decoded sRGB color texture
 * and a linear `RGBA8` PBR data texture without format collisions.
 */
class DressingRoomTextureCache<T : Any>(
    val supportsSrgbTextureUpload: Boolean,
) {
    private val entries = LinkedHashMap<DressingRoomTextureKey, T>()

    val size: Int
        get() = entries.size

    val colorRequiresShaderSrgbDecode: Boolean
        get() = dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.SRGB, supportsSrgbTextureUpload)

    fun contains(key: DressingRoomTextureKey): Boolean = key in entries

    fun colorTexture(id: UUID): T? = entries[DressingRoomTextureKey(id, TextureColorSpace.SRGB)]

    fun linearTexture(id: UUID): T? = entries[DressingRoomTextureKey(id, TextureColorSpace.LINEAR)]

    fun uploadMissing(
        keys: Collection<DressingRoomTextureKey>,
        decoded: Map<UUID, TextureData>,
        createTexture: (TextureData, Texture.InternalFormat) -> T?,
    ) {
        if (decoded.isEmpty() || keys.isEmpty()) return
        for (key in keys) {
            if (key in entries) continue
            val texData = decoded[key.id] ?: continue
            val rgba = texData.levels.firstOrNull() ?: continue
            if (texData.width <= 0 || texData.height <= 0 || rgba.isEmpty()) continue
            val internalFormat = dressingRoomTextureInternalFormat(key.colorSpace, supportsSrgbTextureUpload)
            val uploaded = createTexture(texData, internalFormat) ?: continue
            entries[key] = uploaded
        }
    }

    /** Removes every color-space entry for [id] (sRGB and linear), returning the evicted textures. */
    fun remove(id: UUID): List<T> = TextureColorSpace.entries.mapNotNull { colorSpace ->
        entries.remove(DressingRoomTextureKey(id, colorSpace))
    }

    fun destroyAll(destroyTexture: (T) -> Unit) {
        for (tex in entries.values) {
            destroyTexture(tex)
        }
        entries.clear()
    }

    /** Drops entries without destroying GPU textures (CPU-only abandon). */
    fun clear() {
        entries.clear()
    }
}

/**
 * Computes the full mipmap chain level count `floor(log2(max(width, height))) + 1` for a 2D
 * texture. Non-positive or `1x1` dimensions return `1`.
 */
fun computeMipLevels(width: Int, height: Int): Int {
    val maxDim = maxOf(width, height)
    if (maxDim <= 1) return 1
    return 32 - Integer.numberOfLeadingZeros(maxDim)
}

/**
 * Returns `true` only for uncompressed color-renderable RGBA8 formats (`RGBA8`, `SRGB8_A8`) that
 * support GPU-side `Texture.generateMipmaps(engine)`. Block-compressed formats (ASTC/ETC2/EAC/DXT)
 * and depth/stencil formats must supply their own mip chains and must never invoke `generateMipmaps`.
 */
fun isUncompressedColorRenderableFormat(format: Texture.InternalFormat): Boolean = when (format) {
    Texture.InternalFormat.RGBA8,
    Texture.InternalFormat.SRGB8_A8,
    -> true

    else -> false
}

/** Resolved mip level count, Filament `Texture.Usage` mask, and GPU mipmap-generation flag. */
data class DressingRoomMipPlan(
    val levels: Int,
    val usage: Int,
    val generateMipmaps: Boolean,
)

/**
 * Resolves the safe mipmap allocation and generation plan for an [OfflineDressingRoomRenderer]
 * texture upload:
 * - Allocates the full `computeMipLevels(width, height)` chain with
 *   `Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE` and schedules `generateMipmaps(engine)`
 *   only when the texture has more than 1 level, uses an uncompressed color-renderable format, and
 *   both the backend policy ([allowGpuMipmapGeneration]) and driver probe ([formatMipmappable])
 *   permit GPU mipmap generation.
 * - Otherwise clamps to `levels = 1` with `Texture.Usage.DEFAULT` and `generateMipmaps = false`
 *   so `LINEAR_MIPMAP_LINEAR` samplers never read uninitialized mip levels.
 */
fun resolveDressingRoomMipPlan(
    width: Int,
    height: Int,
    internalFormat: Texture.InternalFormat,
    allowGpuMipmapGeneration: Boolean,
    formatMipmappable: Boolean,
): DressingRoomMipPlan {
    val fullLevels = computeMipLevels(width, height)
    val canGenerate = fullLevels > 1 &&
        isUncompressedColorRenderableFormat(internalFormat) &&
        allowGpuMipmapGeneration &&
        formatMipmappable
    return if (canGenerate) {
        DressingRoomMipPlan(
            levels = fullLevels,
            usage = Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE,
            generateMipmaps = true,
        )
    } else {
        DressingRoomMipPlan(
            levels = 1,
            usage = Texture.Usage.DEFAULT,
            generateMipmaps = false,
        )
    }
}

/**
 * Bounded, thread-safe pool of native-order direct [ByteBuffer] staging slabs for asynchronous
 * dressing room texture uploads.
 *
 * Callers check out a buffer with [acquire], fill it once, and hand exclusive ownership to
 * Filament's `Texture.setImage` with a `PixelBufferDescriptor` completion callback that invokes
 * [release]. Checked-out buffers are never mutated or re-issued until Filament fires the
 * completion callback, eliminating blocking `engine.flushAndWait` stalls while capping retained
 * native memory to [maxBuffers] entries and [maxTotalBytes] bytes.
 */
class DressingRoomStagingBufferPool(
    val maxBuffers: Int = DEFAULT_MAX_BUFFERS,
    val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val lock = Any()
    private val idleBuffers = ArrayDeque<ByteBuffer>()
    private var closed: Boolean = false

    var pooledBytes: Long = 0L
        private set
    var pooledCount: Int = 0
        private set
    var hitCount: Long = 0L
        private set
    var missCount: Long = 0L
        private set

    val isClosed: Boolean
        get() = synchronized(lock) { closed }

    /**
     * Checks out a cleared native-order direct [ByteBuffer] with capacity >= [minBytes] and
     * `limit()` set to [minBytes]. Picks the smallest sufficient idle buffer (best-fit) or
     * allocates a fresh direct buffer if none is available.
     */
    fun acquire(minBytes: Int): ByteBuffer {
        val needed = minBytes.coerceAtLeast(1)
        val reused: ByteBuffer? = synchronized(lock) {
            var bestIdx = -1
            var bestCap = Int.MAX_VALUE
            for (i in idleBuffers.indices) {
                val cap = idleBuffers[i].capacity()
                if (cap >= needed && cap < bestCap) {
                    bestCap = cap
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                val buf = idleBuffers.removeAt(bestIdx)
                pooledBytes = (pooledBytes - buf.capacity().toLong()).coerceAtLeast(0L)
                pooledCount = idleBuffers.size
                hitCount++
                buf
            } else {
                missCount++
                null
            }
        }
        val target = reused ?: ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder())
        val _ = target.clear()
        val _ = target.limit(needed)
        return target
    }

    /**
     * Returns [buffer] to the pool once Filament's `PixelBufferDescriptor` callback fires (or on
     * synchronous upload failure before Filament takes ownership). Drops non-direct, duplicate,
     * oversized, or post-[close] buffers and evicts oldest entries to enforce [maxBuffers] and
     * [maxTotalBytes].
     */
    fun release(buffer: ByteBuffer?) {
        if (buffer == null || !buffer.isDirect) return
        val cap = buffer.capacity().toLong()
        if (cap <= 0L) return
        synchronized(lock) {
            if (closed || maxBuffers <= 0 || cap > maxTotalBytes) return
            if (idleBuffers.any { it === buffer }) return
            while (idleBuffers.size >= maxBuffers || pooledBytes + cap > maxTotalBytes) {
                val evicted = idleBuffers.removeFirstOrNull() ?: break
                pooledBytes = (pooledBytes - evicted.capacity().toLong()).coerceAtLeast(0L)
            }
            if (idleBuffers.size >= maxBuffers || pooledBytes + cap > maxTotalBytes) {
                pooledCount = idleBuffers.size
                return
            }
            val _ = buffer.clear()
            idleBuffers.addLast(buffer)
            pooledBytes += cap
            pooledCount = idleBuffers.size
        }
    }

    /** Drops all idle pooled staging buffers (e.g. on memory trim) while keeping the pool usable. */
    fun clear() {
        synchronized(lock) {
            idleBuffers.clear()
            pooledBytes = 0L
            pooledCount = 0
        }
    }

    /**
     * Permanently closes the pool on renderer destroy, clearing all idle buffers and ensuring any
     * late Filament completion callbacks drop their buffers instead of re-retaining them.
     */
    fun close() {
        synchronized(lock) {
            closed = true
            idleBuffers.clear()
            pooledBytes = 0L
            pooledCount = 0
        }
    }

    companion object {
        const val DEFAULT_MAX_BUFFERS: Int = 8
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 8L * 1024L * 1024L
    }
}

/**
 * Returns only attachment local IDs present in [scene] that are actually renderable: non-mesh
 * prim/sculpt attachments or mesh attachments whose cached [LlMesh.Decoded] asset is loaded
 * with at least one face. Used to gate BoM classic-slot hiding identically to live `drawn.keys`.
 */
fun resolveReadyOfflineAttachmentIds(
    scene: SceneStore,
    attachmentLocalIds: Collection<Long>,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Set<Long> {
    if (attachmentLocalIds.isEmpty()) return emptySet()
    val ready = LinkedHashSet<Long>(attachmentLocalIds.size)
    for (localId in attachmentLocalIds) {
        val obj = scene.get(localId) ?: continue
        val sculpt = obj.sculpt
        if (sculpt != null && sculpt.kind == SculptKind.MESH) {
            val decoded = loadedMeshes[sculpt.assetId]
            if (decoded == null || decoded.faces.isEmpty()) continue
        }
        val _ = ready.add(localId)
    }
    return ready
}

/**
 * Pure-Kotlin classic system body face routing decision matching `WorldRenderer.refreshAvatarTextures`
 * and `WorldRenderer.instanceForWithLabel` for BoM hiding, `IMG_INVISIBLE`, and classic alpha wearables.
 */
data class OfflineClassicBodyFaceDecision(
    val skip: Boolean,
    val textureId: UUID?,
    val masked: Boolean,
    val cutoff: Float,
)

fun resolveOfflineClassicBodyFace(
    isBomHidden: Boolean,
    rawTextureId: UUID?,
    appearance: AvatarAppearanceState?,
    avatarObjectTextures: TextureEntry?,
    decodedTextures: Map<UUID, TextureData>,
): OfflineClassicBodyFaceDecision {
    if (isBomHidden) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
        )
    }
    val resolved = AvatarAppearanceResolver.resolveTexture(
        id = rawTextureId,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
    )
    if (resolved.isInvisible) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
        )
    }
    val texData = resolved.textureId?.let { decodedTextures[it] }
    if (texData?.isFullyTransparent == true) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
        )
    }
    return OfflineClassicBodyFaceDecision(
        skip = false,
        textureId = resolved.textureId,
        masked = texData?.hasAlpha == true,
        cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
    )
}

/**
 * Pure-Kotlin attachment face resolution matching `WorldRenderer.refreshTextures` and
 * `WorldRenderer.instanceForWithLabel` for BoM base/secondary PBR channels, `AlphaResolver`,
 * and Filament shader dispatch.
 */
data class OfflineAttachmentFaceDecision(
    val baseTextureId: UUID?,
    val normalTextureId: UUID?,
    val mrTextureId: UUID?,
    val occlusionTextureId: UUID?,
    val emissiveTextureId: UUID?,
    val effectiveAlpha: Float,
    val resolvedAlpha: ResolvedFaceAlpha,
    val shader: WorldRenderOptimization.FilamentFaceShader,
    val effectivePbr: ResolvedPbr? = null,
    val emissiveMask: Boolean = false,
    val legacyNormalUv: Boolean = false,
) {
    val isHidden: Boolean
        get() = shader == WorldRenderOptimization.FilamentFaceShader.HIDDEN
}

/**
 * Pure-Kotlin offline legacy Blinn-Phong material lookup matching `WorldRenderer`'s
 * `FaceAppearance.materialId` resolution against the snapshot's embedded [LegacyMaterial] map.
 */
fun resolveOfflineAttachmentLegacyMaterial(
    faceApp: FaceAppearance,
    legacyMaterials: Map<UUID, LegacyMaterial>,
): LegacyMaterial? {
    val matId = faceApp.materialId
    if (matId == FaceAppearance.NULL_ID) return null
    return legacyMaterials[matId]
}

/**
 * Pure-Kotlin offline PBR material resolution matching `WorldRenderer.resolvePbrNoFetch`:
 * merges cached base [GltfMaterial] assets with per-face overrides hydrated in [scene],
 * returning a [ResolvedPbr] whenever either a cached base material or a per-face override exists.
 */
fun resolveOfflineAttachmentPbr(
    obj: SimObject,
    faceIdx: Int,
    scene: SceneStore,
    materials: Map<UUID, GltfMaterial>,
): ResolvedPbr? {
    val matId = obj.materialIds.getOrNull(faceIdx)?.takeUnless { it == FaceAppearance.NULL_ID }
    val gltf = matId?.let { materials[it] }
    val override = scene.overridesFor(obj.localId)?.get(faceIdx)
    if (gltf == null && override == null) return null
    return ResolvedPbr.resolve(gltf, override)
}

/**
 * Partitioned rigged mesh skins for an offline dressing room scene, separating avatar
 * attachment skins from per-root Animesh skins so Animesh joint overrides do not warp
 * the avatar skeleton.
 */
data class OfflineRiggedSkinPartition(
    val avatarSkins: Map<Long, List<LlMesh.MeshSkin>>,
    val animeshSkins: Map<Long, List<LlMesh.MeshSkin>>,
) {
    val isEmpty: Boolean
        get() = avatarSkins.isEmpty() && animeshSkins.isEmpty()
}

/**
 * Pure-Kotlin rigged skin partitioning matching `WorldRenderer.syncAvatarJointOverrides`:
 * routes Animesh linkset skins (including child prims whose root carries [SimObject.isAnimesh])
 * into [OfflineRiggedSkinPartition.animeshSkins] keyed by the Animesh root's localId, while
 * keeping non-Animesh rigged attachment skins under [avatarLocalId].
 */
fun partitionOfflineRiggedSkins(
    scene: SceneStore,
    avatarLocalId: Long,
    attachmentLocalIds: List<Long>,
    meshes: Map<UUID, LlMesh.Decoded>,
): OfflineRiggedSkinPartition {
    if (meshes.isEmpty() || attachmentLocalIds.isEmpty()) {
        return OfflineRiggedSkinPartition(emptyMap(), emptyMap())
    }
    val avatarCandidates = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
    val animeshCandidates = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
    for (localId in attachmentLocalIds) {
        val obj = scene.get(localId) ?: continue
        val sculpt = obj.sculpt ?: continue
        if (sculpt.kind != SculptKind.MESH) continue
        val skin = meshes[sculpt.assetId]?.skin ?: continue
        val candidate = SharedAvatarPoseCoordinator.createRiggedSkinCandidate(scene, localId, skin)
        val animeshRoot = scene.animeshRoot(obj)
        if (animeshRoot != null) {
            val _ = animeshCandidates.getOrPut(animeshRoot.localId) { ArrayList() }.add(candidate)
        } else {
            val _ = avatarCandidates.getOrPut(avatarLocalId) { ArrayList() }.add(candidate)
        }
    }
    return OfflineRiggedSkinPartition(
        avatarSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(avatarCandidates),
        animeshSkins = SharedAvatarPoseCoordinator.sortRiggedSkins(animeshCandidates),
    )
}

/**
 * Pure-Kotlin skinning target and world-space placement for an attachment in the offline
 * dressing room, matching `WorldRenderer`'s live Animesh, rigged-attachment, and rigid
 * attachment routing.
 */
data class OfflineAttachmentPlacement(
    val rigOwnerLocalId: Long,
    val isRiggedAnimesh: Boolean,
    val fallbackScaleZ: Float,
    val position: Vec3,
    val rotation: Quat,
    val scale: Vec3,
)

fun resolveOfflineAttachmentPlacement(
    avatarObj: SimObject,
    obj: SimObject,
    scene: SceneStore,
    isRigged: Boolean,
    avatarFallbackScaleZ: Float,
    attachmentTransform: (
        avatar: SimObject,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        attachRoot: SimObject,
        member: SimObject,
        scene: SceneStore,
        isRigged: Boolean,
        isAnimesh: Boolean,
    ) -> Triple<Vec3, Quat, Vec3>?,
): OfflineAttachmentPlacement {
    val animeshRoot = scene.animeshRoot(obj)
    val isRiggedAnimesh = isRigged && animeshRoot != null
    val rigOwnerLocalId = if (isRiggedAnimesh) animeshRoot.localId else avatarObj.localId
    val effectiveFallbackScaleZ = if (isRiggedAnimesh) {
        animeshRoot.scale.z.takeIf { it.isFinite() && it > 0f }
            ?: obj.scale.z.takeIf { it.isFinite() && it > 0f }
            ?: avatarFallbackScaleZ
    } else {
        avatarFallbackScaleZ
    }
    val attachRoot = scene.attachmentRoot(obj) ?: obj
    val resolved = attachmentTransform(
        avatarObj,
        Vec3.ZERO,
        Quat.IDENTITY,
        attachRoot,
        obj,
        scene,
        isRigged,
        isRiggedAnimesh,
    )
    val defaultPos = if (isRigged && !isRiggedAnimesh) Vec3.ZERO else obj.position
    val defaultRot = if (isRigged && !isRiggedAnimesh) Quat.IDENTITY else obj.rotation
    val defaultScale = if (isRigged) Vec3(1f, 1f, 1f) else obj.scale
    return OfflineAttachmentPlacement(
        rigOwnerLocalId = rigOwnerLocalId,
        isRiggedAnimesh = isRiggedAnimesh,
        fallbackScaleZ = effectiveFallbackScaleZ,
        position = resolved?.first ?: defaultPos,
        rotation = resolved?.second ?: defaultRot,
        scale = resolved?.third ?: defaultScale,
    )
}

fun resolveOfflineAttachmentFace(
    faceApp: FaceAppearance,
    pbr: ResolvedPbr?,
    appearance: AvatarAppearanceState?,
    avatarObjectTextures: TextureEntry?,
    decodedTextures: Map<UUID, TextureData>,
    allowLit: Boolean = true,
    bakedSlotTextures: Map<Int, UUID> = emptyMap(),
    legacyMaterial: LegacyMaterial? = null,
    allowLitRefraction: Boolean = false,
): OfflineAttachmentFaceDecision {
    val localBomOverride: ((Int) -> UUID?)? = if (bakedSlotTextures.isEmpty()) {
        null
    } else {
        { slot -> bakedSlotTextures[slot] }
    }
    val faceTexId = if (faceApp.hasTexture) faceApp.textureId else null
    val rawBaseTextureId = effectiveBaseColorTexture(pbr, faceTexId, null)
    val resolvedBase = AvatarAppearanceResolver.resolveTexture(
        id = rawBaseTextureId,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val baseTexData = resolvedBase.textureId?.let { decodedTextures[it] }
    val effectiveAlpha = if (pbr != null) {
        (faceApp.color.getOrElse(3) { 1f } * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
    } else {
        faceApp.color.getOrElse(3) { 1f }.coerceIn(0f, 1f)
    }
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = resolvedBase.isInvisible,
        faceAlpha = effectiveAlpha,
        isBom = resolvedBase.isBom,
        textureHasAlpha = baseTexData?.hasAlpha == true,
        textureFullyTransparent = baseTexData?.isFullyTransparent == true,
        pbrAlphaMode = pbr?.alphaMode,
        pbrAlphaCutoff = pbr?.alphaCutoff ?: CLASSIC_ALPHA_MASK_CUTOFF,
        legacyAlphaMode = legacyMaterial?.diffuseAlphaMode,
        legacyAlphaCutoff = legacyMaterial?.normalizedAlphaCutoff ?: 0f,
    )
    val shader = WorldRenderOptimization.selectFilamentFaceShader(
        resolvedAlpha = resolvedAlpha,
        fullbright = faceApp.fullbright,
        glow = faceApp.glow,
        hud = false,
        allowLitBlend = true,
        allowLit = allowLit,
        isUnlit = pbr?.unlit == true,
        transmissionFactor = pbr?.transmissionFactor ?: 0f,
        allowLitRefraction = allowLitRefraction,
    )
    val rawNormalId = resolveEffectiveNormalTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val normalId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawNormalId,
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val rawMrId = resolveEffectiveMrOrSpecTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val mrId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawMrId,
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val occlusionId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = pbr?.textures?.get(TextureSlot.OCCLUSION),
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val emissiveId = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = pbr?.textures?.get(TextureSlot.EMISSIVE),
        hasOwnerAvatar = true,
        state = appearance,
        avatarObjectTextures = avatarObjectTextures,
        localBomOverride = localBomOverride,
    )
    val effectivePbr = pbr ?: legacyMaterial?.toDielectricPbr()
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val legacyNormalUv = normalId != null && resolveLegacyNormalUv(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    return OfflineAttachmentFaceDecision(
        baseTextureId = resolvedBase.textureId,
        normalTextureId = normalId,
        mrTextureId = mrId,
        occlusionTextureId = occlusionId,
        emissiveTextureId = emissiveId,
        effectiveAlpha = effectiveAlpha,
        resolvedAlpha = resolvedAlpha,
        shader = shader,
        effectivePbr = effectivePbr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
    )
}

private const val CLASSIC_ALPHA_MASK_CUTOFF = 0.5f

/**
 * Viewport-facing contract implemented by [OfflineDressingRoomRenderer] so
 * `OfflineDressingRoomSheet` can be unit-tested in Robolectric without loading native
 * Filament libraries.
 */
interface DressingRoomViewportRenderer :
    RenderMemoryTrimmable,
    GpuCacheInvalidatable {
    fun attach(surfaceView: SurfaceView)

    fun updateSettings(settings: DressingRoomRenderSettings)

    fun updateCamera(next: DressingRoomCameraState)

    fun setPosePreset(preset: DressingRoomPosePreset)

    fun setLightingPreset(preset: DressingRoomLightingPreset)

    fun capturePortraitBitmap(onResult: (Bitmap?) -> Unit)

    fun destroy()
}

/**
 * Lightweight standalone Filament 3D renderer for the Offline Companion Hub dressing room.
 *
 * Modeled on [PlanetRenderer]:
 * - Creates its own memory-budgeted Filament [Engine] via [FilamentEngineConfigFactory] with
 *   [FilamentEngineWorkload.DRESSING_ROOM] and software OpenGL ES hardening flags.
 * - Populates an isolated offline [SceneStore] from [OutfitAppearanceSnapshot], resolves cached
 *   meshes, textures, and glTF PBR materials solely from [AssetCacheManager], and drives skeletal
 *   skinning, `VisualParams` morphs, `selfPoserOverrides`, and BoM slot hiding via [AvatarRenderer].
 * - Releases every native Filament resource deterministically in [destroy].
 */
class OfflineDressingRoomRenderer(
    private val context: Context,
    private val snapshot: OutfitAppearanceSnapshot,
    private val gridKey: String,
    private val assetCacheManager: AssetCacheManager,
    deviceTier: DeviceTier,
    private val memoryBudgetProfile: MemoryBudgetProfile,
    requestedFilamentApi: FilamentBackendApi = FilamentBackendApi.OPENGL_ES,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    settings: DressingRoomRenderSettings = DressingRoomRenderSettings(),
    private val gridCacheKeyResolver: (String) -> String = GridCacheKey::sanitize,
    private val onAssetsLoaded: (DressingRoomAssetAudit) -> Unit = {},
) : SurfaceHolder.Callback,
    Choreographer.FrameCallback,
    DressingRoomViewportRenderer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var deviceTier: DeviceTier = deviceTier

    @Volatile
    private var destroyed = false

    @Volatile
    internal var teardownAbandoned: Boolean = false

    @Volatile
    private var cameraState: DressingRoomCameraState = DressingRoomCameraState.reset()

    @Volatile
    private var posePreset: DressingRoomPosePreset = DressingRoomPosePreset.NEUTRAL

    @Volatile
    private var lightingPreset: DressingRoomLightingPreset = DressingRoomLightingPreset.SOFT_STUDIO

    private val pendingTrim = PendingTrimSignal()
    private val pendingGpuCacheFlush = PendingGpuCacheFlushSignal()
    private val pendingGpuCacheFlushDrainScheduled = AtomicBoolean(false)
    private val pendingGpuCacheFlushDrainRunnable: Runnable = Runnable {
        pendingGpuCacheFlushDrainScheduled.set(false)
        if (!destroyed) {
            drainPendingGpuCacheFlush(fromStoppedHandler = true)
        }
    }
    private val pendingDeviceTier = PendingDeviceTierSignal()
    private val displayPowerMonitor = DevicePowerDisplayMonitor(context)
    private val pacingCoordinator = SharedFramePacingCoordinator(deviceTier = deviceTier)
    private val surfaceFrameRateApplier = SharedSurfaceFrameRateApplier()
    private val performanceHintController = RenderPerformanceHintController.create(context)

    @Volatile
    private var currentSettings: DressingRoomRenderSettings = settings

    @Volatile
    private var viewQualityDirty: Boolean = true

    @Volatile
    private var vsyncDirty: Boolean = true

    private var appliedCoreLitMaterialGeneration: Int = -1

    private val frameScheduler = DressingRoomFrameScheduler(
        postFrameCallback = { Choreographer.getInstance().postFrameCallback(this) },
        removeFrameCallback = { Choreographer.getInstance().removeFrameCallback(this) },
    )

    private val trimDispatcher = RenderThreadTrimDispatcher(
        pendingTrim = pendingTrim,
        mainHandler = mainHandler,
        isStarted = { frameScheduler.isFrameCallbackScheduled },
        isDestroyed = { destroyed },
        onDrainStopped = { drainPendingTrim(fromStoppedHandler = true) },
    )

    private val engineInitResult: FilamentEngineInitResult<Engine> = createFilamentEngineWithFallback(
        requestedApi = requestedFilamentApi,
        createEngine = { api ->
            FilamentEngineConfigFactory.createEngine(
                api = api,
                deviceTier = deviceTier,
                memoryBudgetProfile = memoryBudgetProfile,
                workload = FilamentEngineWorkload.DRESSING_ROOM,
                isSoftwareOpenGlEs = api == FilamentBackendApi.OPENGL_ES &&
                    !RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false),
            )
        },
        onVulkanInitFailed = { t ->
            RenderBackendProbe.recordVulkanInitFailureAutoFallback(
                context = context,
                filamentApiPreference = filamentApiPreference,
                error = t,
            )
            Log.w(TAG, "Filament Vulkan init failed in OfflineDressingRoomRenderer; falling back to OpenGL ES", t)
        },
        isAsynchronousModeEnabled = { engine -> engine.isAsynchronousModeEnabled() },
    )
    private val engine: Engine = engineInitResult.engine
    val activeFilamentApi: FilamentBackendApi = engineInitResult.activeApi
    val vulkanFallbackReason: RenderFallbackReason? = engineInitResult.fallbackReason
    val isAsynchronousModeEnabled: Boolean = engineInitResult.asynchronousModeEnabled

    private val postProcessingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isPostProcessingSupportedOnOpenGlEs(context, allowEglProbe = false)

    private val litMaterialSupported: Boolean = postProcessingSupported

    private var renderProfile: DressingRoomRenderProfile = resolveDressingRoomRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = settings.batterySaverEnabled,
    )
    private var appliedRenderProfile: DressingRoomRenderProfile? = null
    private val dynResOptions = View.DynamicResolutionOptions()

    private val offlineScene = SceneStore()
    private val hydrated: HydratedOfflineAvatar = snapshot.hydrateIntoScene(offlineScene)
    private val avatarRenderer = AvatarRenderer(engine = engine, animFetcher = null, sharedPool = null)

    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var view: View? = null
    private var cameraEntity: Int = 0
    private var camera: Camera? = null
    private var materials: Materials? = null
    private var colorGrading: ColorGrading? = null
    private val lightingRig = OfflineStudioLightingRig()
    private val shadowCatcherFloor = OfflineStudioShadowCatcherFloor(
        context = context,
        sizeMeters = OfflineStudioShadowCatcherFloor.DRESSING_ROOM_FLOOR_SIZE_METERS,
        initialFloorZ = resolveDressingRoomShadowFloorZ(DEFAULT_AVATAR_HEIGHT),
    )

    private val supportsSrgbTextureUpload: Boolean = runCatching {
        Texture.isTextureFormatSupported(engine, Texture.InternalFormat.SRGB8_A8)
    }.getOrDefault(false)
    private val allowGpuMipmapGeneration: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)
    private val stagingBufferPool = DressingRoomStagingBufferPool()
    private val uploadedTextures = DressingRoomTextureCache<Texture>(supportsSrgbTextureUpload)
    private val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
    private val trimCoordinator = DressingRoomTrimCoordinator(uploadedTextures, textureBudgetController)
    private val drawnEntities = ArrayList<Int>()
    private val drawnFaces = ArrayList<GpuFace>()

    @Volatile
    private var decodedAssets: OfflineDecodedOutfitAssets? = null
    private var decodedTextureMetadata: Map<UUID, TextureData> = emptyMap()
    private var loadJob: Job? = null

    @Volatile
    private var attachedSurface: SurfaceView? = null
    private var attachedHolder: SurfaceHolder? = null
    private var width: Int = 1
    private var height: Int = 1
    private var lastFrameNs: Long = 0L

    private val pendingSwapChainDrainRunnable: Runnable = Runnable {
        if (!destroyed) {
            swapChainCoordinator.drainPending()
        }
    }
    private val swapChainCoordinator: SwapChainLifecycleCoordinator<SwapChain> = SwapChainLifecycleCoordinator(
        flushAndWait = { timeoutNanos -> engine.flushAndWait(timeoutNanos) },
        destroySwapChain = { sc -> engine.destroySwapChain(sc) },
        scheduleDeferredDrain = { delayMs ->
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
            val _ = mainHandler.postDelayed(pendingSwapChainDrainRunnable, delayMs)
        },
        cancelDeferredDrain = {
            mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        },
    )

    init {
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        applyStudioCameraExposure(camera)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
        )
        displayPowerMonitor.updateAppBatterySaver(currentSettings.batterySaverEnabled)
        view?.apply {
            this.scene = this@OfflineDressingRoomRenderer.scene
            this.camera = this@OfflineDressingRoomRenderer.camera
            isPostProcessingEnabled = postProcessingSupported
            isScreenSpaceRefractionEnabled = renderProfile.screenSpaceRefractionEnabled
            if (postProcessingSupported) {
                colorGrading = ColorGrading.Builder()
                    .toneMapper(ToneMapper.ACES())
                    .build(engine)
                this.colorGrading = this@OfflineDressingRoomRenderer.colorGrading
            }
        }
        val _ = syncViewQuality()
        applyStudioLighting(lightingPreset)
        avatarRenderer.selfPoserOverrides = posePreset.resolveBoneOverrides()
        val _ = loadScope.launch(Dispatchers.Main) {
            displayPowerMonitor.telemetry.drop(1).collect { telemetry ->
                if (!destroyed) {
                    val qualityChanged = syncVSyncAndDisplayInfo(telemetry)
                    if (qualityChanged) {
                        frameScheduler.markViewQualityDirty()
                    }
                }
            }
        }
        startOfflineAssetLoad()
    }

    private fun startOfflineAssetLoad() {
        loadJob?.cancel()
        val budget = DressingRoomTextureBudget.forDeviceTier(deviceTier)
        loadJob = loadScope.launch {
            val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = gridKey,
                assetCacheManager = assetCacheManager,
                maxTextureDim = budget.maxTextureDim,
                maxSourcePixels = budget.maxSourcePixels,
                maxDecodedBytes = budget.maxDecodedBytes,
                gridCacheKeyResolver = gridCacheKeyResolver,
            )
            withContext(Dispatchers.Main) {
                if (destroyed) return@withContext
                uploadCachedTextures(loaded)
                trimCoordinator.onTexturesUploaded()
                decodedTextureMetadata = loaded.textures.mapValues { (_, texData) ->
                    TextureData(
                        width = texData.width,
                        height = texData.height,
                        hasAlpha = texData.hasAlpha,
                        levels = emptyList(),
                        isFullyTransparent = texData.isFullyTransparent,
                        isTopDown = texData.isTopDown,
                    )
                }
                decodedAssets = loaded.withoutTextureBuffers()
                registerRiggedJointOverrides(loaded.meshes)
                frameScheduler.markSceneDirty()
                onAssetsLoaded(loaded.audit)
            }
        }
    }

    override fun trimMemory(tier: MemoryTrimTier) {
        trimDispatcher.requestTrim(tier)
    }

    override fun invalidateGpuCaches(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        flushMedia: Boolean,
    ) {
        if (destroyed) return
        pendingGpuCacheFlush.request(
            flushTextures = flushTextures,
            flushGeometry = flushGeometry,
            flushMedia = flushMedia,
        )
        if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
    }

    private fun scheduleStoppedGpuCacheFlushDrain() {
        if (!destroyed && pendingGpuCacheFlushDrainScheduled.compareAndSet(false, true)) {
            val _ = mainHandler.post(pendingGpuCacheFlushDrainRunnable)
        }
    }

    override fun applyDeviceTier(tier: DeviceTier) {
        if (destroyed) return
        pendingDeviceTier.request(tier)
        if (!frameScheduler.isFrameCallbackScheduled) {
            val _ = mainHandler.post {
                if (!destroyed) {
                    drainPendingDeviceTier()
                    if (!frameScheduler.isFrameCallbackScheduled) {
                        val _ = syncVSyncAndDisplayInfo()
                    }
                }
            }
        }
    }

    override fun updateSettings(settings: DressingRoomRenderSettings) {
        if (destroyed || settings == currentSettings) return
        val vsyncChanged = settings.vsyncMode != currentSettings.vsyncMode ||
            settings.batterySaverEnabled != currentSettings.batterySaverEnabled ||
            settings.frameRateCap != currentSettings.frameRateCap
        currentSettings = settings
        displayPowerMonitor.updateAppBatterySaver(settings.batterySaverEnabled)
        viewQualityDirty = true
        if (vsyncChanged) {
            val _ = pacingCoordinator.resetLoadState()
            vsyncDirty = true
        }
        frameScheduler.markViewQualityDirty()
        if (!frameScheduler.isFrameCallbackScheduled) {
            val _ = mainHandler.post {
                if (!destroyed && !frameScheduler.isFrameCallbackScheduled) {
                    val _ = syncVSyncAndDisplayInfo()
                }
            }
        }
    }

    private fun drainPendingDeviceTier() {
        val nextTier = pendingDeviceTier.consume() ?: return
        if (nextTier == deviceTier) return
        val previousTier = deviceTier
        deviceTier = nextTier
        val previousCoreLitGeneration = materials?.coreLitMaterialGeneration
        materials?.updateDeviceTier(nextTier)
        val coreLitSwapped = materials?.let { mats ->
            previousCoreLitGeneration != null && mats.coreLitMaterialGeneration != previousCoreLitGeneration
        } == true
        val _ = pacingCoordinator.updateDeviceTier(nextTier)
        val _ = pacingCoordinator.resetLoadState()
        viewQualityDirty = true
        vsyncDirty = true
        val evictedTextures = textureBudgetController.enforceTierCap(
            deviceTier = nextTier,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room tier-cap eviction ($nextTier); deferring texture teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
        )
        if (evictedTextures > 0 || coreLitSwapped) {
            reclaimUnusedRetiredMaterials()
        }
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        frameScheduler.markViewQualityDirty()
        if (evictedTextures > 0 || coreLitSwapped) {
            frameScheduler.markSceneDirty()
        }
        if (upgraded && swapChainCoordinator.windowSwapChain != null && loadJob?.isActive != true) {
            startOfflineAssetLoad()
        }
    }

    private fun drainPendingTrim(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val tier = pendingTrim.consumeTier() ?: return
        val completed = trimCoordinator.executeTrim(
            tier = tier,
            nonEssentialPbrTextureIds = decodedAssets?.nonEssentialPbrTextureIds.orEmpty(),
            fromStoppedHandler = fromStoppedHandler,
            isFrameCallbackScheduled = frameScheduler.isFrameCallbackScheduled,
            clearDrawnScene = ::clearDrawnScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room memory trim ($tier); deferring GPU teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = { aggressive ->
                materials?.trimCaches(aggressive)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            markSceneDirty = {
                frameScheduler.markSceneDirty()
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
        )
        if (!completed) {
            val _ = trimDispatcher.scheduleRetry(tier)
        } else {
            trimDispatcher.resetRetries()
        }
    }

    private fun drainPendingGpuCacheFlush(fromStoppedHandler: Boolean = false) {
        if (destroyed) return
        val request = pendingGpuCacheFlush.consume() ?: return
        val completed = trimCoordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            cancelAssetLoad = {
                loadJob?.cancel()
                loadJob = null
            },
            clearDrawnScene = ::clearDrawnScene,
            flushAndWait = {
                flushFilamentEngineBounded(
                    timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    onTimeout = { waitedNanos ->
                        Log.w(
                            TAG,
                            "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room GPU cache flush; deferring teardown",
                        )
                    },
                )
            },
            onBeforeDestroyTexture = { tex ->
                materials?.onBeforeDestroyTexture(tex, null)
            },
            destroyTexture = { tex ->
                engine.destroyTexture(tex)
            },
            trimMaterials = {
                materials?.trimCaches(aggressive = false)
            },
            reclaimRetiredMaterials = {
                reclaimUnusedRetiredMaterials()
            },
            clearDecodedAssets = {
                decodedTextureMetadata = emptyMap()
                decodedAssets = null
            },
            markSceneDirty = {
                if (!fromStoppedHandler || frameScheduler.isFrameCallbackScheduled) {
                    frameScheduler.markSceneDirty()
                }
            },
            clearStagingPool = {
                stagingBufferPool.clear()
            },
        )
        if (!completed) {
            pendingGpuCacheFlush.request(
                flushTextures = request.flushTextures,
                flushGeometry = request.flushGeometry,
                flushMedia = request.flushMedia,
            )
        }
    }

    private fun syncViewQuality(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ): Boolean {
        val v = view ?: return false
        val powerState = telemetry.powerState
        val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = currentSettings.batterySaverEnabled,
            powerState = powerState,
        )
        val nextProfile = resolveDressingRoomRenderProfile(
            deviceTier = deviceTier,
            postProcessingSupported = postProcessingSupported,
            batterySaverEnabled = effectiveBatterySaver,
            thermalTier = powerState.thermalTier,
            gameMode = powerState.gameMode,
        )
        val previousProfile = appliedRenderProfile
        renderProfile = nextProfile
        val profileChanged = previousProfile != nextProfile
        if (!viewQualityDirty && !profileChanged) return false
        viewQualityDirty = false
        appliedRenderProfile = nextProfile

        v.isScreenSpaceRefractionEnabled = nextProfile.screenSpaceRefractionEnabled
        v.antiAliasing = if (nextProfile.antiAliasingEnabled) {
            View.AntiAliasing.FXAA
        } else {
            View.AntiAliasing.NONE
        }
        applyFilamentViewBufferAndDithering(
            view = v,
            hdrColorBufferQuality = nextProfile.hdrColorBufferQuality,
            dithering = nextProfile.dithering,
        )
        val resProfile = nextProfile.resolutionProfile
        dynResOptions.enabled = resProfile.enabled
        dynResOptions.minScale = resProfile.minScale
        dynResOptions.maxScale = resProfile.maxScale
        dynResOptions.quality = if (resProfile.highQualityUpscaling) View.QualityLevel.MEDIUM else View.QualityLevel.LOW
        v.dynamicResolutionOptions = dynResOptions
        applyStudioViewShadowAndSsao(
            view = v,
            shadowsEnabled = nextProfile.shadowsEnabled,
            ssaoEnabled = nextProfile.ssaoEnabled,
            ssaoResolution = nextProfile.ssaoResolution,
            ssaoQuality = nextProfile.ssaoQuality,
        )
        lightingRig.setKeyLightShadows(
            engine = engine,
            enabled = nextProfile.shadowsEnabled,
            shadowMapSize = nextProfile.shadowMapSize,
            shadowFarMeters = DRESSING_ROOM_SHADOW_FAR_METERS,
        )
        shadowCatcherFloor.setVisible(
            engine = engine,
            scene = scene,
            visible = nextProfile.shadowsEnabled,
        )
        val _ = materials?.setAnisotropy(nextProfile.anisotropyLevel)
        if (
            previousProfile != null &&
            previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled
        ) {
            frameScheduler.markSceneDirty()
        }
        return profileChanged
    }

    private fun syncVSyncAndDisplayInfo(
        telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
    ): Boolean {
        val r = renderer ?: return false
        val settings = currentSettings
        val telemetryChanged = telemetry != pacingCoordinator.appliedDisplayTelemetry
        val qualityChanged = if (telemetryChanged || viewQualityDirty) {
            syncViewQuality(telemetry)
        } else {
            false
        }
        val forceSync = vsyncDirty
        val effectiveFrameRateCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
            userFrameRateCap = settings.frameRateCap,
            capTo30Fps = renderProfile.capTo30Fps,
        )
        val sync = pacingCoordinator.syncDisplayTelemetry(
            telemetry = telemetry,
            vsyncMode = settings.vsyncMode,
            frameRateCap = effectiveFrameRateCap,
            batterySaverEnabled = settings.batterySaverEnabled,
            forceSync = forceSync,
        )
        vsyncDirty = false
        if (sync.displayInfoDirty) {
            r.displayInfo = Renderer.DisplayInfo(
                telemetry.refreshRateHz,
                telemetry.presentationDeadlineNanos,
                telemetry.appVsyncOffsetNanos,
            )
        }
        if (sync.vsyncDirty) {
            val decision = sync.decision
            r.frameRateOptions = Renderer.FrameRateOptions(
                decision.headRoomRatio,
                decision.scaleRate,
                decision.historySize,
                decision.vsyncInterval,
            )
            surfaceFrameRateApplier.apply(attachedHolder?.surface, decision)
            performanceHintController.updateTargetFps(decision.targetFps)
        }
        if (sync.preferPowerEfficiencyChanged || forceSync) {
            performanceHintController.setPreferPowerEfficiency(sync.preferPowerEfficiency)
        }
        return qualityChanged
    }

    override fun attach(surfaceView: SurfaceView) {
        if (destroyed) return
        if (attachedSurface === surfaceView) return
        SurfaceCallbackPolicy.attach(
            previousSurface = attachedSurface,
            newSurface = surfaceView,
            holderOf = { it.holder },
            removeCallback = { it.removeCallback(this) },
            addCallback = { it.addCallback(this) },
            onReplaceSurface = {
                surfaceFrameRateApplier.reset()
                val _ = pacingCoordinator.resetOnLifecycleTransition(
                    resetRenderedTimestamp = false,
                    resetLoadState = true,
                )
                frameScheduler.onSurfaceDestroyed()
                swapChainCoordinator.onSurfaceDestroyed()
                trimDispatcher.onStopped()
                if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
                    scheduleStoppedGpuCacheFlushDrain()
                }
            },
            onAttachSurface = { nextSurfaceView ->
                attachedSurface = nextSurfaceView
                attachedHolder = nextSurfaceView.holder
                displayPowerMonitor.start(nextSurfaceView.display)
                vsyncDirty = true
            },
        )
        val holder = surfaceView.holder
        val surface = holder.surface
        if (surface != null && surface.isValid) {
            width = surfaceView.width.coerceAtLeast(1)
            height = surfaceView.height.coerceAtLeast(1)
            recreateSwapChain(holder)
        }
        frameScheduler.onStarted()
    }

    override fun updateCamera(next: DressingRoomCameraState) {
        if (cameraState == next) return
        cameraState = next
        frameScheduler.markCameraDirty()
    }

    override fun setPosePreset(preset: DressingRoomPosePreset) {
        if (posePreset == preset) return
        posePreset = preset
        avatarRenderer.selfPoserOverrides = preset.resolveBoneOverrides()
        frameScheduler.markPoseDirty()
    }

    override fun setLightingPreset(preset: DressingRoomLightingPreset) {
        if (lightingPreset == preset) return
        lightingPreset = preset
        frameScheduler.markLightingDirty()
    }

    /**
     * Captures a portrait [Bitmap] from the active 3D [SurfaceView] via [PixelCopy] without
     * blocking the main thread. Ensures at least one frame renders before capture even when
     * the renderer is idle. Invokes [onResult] with `null` if the surface is not ready.
     */
    override fun capturePortraitBitmap(onResult: (Bitmap?) -> Unit) {
        val surfaceView = attachedSurface
        val surface = surfaceView?.holder?.surface
        if (destroyed || !frameScheduler.started || surfaceView == null || surface == null || !surface.isValid || width <= 1 || height <= 1) {
            onResult(null)
            return
        }
        executePixelCopyCapture(onResult)
    }

    private fun executePixelCopyCapture(onResult: (Bitmap?) -> Unit) {
        val surfaceView = attachedSurface
        val surface = surfaceView?.holder?.surface
        if (destroyed || surfaceView == null || surface == null || !surface.isValid || width <= 1 || height <= 1) {
            onResult(null)
            return
        }
        // Ensure a valid frame is rendered to the surface before PixelCopy runs, even when idle.
        renderFrameForCapture(System.nanoTime())
        val bitmap = runCatching {
            createBitmap(width, height)
        }.getOrNull()
        if (bitmap == null) {
            onResult(null)
            return
        }
        runCatching {
            PixelCopy.request(
                surfaceView,
                bitmap,
                { code ->
                    if (code == PixelCopy.SUCCESS) {
                        onResult(bitmap)
                    } else {
                        bitmap.recycle()
                        onResult(null)
                    }
                },
                mainHandler,
            )
        }.onFailure {
            bitmap.recycle()
            onResult(null)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        displayPowerMonitor.start(attachedSurface?.display)
        surfaceFrameRateApplier.reset()
        vsyncDirty = true
        recreateSwapChain(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        view?.viewport = Viewport(0, 0, this.width, this.height)
        updateProjection()
        displayPowerMonitor.updateDisplay(attachedSurface?.display)
        vsyncDirty = true
        frameScheduler.markSurfaceDirty()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
        displayPowerMonitor.stop()
        surfaceFrameRateApplier.reset()
        val _ = pacingCoordinator.resetOnLifecycleTransition(resetRenderedTimestamp = false, resetLoadState = true)
        frameScheduler.onSurfaceDestroyed()
        swapChainCoordinator.onSurfaceDestroyed()
        trimDispatcher.onStopped()
        if (pendingGpuCacheFlush.isPending && !frameScheduler.isFrameCallbackScheduled) {
            scheduleStoppedGpuCacheFlushDrain()
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        if (swapChainCoordinator.hasPendingDestroy) {
            swapChainCoordinator.drainPending()
        }
        if (pendingTrim.isPending) {
            drainPendingTrim(fromStoppedHandler = false)
        }
        if (pendingGpuCacheFlush.isPending) {
            drainPendingGpuCacheFlush(fromStoppedHandler = false)
        }
        drainPendingDeviceTier()
        val _ = syncVSyncAndDisplayInfo()
        val sc = swapChainCoordinator.windowSwapChain
        val r = renderer
        val v = view
        if (sc == null || r == null || v == null) {
            frameScheduler.onSurfaceDestroyed()
            return
        }
        val _ = trimCoordinator.reloadEvictedTexturesIfNeeded(
            hasValidSwapChain = true,
            isLoadRunning = loadJob?.isActive == true,
            startAssetLoad = ::startOfflineAssetLoad,
        )
        val _ = frameScheduler.onDoFrame(
            frameTimeNanos = frameTimeNanos,
            vsyncDecision = pacingCoordinator.currentVSyncDecision,
        ) { needLighting, needPose, needScene, needCamera, needSurface ->
            renderSingleFrame(
                frameTimeNanos = frameTimeNanos,
                sc = sc,
                r = r,
                v = v,
                needLighting = needLighting,
                needPose = needPose,
                needScene = needScene,
                needCamera = needCamera || needSurface,
            )
        }
    }

    private fun renderFrameForCapture(frameTimeNanos: Long) {
        if (destroyed) return
        val sc = swapChainCoordinator.windowSwapChain ?: return
        val r = renderer ?: return
        val v = view ?: return
        val _ = frameScheduler.renderForCapture(frameTimeNanos) { needLighting, needPose, needScene, _, _ ->
            renderSingleFrame(
                frameTimeNanos = frameTimeNanos,
                sc = sc,
                r = r,
                v = v,
                needLighting = needLighting,
                needPose = needPose,
                needScene = needScene,
                needCamera = true,
            )
        }
    }

    private fun renderSingleFrame(
        frameTimeNanos: Long,
        sc: SwapChain,
        r: Renderer,
        v: View,
        needLighting: Boolean,
        needPose: Boolean,
        needScene: Boolean,
        needCamera: Boolean,
    ): Boolean {
        val workStartNs = System.nanoTime()
        val dt = if (lastFrameNs == 0L) {
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
        }
        lastFrameNs = frameTimeNanos

        if (needLighting) {
            applyStudioLighting(lightingPreset)
        }
        val currentCoreLitGeneration = materials?.coreLitMaterialGeneration
        val coreLitDirty = currentCoreLitGeneration != null &&
            WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                appliedCoreLitGeneration = appliedCoreLitMaterialGeneration,
                currentCoreLitGeneration = currentCoreLitGeneration,
            )
        if (needPose || needScene || coreLitDirty) {
            val loaded = decodedAssets
            val readyAttachmentIds = resolveReadyOfflineAttachmentIds(
                scene = offlineScene,
                attachmentLocalIds = hydrated.attachmentLocalIds,
                loadedMeshes = loaded?.meshes.orEmpty(),
            )
            avatarRenderer.updatePoses(
                scene = offlineScene,
                dt = dt,
                nowNanos = frameTimeNanos,
                ownAvatarId = hydrated.avatarFullId,
                cameraPos = cameraState.eyePosition(),
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = { obj, faceIdx -> resolveAttachmentPbr(obj, faceIdx, loaded) },
                gpuMorphTargetsSupported = false,
            )
            rebuildAvatarAndAttachments(loaded, readyAttachmentIds)
        }
        if (needCamera) {
            updateCameraTransform()
        }
        if (r.beginFrame(sc, frameTimeNanos)) {
            r.render(v)
            r.endFrame()
            val workNanos = (System.nanoTime() - workStartNs).coerceAtLeast(1L)
            performanceHintController.reportActualWorkDuration(
                totalDurationNanos = workNanos,
                cpuDurationNanos = workNanos,
                gpuDurationNanos = 0L,
                workPeriodStartTimestampNanos = workStartNs,
                targetFps = pacingCoordinator.currentVSyncDecision.targetFps,
            )
            return true
        }
        return false
    }

    private fun recreateSwapChain(holder: SurfaceHolder) {
        val surface = holder.surface ?: return
        if (!surface.isValid) return
        val _ = swapChainCoordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = destroyed,
                isSurfaceValid = surface.isValid,
                create = { engine.createSwapChain(surface) },
                onFailure = { t ->
                    Log.w(TAG, "Failed to create Filament SwapChain in OfflineDressingRoomRenderer", t)
                },
            )
        }
        view?.viewport = Viewport(0, 0, width.coerceAtLeast(1), height.coerceAtLeast(1))
        updateProjection()
        frameScheduler.onSurfaceReady()
    }

    private fun updateProjection() {
        val aspect = width.toDouble() / height.coerceAtLeast(1).toDouble()
        camera?.setProjection(38.0, aspect, 0.1, 25.0, Camera.Fov.VERTICAL)
    }

    private fun updateCameraTransform() {
        applyStudioCameraLookAt(
            camera = camera,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    private fun applyStudioLighting(preset: DressingRoomLightingPreset) {
        lightingRig.apply(
            engine = engine,
            scene = scene,
            materials = materials,
            preset = preset,
            castKeyShadows = renderProfile.shadowsEnabled,
            shadowMapSize = renderProfile.shadowMapSize,
            shadowFarMeters = DRESSING_ROOM_SHADOW_FAR_METERS,
        )
    }

    private fun uploadCachedTextures(loaded: OfflineDecodedOutfitAssets) {
        val requiredColorSpaces = LinkedHashMap<UUID, LinkedHashSet<TextureColorSpace>>()
        for (key in collectDressingRoomTextureKeys(snapshot, loaded.materials)) {
            val spaces = requiredColorSpaces.getOrPut(key.id) { LinkedHashSet() }
            val _ = spaces.add(key.colorSpace)
        }
        if (requiredColorSpaces.isEmpty()) return
        val orderedDecoded = LinkedHashMap<UUID, TextureData>(requiredColorSpaces.size)
        for (id in requiredColorSpaces.keys) {
            val texData = loaded.textures[id] ?: continue
            orderedDecoded[id] = texData
        }
        if (orderedDecoded.isEmpty()) return
        val _ = textureBudgetController.commitDecodedTextures(
            decoded = orderedDecoded,
            deviceTier = deviceTier,
            requiredColorSpaces = requiredColorSpaces,
        ) { texData, internalFormat ->
            val rgba = texData.levels.firstOrNull() ?: return@commitDecodedTextures null
            runCatching {
                val formatMipmappable = runCatching {
                    Texture.isTextureFormatMipmappable(engine, internalFormat)
                }.getOrDefault(false)
                val mipPlan = resolveDressingRoomMipPlan(
                    width = texData.width,
                    height = texData.height,
                    internalFormat = internalFormat,
                    allowGpuMipmapGeneration = allowGpuMipmapGeneration,
                    formatMipmappable = formatMipmappable,
                )
                val tex = Texture.Builder()
                    .width(texData.width)
                    .height(texData.height)
                    .levels(mipPlan.levels)
                    .sampler(Texture.Sampler.SAMPLER_2D)
                    .format(internalFormat)
                    .usage(Texture.Usage.DEFAULT or mipPlan.usage)
                    .build(engine)
                val buf = stagingBufferPool.acquire(rgba.size)
                var handedToFilament = false
                try {
                    val _ = buf.put(rgba)
                    val _ = buf.flip()
                    tex.uploadImage(
                        engine = engine,
                        level = 0,
                        buffer = buf,
                        format = Texture.Format.RGBA,
                        type = Texture.Type.UBYTE,
                        callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                        callback = Runnable { stagingBufferPool.release(buf) },
                    )
                    handedToFilament = true
                    if (mipPlan.generateMipmaps) {
                        tex.generateMipmaps(engine)
                    }
                    tex
                } catch (e: Throwable) {
                    if (!handedToFilament) {
                        stagingBufferPool.release(buf)
                    }
                    engine.destroyTexture(tex)
                    throw e
                }
            }.getOrNull()
        }
    }

    private fun registerRiggedJointOverrides(meshes: Map<UUID, LlMesh.Decoded>) {
        val partition = partitionOfflineRiggedSkins(
            scene = offlineScene,
            avatarLocalId = hydrated.avatarLocalId,
            attachmentLocalIds = hydrated.attachmentLocalIds,
            meshes = meshes,
        )
        if (!partition.isEmpty) {
            avatarRenderer.updateJointOverrides(
                avatarSkins = partition.avatarSkins,
                animeshSkins = partition.animeshSkins,
            )
        }
    }

    private fun resolveAttachmentPbr(
        obj: SimObject,
        faceIdx: Int,
        loaded: OfflineDecodedOutfitAssets?,
    ): ResolvedPbr? = resolveOfflineAttachmentPbr(
        obj = obj,
        faceIdx = faceIdx,
        scene = offlineScene,
        materials = loaded?.materials.orEmpty(),
    )

    private fun clearDrawnScene() {
        val sc = scene
        val em = EntityManager.get()
        for (e in drawnEntities) {
            sc?.remove(e)
            engine.destroyEntity(e)
            em.destroy(e)
        }
        drawnEntities.clear()
        for (f in drawnFaces) {
            f.destroy(engine)
        }
        drawnFaces.clear()
    }

    private fun rebuildAvatarAndAttachments(
        loaded: OfflineDecodedOutfitAssets?,
        readyAttachmentIds: Set<Long>,
    ) {
        val sc = scene ?: return
        val mats = materials ?: return
        appliedCoreLitMaterialGeneration = mats.coreLitMaterialGeneration
        clearDrawnScene()

        val avatarObj = offlineScene.get(hydrated.avatarLocalId)
        if (avatarObj == null) {
            reclaimUnusedRetiredMaterials()
            return
        }
        val appearance = offlineScene.avatarAppearance(hydrated.avatarFullId)
        val fallbackScaleZ = avatarObj.scale.z.takeIf { it > 0.2f } ?: DEFAULT_AVATAR_HEIGHT
        shadowCatcherFloor.setFloorZ(engine, resolveDressingRoomShadowFloorZ(fallbackScaleZ))
        val decodedTextures = decodedTextureMetadata.ifEmpty { loaded?.textures.orEmpty() }
        val lighting = Lighting(
            lightDir = floatArrayOf(
                -lightingPreset.keyDirection[0],
                -lightingPreset.keyDirection[1],
                -lightingPreset.keyDirection[2],
            ),
            lightColor = lightingPreset.keyColor,
            ambient = lightingPreset.ambientSh,
        )

        val _ = avatarRenderer.refreshHiddenClassicSlots(
            scene = offlineScene,
            readyAttachmentIds = readyAttachmentIds,
            pbrResolver = { obj, faceIdx -> resolveAttachmentPbr(obj, faceIdx, loaded) },
        )

        // 1. Classic system avatar body faces (respecting BoM hiding and classic alpha wearables).
        val bodyFaces = avatarRenderer.buildAvatarBodyFaces(hydrated.avatarLocalId, fallbackScaleZ)
        val bodyTransform = composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f)
        bodyFaces.forEachIndexed { faceIdx, gpuFace ->
            val bakedSlot = AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrNull(faceIdx)
            val isBomHidden = bakedSlot != null && avatarRenderer.isClassicSlotHidden(hydrated.avatarLocalId, bakedSlot)
            val rawTexId = bakedSlot?.let { slot ->
                snapshot.bakedSlotTextures[slot]
                    ?: AvatarAppearanceResolver.bakedTextureFor(slot, appearance, avatarObj.textures)
            }
            val decision = resolveOfflineClassicBodyFace(
                isBomHidden = isBomHidden,
                rawTextureId = rawTexId,
                appearance = appearance,
                avatarObjectTextures = avatarObj.textures,
                decodedTextures = decodedTextures,
            )
            if (decision.skip) {
                gpuFace.destroy(engine)
                return@forEachIndexed
            }
            val gpuTex = decision.textureId?.let { uploadedTextures.colorTexture(it) }
            val mi = mats.face(
                app = DEFAULT_FACE_APPEARANCE,
                texture = gpuTex,
                blend = false,
                light = lighting,
                doubleSided = false,
                outputLinear = postProcessingSupported,
                masked = decision.masked,
                cutoff = decision.cutoff,
                baseTextureRequiresShaderSrgbDecode = uploadedTextures.colorRequiresShaderSrgbDecode,
            )
            addRenderableFace(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = bodyTransform,
                castShadows = true,
                receiveShadows = true,
            )
        }

        // 2. Worn rigged and static mesh / prim attachments.
        for (attLocalId in hydrated.attachmentLocalIds) {
            val obj = offlineScene.get(attLocalId) ?: continue
            val sculpt = obj.sculpt
            val decodedMesh = if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                loaded?.meshes?.get(sculpt.assetId)
            } else {
                null
            }
            if (sculpt != null && sculpt.kind == SculptKind.MESH && decodedMesh == null) {
                // Missing/evicted mesh asset: skip gracefully without crashing.
                continue
            }

            val isRigged = decodedMesh?.skin != null && decodedMesh.faces.any { it.isRigged }
            val placement = resolveOfflineAttachmentPlacement(
                avatarObj = avatarObj,
                obj = obj,
                scene = offlineScene,
                isRigged = isRigged,
                avatarFallbackScaleZ = fallbackScaleZ,
                attachmentTransform = avatarRenderer::attachmentWorldTransform,
            )
            val gpuFaces: List<GpuFace> = when {
                isRigged -> {
                    avatarRenderer.buildRiggedFaces(
                        ownerLocalId = placement.rigOwnerLocalId,
                        isAnimesh = placement.isRiggedAnimesh,
                        decoded = decodedMesh,
                        fallbackScaleZ = placement.fallbackScaleZ,
                    ).orEmpty()
                }

                decodedMesh != null -> {
                    decodedMesh.faces.map { Geometry.upload(engine, it) }
                }

                else -> {
                    PrimVolume.build(obj.params).faces.map { Geometry.upload(engine, it) }
                }
            }
            if (gpuFaces.isEmpty()) continue

            val transform = composeTrsMatrix(
                placement.position,
                placement.rotation,
                placement.scale.x,
                placement.scale.y,
                placement.scale.z,
            )

            gpuFaces.forEachIndexed { faceIdx, gpuFace ->
                val faceApp = obj.textures?.face(faceIdx) ?: DEFAULT_FACE_APPEARANCE
                val pbr = resolveAttachmentPbr(obj, faceIdx, loaded)
                val legacyMat = resolveOfflineAttachmentLegacyMaterial(faceApp, snapshot.legacyMaterials)
                val decision = resolveOfflineAttachmentFace(
                    faceApp = faceApp,
                    pbr = pbr,
                    appearance = appearance,
                    avatarObjectTextures = avatarObj.textures,
                    decodedTextures = decodedTextures,
                    allowLit = litMaterialSupported,
                    bakedSlotTextures = snapshot.bakedSlotTextures,
                    legacyMaterial = legacyMat,
                    allowLitRefraction = renderProfile.screenSpaceRefractionEnabled &&
                        mats.primLitRefract != null,
                )
                if (decision.isHidden) {
                    gpuFace.destroy(engine)
                    return@forEachIndexed
                }
                val effectivePbr = decision.effectivePbr
                val baseTex = decision.baseTextureId?.let { uploadedTextures.colorTexture(it) }
                val normalTex = decision.normalTextureId?.let { uploadedTextures.linearTexture(it) }
                val mrTex = decision.mrTextureId?.let { uploadedTextures.linearTexture(it) }
                val occlusionTex = if (decision.occlusionTextureId != null && decision.occlusionTextureId == decision.mrTextureId) {
                    mrTex
                } else {
                    decision.occlusionTextureId?.let { uploadedTextures.linearTexture(it) }
                }
                val emissiveTex = decision.emissiveTextureId?.let { uploadedTextures.colorTexture(it) }
                val baseKhr = pbr?.textures?.get(TextureSlot.BASE_COLOR)?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
                val normalKhr = normalTex?.let { effectivePbr?.transforms?.get(TextureSlot.NORMAL) }
                val mrKhr = mrTex?.let {
                    if (pbr != null) {
                        pbr.transforms[TextureSlot.METALLIC_ROUGHNESS]
                    } else {
                        effectivePbr?.legacySpecular?.specTransform
                    }
                }
                val occlusionKhr = occlusionTex?.let { pbr?.transforms?.get(TextureSlot.OCCLUSION) }
                val emissiveKhr = emissiveTex?.let { pbr?.transforms?.get(TextureSlot.EMISSIVE) }
                val emissiveMask = decision.emissiveMask
                val legacyNormalUv = normalTex != null && decision.legacyNormalUv
                val baseNeedsSrgbDecode = baseTex != null && uploadedTextures.colorRequiresShaderSrgbDecode
                val emissiveNeedsSrgbDecode = emissiveTex != null && uploadedTextures.colorRequiresShaderSrgbDecode
                val doubleSided = effectivePbr?.doubleSided ?: false
                val mi = when (decision.shader) {
                    WorldRenderOptimization.FilamentFaceShader.HIDDEN -> {
                        gpuFace.destroy(engine)
                        return@forEachIndexed
                    }

                    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
                        mats.faceLitMasked(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            normalTexture = normalTex,
                            normalKhr = normalKhr,
                            mrTexture = mrTex,
                            mrKhr = mrKhr,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            cutoff = decision.resolvedAlpha.alphaCutoff,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                            occlusionTexture = occlusionTex,
                            occlusionKhr = occlusionKhr,
                        )

                    WorldRenderOptimization.FilamentFaceShader.BLEND_LIT ->
                        mats.faceLitBlend(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            normalTexture = normalTex,
                            normalKhr = normalKhr,
                            mrTexture = mrTex,
                            mrKhr = mrKhr,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                            occlusionTexture = occlusionTex,
                            occlusionKhr = occlusionKhr,
                        )

                    WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
                        mats.faceLitRefract(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            normalTexture = normalTex,
                            normalKhr = normalKhr,
                            mrTexture = mrTex,
                            mrKhr = mrKhr,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                            occlusionTexture = occlusionTex,
                            occlusionKhr = occlusionKhr,
                        )

                    WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
                        mats.faceLit(
                            app = faceApp,
                            texture = baseTex,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            normalTexture = normalTex,
                            normalKhr = normalKhr,
                            mrTexture = mrTex,
                            mrKhr = mrKhr,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveMask = emissiveMask,
                            legacyNormalUv = legacyNormalUv,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                            occlusionTexture = occlusionTex,
                            occlusionKhr = occlusionKhr,
                        )

                    WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
                        mats.face(
                            app = faceApp,
                            texture = baseTex,
                            blend = false,
                            light = lighting,
                            doubleSided = doubleSided,
                            outputLinear = postProcessingSupported,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            masked = true,
                            cutoff = decision.resolvedAlpha.alphaCutoff,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                        )

                    WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND ->
                        mats.face(
                            app = faceApp,
                            texture = baseTex,
                            blend = true,
                            light = lighting,
                            doubleSided = doubleSided,
                            outputLinear = postProcessingSupported,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                        )

                    WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE ->
                        mats.face(
                            app = faceApp,
                            texture = baseTex,
                            blend = false,
                            light = lighting,
                            doubleSided = doubleSided,
                            outputLinear = postProcessingSupported,
                            pbr = effectivePbr,
                            khr = baseKhr,
                            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                            emissiveTexture = emissiveTex,
                            emissiveKhr = emissiveKhr,
                            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                        )
                }
                val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
                addRenderableFace(
                    sc = sc,
                    gpuFace = gpuFace,
                    mi = mi,
                    transform = transform,
                    castShadows = shadowFlags.castShadows,
                    receiveShadows = shadowFlags.receiveShadows,
                )
            }
        }
        reclaimUnusedRetiredMaterials()
    }

    private fun reclaimUnusedRetiredMaterials() {
        val mats = materials ?: return
        val rm = engine.renderableManager
        val activeNativeObjects = HashSet<Long>(drawnEntities.size * 2)
        collectActiveRenderableMaterialHandles(
            entities = drawnEntities,
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
        val _ = mats.reclaimUnusedRetired(activeNativeObjects)
    }

    private fun addRenderableFace(
        sc: Scene,
        gpuFace: GpuFace,
        mi: com.google.android.filament.MaterialInstance,
        transform: FloatArray,
        castShadows: Boolean = false,
        receiveShadows: Boolean = false,
    ) {
        val entity = EntityManager.get().create()
        val bounds = Box(0f, 0f, 0f, 2f, 2f, 2f)
        RenderableManager.Builder(1)
            .boundingBox(bounds)
            .geometry(
                0,
                RenderableManager.PrimitiveType.TRIANGLES,
                gpuFace.vb,
                gpuFace.ib,
                gpuFace.indexOffset,
                gpuFace.indexCount,
            )
            .material(0, mi)
            .culling(false)
            .castShadows(castShadows)
            .receiveShadows(receiveShadows)
            .build(engine, entity)
        val tm = engine.transformManager
        val ti = tm.getInstance(entity)
        if (ti != 0) {
            tm.setTransform(ti, transform)
        }
        sc.addEntity(entity)
        val _ = drawnEntities.add(entity)
        val _ = drawnFaces.add(gpuFace)
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        trimDispatcher.cancel()
        mainHandler.removeCallbacks(pendingGpuCacheFlushDrainRunnable)
        pendingGpuCacheFlushDrainScheduled.set(false)
        pendingGpuCacheFlush.clear()
        frameScheduler.onDestroyed()
        displayPowerMonitor.stop()
        performanceHintController.close()
        surfaceFrameRateApplier.reset()
        loadJob?.cancel()
        loadJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        decodedAssets = null
        attachedHolder?.removeCallback(this)
        attachedHolder = null
        attachedSurface?.holder?.removeCallback(this)
        attachedSurface = null
        val _ = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { ns -> engine.flushAndWait(ns) },
            hasAnySwapChain = { swapChainCoordinator.hasAnySwapChain },
            onInitialFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room renderer destroy")
            },
            onPostSwapChainFlushTimeout = { waitedNanos ->
                Log.w(TAG, "Filament engine.flushAndWait($waitedNanos ns) timed out during dressing room swapchain destroy")
            },
            destroySceneResources = {
                clearDrawnScene()
                shadowCatcherFloor.destroy(engine, scene)
                avatarRenderer.clear()
                decodedAssets = null
                lightingRig.destroy(engine, scene)
                view?.colorGrading = null
                colorGrading?.let { engine.destroyColorGrading(it) }
                colorGrading = null
                materials?.destroy()
                materials = null
                val _ = textureBudgetController.evictAll(
                    onBeforeDestroyTexture = {},
                    destroyTexture = { tex -> engine.destroyTexture(tex) },
                )
                true
            },
            abandonResourcesCpuOnly = {
                abandonDressingRoomResourcesCpuOnly()
            },
            destroyAllSwapChains = { swapChainCoordinator.destroyAll() },
            abandonAllSwapChains = { swapChainCoordinator.abandonAll() },
            releaseScratchBuffers = { Geometry.releaseScratchBuffers() },
            destroyEngineAndCoreHandles = {
                view?.let {
                    it.scene = null
                    it.camera = null
                    engine.destroyView(it)
                }
                view = null
                scene?.let { engine.destroyScene(it) }
                scene = null
                renderer?.let { engine.destroyRenderer(it) }
                renderer = null
                if (cameraEntity != 0) {
                    if (camera != null) {
                        engine.destroyCameraComponent(cameraEntity)
                        camera = null
                    }
                    EntityManager.get().destroy(cameraEntity)
                    cameraEntity = 0
                }
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                teardownAbandoned = true
                clearCoreHandleReferences()
                Log.e(
                    TAG,
                    "Abandoning synchronous Filament SwapChain/Engine teardown at $stage after flushAndWait timeout to avoid permanent main-thread wedge",
                )
            },
        )
    }

    private fun abandonDressingRoomResourcesCpuOnly() {
        stagingBufferPool.close()
        drawnEntities.clear()
        drawnFaces.clear()
        textureBudgetController.clearCpuOnly()
        decodedAssets = null
        avatarRenderer.clear()
        shadowCatcherFloor.abandonCpuOnly()
        lightingRig.abandonCpuOnly()
        colorGrading = null
        materials = null
        clearCoreHandleReferences()
    }

    private fun clearCoreHandleReferences() {
        view = null
        scene = null
        renderer = null
        camera = null
        cameraEntity = 0
    }

    companion object {
        private const val TAG = "OfflineDressingRoom"
        private const val DEFAULT_AVATAR_HEIGHT = 1.8f
        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }
        private val DEFAULT_FACE_APPEARANCE = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
    }
}

/**
 * Collects all non-zero native [com.google.android.filament.MaterialInstance] handles bound to
 * live Filament renderables in [entities] across every primitive slot.
 */
internal fun collectActiveRenderableMaterialHandles(
    entities: Iterable<Int>,
    out: MutableSet<Long>,
    instanceOf: (Int) -> Int,
    primitiveCountOf: (Int) -> Int,
    materialHandleAt: (Int, Int) -> Long,
) {
    for (entity in entities) {
        val ri = instanceOf(entity)
        if (ri == 0) continue
        val primCount = primitiveCountOf(ri)
        for (i in 0 until primCount) {
            val handle = materialHandleAt(ri, i)
            if (handle != 0L) {
                out += handle
            }
        }
    }
}
