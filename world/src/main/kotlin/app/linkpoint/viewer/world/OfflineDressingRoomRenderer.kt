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
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Source-compatible alias for [StudioPreFlightDecision]. */
typealias DressingRoomPreFlightDecision = StudioPreFlightDecision

fun evaluateDressingRoomPreFlight(
    vulkanCapability: VulkanCapabilityInfo,
    glesMajor: Int = 3,
    glesMinor: Int = 0,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
    vulkanRuntimeFallbackActive: Boolean = false,
    vulkanRuntimeFallbackLatch: VulkanAutoFallbackLatch? = null,
): DressingRoomPreFlightDecision = evaluateStudioPreFlight(
    vulkanCapability,
    glesMajor,
    glesMinor,
    requestedBackend,
    filamentApiPreference,
    filamentInitError,
    vulkanRuntimeFallbackActive,
    vulkanRuntimeFallbackLatch,
)

fun evaluateDressingRoomPreFlight(
    context: Context,
    requestedBackend: RenderEngineBackend = RenderEngineBackend.FILAMENT,
    filamentApiPreference: FilamentGraphicsApi = FilamentGraphicsApi.AUTO,
    filamentInitError: Throwable? = FilamentRuntimeState.initError,
): DressingRoomPreFlightDecision = evaluateStudioPreFlight(context, requestedBackend, filamentApiPreference, filamentInitError)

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

/** Source-compatible alias for [StudioMipPlan]. */
typealias DressingRoomMipPlan = StudioMipPlan

fun resolveDressingRoomMipPlan(
    width: Int,
    height: Int,
    internalFormat: Texture.InternalFormat,
    allowGpuMipmapGeneration: Boolean,
    formatMipmappable: Boolean,
): DressingRoomMipPlan = resolveStudioMipPlan(width, height, internalFormat, allowGpuMipmapGeneration, formatMipmappable)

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
 * Returns whether [obj] is backed by a decoded rigged mesh asset (`skin != null` and at least one
 * face with `isRigged == true`), matching `AssetFetcher.peekIsRigged` for live renderers.
 * Non-mesh prims and undecoded meshes return `false`.
 */
fun resolveOfflineAttachmentIsRigged(
    obj: SimObject,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Boolean {
    val sculpt = obj.sculpt ?: return false
    if (sculpt.kind != SculptKind.MESH) return false
    val decoded = loadedMeshes[sculpt.assetId] ?: return false
    return decoded.skin != null && decoded.faces.any { it.isRigged }
}

/**
 * Returns the decoded mesh face count for a `SculptKind.MESH` attachment when its cached
 * [LlMesh.Decoded] asset is loaded with at least one face, or `null` otherwise so non-mesh prims
 * and undecoded meshes fall back to `SimObject.resolvedFaceCount()`.
 */
fun resolveOfflineAttachmentFaceCount(
    obj: SimObject,
    loadedMeshes: Map<UUID, LlMesh.Decoded>,
): Int? {
    val sculpt = obj.sculpt ?: return null
    if (sculpt.kind != SculptKind.MESH) return null
    val decoded = loadedMeshes[sculpt.assetId] ?: return null
    return LlMesh.faceSlotCount(decoded.faces).takeIf { it > 0 }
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
    val shader: WorldRenderOptimization.FilamentFaceShader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
    val useSubsurface: Boolean = false,
)

fun resolveOfflineClassicBodyFace(
    isBomHidden: Boolean,
    rawTextureId: UUID?,
    appearance: AvatarAppearanceState?,
    avatarObjectTextures: TextureEntry?,
    decodedTextures: Map<UUID, TextureData>,
    faceIndex: Int = AvatarBodyMesh.FACE_UPPER,
    allowLit: Boolean = true,
    allowOpaqueSubsurface: Boolean = false,
    allowMaskedSubsurface: Boolean = false,
): OfflineClassicBodyFaceDecision {
    if (isBomHidden) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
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
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
        )
    }
    val texData = resolved.textureId?.let { decodedTextures[it] }
    if (texData?.isFullyTransparent == true) {
        return OfflineClassicBodyFaceDecision(
            skip = true,
            textureId = null,
            masked = false,
            cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
            shader = WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            useSubsurface = false,
        )
    }
    val masked = texData?.hasAlpha == true
    val shader = when {
        allowLit && masked -> WorldRenderOptimization.FilamentFaceShader.MASKED_LIT
        allowLit -> WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT
        masked -> WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK
        else -> WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE
    }
    val useSubsurface = allowLit &&
        isClassicAvatarSkinFace(faceIndex) &&
        if (masked) allowMaskedSubsurface else allowOpaqueSubsurface
    return OfflineClassicBodyFaceDecision(
        skip = false,
        textureId = resolved.textureId,
        masked = masked,
        cutoff = CLASSIC_ALPHA_MASK_CUTOFF,
        shader = shader,
        useSubsurface = useSubsurface,
    )
}

/**
 * Marks the offline dressing room scheduler dirty when the studio lighting preset changes.
 * On hardware-lit backends only Filament lights need updating; on unlit software fallbacks the
 * scene must also rebuild so unlit face materials re-bake the new lighting struct.
 */
internal fun markOfflineLightingPresetDirty(
    frameScheduler: DressingRoomFrameScheduler,
    litMaterialSupported: Boolean,
) {
    frameScheduler.markLightingDirty()
    if (!litMaterialSupported) {
        frameScheduler.markSceneDirty()
    }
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
    val useBomSkinSubsurface: Boolean = false,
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

internal val DEFAULT_OFFLINE_FACE_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(1f, 1f, 1f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
)

/**
 * Resolved per-face appearance, PBR, and legacy Blinn-Phong material inputs for an offline
 * attachment face, looked up by original Second Life face slot (`faceIndex`).
 */
data class OfflineAttachmentFaceInputs(
    val faceApp: FaceAppearance,
    val pbr: ResolvedPbr?,
    val legacyMaterial: LegacyMaterial?,
)

/**
 * Pure-Kotlin sparse face lookup for an offline attachment object, indexing textures,
 * PBR `materialIds`/overrides, and legacy Blinn-Phong materials by original Second Life
 * [faceIndex] (e.g. `gpuFace.faceIndex`) rather than compacted render-list position.
 */
fun resolveOfflineAttachmentFaceInputs(
    obj: SimObject,
    faceIndex: Int,
    scene: SceneStore,
    materials: Map<UUID, GltfMaterial>,
    legacyMaterials: Map<UUID, LegacyMaterial>,
    defaultFaceAppearance: FaceAppearance = DEFAULT_OFFLINE_FACE_APPEARANCE,
): OfflineAttachmentFaceInputs {
    val faceApp = obj.textures?.face(faceIndex) ?: defaultFaceAppearance
    val pbr = resolveOfflineAttachmentPbr(
        obj = obj,
        faceIdx = faceIndex,
        scene = scene,
        materials = materials,
    )
    val legacyMaterial = resolveOfflineAttachmentLegacyMaterial(faceApp, legacyMaterials)
    return OfflineAttachmentFaceInputs(
        faceApp = faceApp,
        pbr = pbr,
        legacyMaterial = legacyMaterial,
    )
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
    val defaultScale = if (isRigged) Vec3(1f, 1f, 1f) else Vec3(abs(obj.scale.x), abs(obj.scale.y), abs(obj.scale.z))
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
    isRigged: Boolean = false,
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
    val effectivePbr = resolveEffectiveFacePbr(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        isBom = resolvedBase.isBom,
        isGpuSkinned = isRigged,
        hud = false,
        shininess = faceApp.shininess,
    )
    val useBomSkinSubsurface = isNonPbrBomSkinFace(
        isBom = resolvedBase.isBom,
        bomSlot = resolvedBase.bomSlot,
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
        fullbright = faceApp.fullbright,
        shininess = faceApp.shininess,
    )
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
        useBomSkinSubsurface = useBomSkinSubsurface,
    )
}

private const val CLASSIC_ALPHA_MASK_CUTOFF = 0.5f

private val DRESSING_ROOM_AVATAR_SKIN_SSS_MATERIAL_NAMES = listOf(
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
)

/**
 * Returns the ordered list of optional avatar skin subsurface materials (`avatar_skin_sss`,
 * `avatar_skin_sss_mask`) that are enabled for [deviceTier], supported when [allowLit] is
 * `true`, and not yet in [loadedMaterialNames].
 */
internal fun selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    loadedMaterialNames: Set<String> = emptySet(),
): List<String> {
    if (!allowLit) return emptyList()
    val policy = RenderTierPolicy.forTier(deviceTier)
    if (!policy.allowAvatarSkinSubsurface) return emptyList()
    return DRESSING_ROOM_AVATAR_SKIN_SSS_MATERIAL_NAMES.filter { name ->
        name !in loadedMaterialNames && policy.isMaterialEnabled(name)
    }
}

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

    private val coreHandles = FilamentCoreHandles<Renderer, Scene, View, Camera>()
    private val renderer: Renderer? get() = coreHandles.renderer
    private val scene: Scene? get() = coreHandles.scene
    private val view: View? get() = coreHandles.view
    private val camera: Camera? get() = coreHandles.camera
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

    @Volatile
    private var decodedAssetsVersion: Long = 0L
    private var decodedTextureMetadata: Map<UUID, TextureData> = emptyMap()
    private var loadJob: Job? = null
    private var avatarSkinSssMaterialsJob: Job? = null

    private fun setDecodedAssets(assets: OfflineDecodedOutfitAssets?) {
        decodedAssets = assets
        decodedAssetsVersion++
    }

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
        coreHandles.createAll(engine)
        applyStudioCameraExposure(camera)
        materials = Materials(
            engine = engine,
            context = context,
            deferOptionalMaterials = true,
            targetApi = targetApi,
            deviceTier = deviceTier,
            loadProfile = MaterialLoadProfile.STUDIO,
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
        scheduleAvatarSkinSubsurfaceMaterialAttachment()
    }

    private fun scheduleAvatarSkinSubsurfaceMaterialAttachment() {
        if (destroyed) return
        val mats = materials ?: return
        val loaded = buildSet {
            if (mats.isAvatarSkinSssReady) {
                val _ = add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS)
            }
            if (mats.isAvatarSkinSssMaskReady) {
                val _ = add(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK)
            }
        }
        val missing = selectDressingRoomAvatarSkinSubsurfaceMaterialNames(
            deviceTier = deviceTier,
            allowLit = litMaterialSupported,
            loadedMaterialNames = loaded,
        )
        if (missing.isEmpty()) return
        avatarSkinSssMaterialsJob?.cancel()
        val targetApi = activeFilamentApi.toMaterialTargetApi()
        avatarSkinSssMaterialsJob = loadScope.launch {
            for (name in missing) {
                val payload = MobileMaterialCompiler.prepareOptionalMaterialPayload(
                    context = context,
                    name = name,
                    targetApi = targetApi,
                )
                withContext(Dispatchers.Main) {
                    if (destroyed) return@withContext
                    val currentMats = materials ?: return@withContext
                    if (currentMats.attachOptionalMaterial(name, payload)) {
                        frameScheduler.markSceneDirty()
                    }
                }
            }
        }
    }

    private fun isAvatarSkinSubsurfaceAllowed(
        mats: Materials,
        masked: Boolean,
    ): Boolean = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        materialReady = if (masked) mats.isAvatarSkinSssMaskReady else mats.isAvatarSkinSssReady,
    )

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
                deviceTier = deviceTier,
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
                setDecodedAssets(loaded.withoutTextureBuffers())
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
        val previousSubsurfaceAllowed = RenderTierPolicy.forTier(previousTier).allowAvatarSkinSubsurface && litMaterialSupported
        val nextSubsurfaceAllowed = RenderTierPolicy.forTier(nextTier).allowAvatarSkinSubsurface && litMaterialSupported
        if (!nextSubsurfaceAllowed) {
            avatarSkinSssMaterialsJob?.cancel()
            avatarSkinSssMaterialsJob = null
        } else {
            scheduleAvatarSkinSubsurfaceMaterialAttachment()
        }
        val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
            DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
            DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
        if (upgraded) {
            textureBudgetController.clearUnresidentAttempts()
        }
        frameScheduler.markViewQualityDirty()
        if (evictedTextures > 0 || coreLitSwapped || previousSubsurfaceAllowed != nextSubsurfaceAllowed) {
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
                setDecodedAssets(null)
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
        markOfflineLightingPresetDirty(frameScheduler, litMaterialSupported)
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
            val meshDecodeVersion = decodedAssetsVersion
            val loadedMeshes = loaded?.meshes.orEmpty()
            val readyAttachmentIds = resolveReadyOfflineAttachmentIds(
                scene = offlineScene,
                attachmentLocalIds = hydrated.attachmentLocalIds,
                loadedMeshes = loadedMeshes,
            )
            val faceCountLookup: (SimObject) -> Int? = { obj ->
                resolveOfflineAttachmentFaceCount(obj, loadedMeshes)
            }
            val isRiggedLookup: (SimObject) -> Boolean = { obj ->
                resolveOfflineAttachmentIsRigged(obj, loadedMeshes)
            }
            avatarRenderer.updatePoses(
                scene = offlineScene,
                dt = dt,
                nowNanos = frameTimeNanos,
                ownAvatarId = hydrated.avatarFullId,
                cameraPos = cameraState.eyePosition(),
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = { obj, faceIdx -> resolveAttachmentPbr(obj, faceIdx, loaded) },
                meshDecodeVersion = meshDecodeVersion,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
                gpuMorphTargetsSupported = false,
            )
            rebuildAvatarAndAttachments(
                loaded = loaded,
                readyAttachmentIds = readyAttachmentIds,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
            )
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
            uploadStudioRgba8Texture(
                engine = engine,
                texData = texData,
                internalFormat = internalFormat,
                stagingBufferPool = stagingBufferPool,
                enableMipmaps = true,
                allowGpuMipmapGeneration = allowGpuMipmapGeneration,
            )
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
        faceCountLookup: (SimObject) -> Int?,
        isRiggedLookup: (SimObject) -> Boolean,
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
            faceCountLookup = faceCountLookup,
            isRiggedLookup = isRiggedLookup,
        )

        // 1. Classic system avatar body faces (respecting BoM hiding, classic alpha wearables, and lit skin shading).
        val bodyFaces = avatarRenderer.buildAvatarBodyFaces(hydrated.avatarLocalId, fallbackScaleZ)
        val bodyTransform = composeTrsMatrix(Vec3.ZERO, Quat.IDENTITY, 1f)
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        val allowOpaqueSubsurface = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = tierPolicy,
            materialReady = mats.isAvatarSkinSssReady,
        )
        val allowMaskedSubsurface = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = tierPolicy,
            materialReady = mats.isAvatarSkinSssMaskReady,
        )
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
                faceIndex = faceIdx,
                allowLit = litMaterialSupported,
                allowOpaqueSubsurface = allowOpaqueSubsurface,
                allowMaskedSubsurface = allowMaskedSubsurface,
            )
            if (decision.skip) {
                gpuFace.destroy(engine)
                return@forEachIndexed
            }
            val gpuTex = decision.textureId?.let { uploadedTextures.colorTexture(it) }
            val baseNeedsSrgbDecode = gpuTex != null && uploadedTextures.colorRequiresShaderSrgbDecode
            val mi = when (decision.shader) {
                WorldRenderOptimization.FilamentFaceShader.HIDDEN -> {
                    gpuFace.destroy(engine)
                    return@forEachIndexed
                }

                WorldRenderOptimization.FilamentFaceShader.MASKED_LIT -> if (decision.useSubsurface) {
                    mats.faceAvatarSkinSubsurfaceMasked(
                        app = DEFAULT_FACE_APPEARANCE,
                        texture = gpuTex,
                        pbr = LitMaterial.AVATAR_SKIN_PBR,
                        cutoff = decision.cutoff,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    )
                } else {
                    mats.faceLitMasked(
                        app = DEFAULT_FACE_APPEARANCE,
                        texture = gpuTex,
                        pbr = LitMaterial.AVATAR_SKIN_PBR,
                        cutoff = decision.cutoff,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    )
                }

                WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT -> if (decision.useSubsurface) {
                    mats.faceAvatarSkinSubsurface(
                        app = DEFAULT_FACE_APPEARANCE,
                        texture = gpuTex,
                        pbr = LitMaterial.AVATAR_SKIN_PBR,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    )
                } else {
                    mats.faceLit(
                        app = DEFAULT_FACE_APPEARANCE,
                        texture = gpuTex,
                        pbr = LitMaterial.AVATAR_SKIN_PBR,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    )
                }

                WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
                WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
                WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
                WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
                WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
                -> mats.face(
                    app = DEFAULT_FACE_APPEARANCE,
                    texture = gpuTex,
                    blend = false,
                    light = lighting,
                    doubleSided = false,
                    outputLinear = postProcessingSupported,
                    masked = decision.masked,
                    cutoff = decision.cutoff,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                )
            }
            val shadowFlags = resolveStudioFaceShadowFlags(decision.shader)
            addRenderableFace(
                sc = sc,
                gpuFace = gpuFace,
                mi = mi,
                transform = bodyTransform,
                castShadows = shadowFlags.castShadows,
                receiveShadows = shadowFlags.receiveShadows,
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
            val gpuFaces: List<GpuFace> = if (isRigged) {
                avatarRenderer.buildRiggedFaces(
                    ownerLocalId = placement.rigOwnerLocalId,
                    isAnimesh = placement.isRiggedAnimesh,
                    decoded = decodedMesh,
                    fallbackScaleZ = placement.fallbackScaleZ,
                ).orEmpty()
            } else {
                resolveOfflineStaticAttachmentFaces(obj = obj, loaded = loaded)
                    .map { Geometry.upload(engine, it) }
            }
            if (gpuFaces.isEmpty()) continue

            val transform = composeTrsMatrix(
                placement.position,
                placement.rotation,
                placement.scale.x,
                placement.scale.y,
                placement.scale.z,
            )

            for (gpuFace in gpuFaces) {
                val faceInputs = resolveOfflineAttachmentFaceInputs(
                    obj = obj,
                    faceIndex = gpuFace.faceIndex,
                    scene = offlineScene,
                    materials = loaded?.materials.orEmpty(),
                    legacyMaterials = snapshot.legacyMaterials,
                    defaultFaceAppearance = DEFAULT_FACE_APPEARANCE,
                )
                val faceApp = faceInputs.faceApp
                val pbr = faceInputs.pbr
                val legacyMat = faceInputs.legacyMaterial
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
                    isRigged = isRigged,
                )
                if (decision.isHidden) {
                    gpuFace.destroy(engine)
                    continue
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
                        continue
                    }

                    WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
                        if (decision.useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(mats, masked = true)) {
                            mats.faceAvatarSkinSubsurfaceMasked(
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
                        } else {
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
                        }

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
                        if (decision.useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(mats, masked = false)) {
                            mats.faceAvatarSkinSubsurface(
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
                        } else {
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
                        }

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
        avatarSkinSssMaterialsJob?.cancel()
        avatarSkinSssMaterialsJob = null
        loadScope.cancel()
        stagingBufferPool.close()
        mainHandler.removeCallbacks(pendingSwapChainDrainRunnable)
        setDecodedAssets(null)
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
                setDecodedAssets(null)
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
                coreHandles.destroyAll(engine)
                engine.destroy()
            },
            onAbandonStalledBackend = { stage ->
                teardownAbandoned = true
                coreHandles.clearReferences()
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
        setDecodedAssets(null)
        avatarRenderer.clear()
        shadowCatcherFloor.abandonCpuOnly()
        lightingRig.abandonCpuOnly()
        colorGrading = null
        materials = null
        coreHandles.clearReferences()
    }

    companion object {
        private const val TAG = "OfflineDressingRoom"
        private const val DEFAULT_AVATAR_HEIGHT = 1.8f
        private val DEFAULT_FACE_APPEARANCE = DEFAULT_OFFLINE_FACE_APPEARANCE
    }
}
