package app.linkpoint.viewer.world

import android.content.Context
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.wireOverrideSlot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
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

fun defaultStudioTextureUsage(colorSpace: TextureColorSpace): TextureUsage = when (colorSpace) {
    TextureColorSpace.SRGB -> TextureUsage.SRGB_COLOR
    TextureColorSpace.LINEAR -> TextureUsage.LINEAR_DATA
}

fun studioTextureColorSpace(usage: TextureUsage): TextureColorSpace = when (usage) {
    TextureUsage.SRGB_COLOR -> TextureColorSpace.SRGB

    TextureUsage.LINEAR_DATA,
    TextureUsage.TANGENT_NORMAL,
    TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
    TextureUsage.LUMINANCE_BUMP_DARKNESS,
    -> TextureColorSpace.LINEAR
}

/** Composite GPU cache key separating sRGB color, linear PBR data, and tangent-space normal uploads. */
data class DressingRoomTextureKey(
    val id: UUID,
    val colorSpace: TextureColorSpace,
    val usage: TextureUsage = defaultStudioTextureUsage(colorSpace),
) {
    companion object {
        fun forUsage(id: UUID, usage: TextureUsage): DressingRoomTextureKey = DressingRoomTextureKey(
            id = id,
            colorSpace = studioTextureColorSpace(usage),
            usage = usage,
        )
    }
}

fun dressingRoomTextureColorSpace(slot: TextureSlot): TextureColorSpace = when (slot) {
    TextureSlot.BASE_COLOR,
    TextureSlot.EMISSIVE,
    TextureSlot.SPECULAR,
    TextureSlot.SHEEN_COLOR,
    TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
    -> TextureColorSpace.SRGB

    TextureSlot.NORMAL,
    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.OCCLUSION,
    TextureSlot.CLEARCOAT,
    TextureSlot.CLEARCOAT_ROUGHNESS,
    TextureSlot.CLEARCOAT_NORMAL,
    TextureSlot.SHEEN_ROUGHNESS,
    TextureSlot.ANISOTROPY,
    TextureSlot.IRIDESCENCE,
    TextureSlot.IRIDESCENCE_THICKNESS,
    TextureSlot.DIFFUSE_TRANSMISSION,
    -> TextureColorSpace.LINEAR
}

fun dressingRoomTextureUsage(slot: TextureSlot): TextureUsage = when (slot) {
    TextureSlot.BASE_COLOR,
    TextureSlot.EMISSIVE,
    TextureSlot.SPECULAR,
    TextureSlot.SHEEN_COLOR,
    TextureSlot.DIFFUSE_TRANSMISSION_COLOR,
    -> TextureUsage.SRGB_COLOR

    TextureSlot.NORMAL,
    TextureSlot.CLEARCOAT_NORMAL,
    -> TextureUsage.TANGENT_NORMAL

    TextureSlot.METALLIC_ROUGHNESS,
    TextureSlot.OCCLUSION,
    TextureSlot.CLEARCOAT,
    TextureSlot.CLEARCOAT_ROUGHNESS,
    TextureSlot.SHEEN_ROUGHNESS,
    TextureSlot.ANISOTROPY,
    TextureSlot.IRIDESCENCE,
    TextureSlot.IRIDESCENCE_THICKNESS,
    TextureSlot.DIFFUSE_TRANSMISSION,
    -> TextureUsage.LINEAR_DATA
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
            val _ = keys.add(DressingRoomTextureKey(id, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR))
        }
    }
    for (mat in materials.values) {
        for ((slot, id) in mat.textures) {
            val resolved = textureResolver.resolve(id) ?: continue
            val _ = keys.add(
                DressingRoomTextureKey(
                    id = resolved,
                    colorSpace = dressingRoomTextureColorSpace(slot),
                    usage = dressingRoomTextureUsage(slot),
                ),
            )
        }
    }
    for (att in snapshot.attachments) {
        for (override in att.materialOverrides.values) {
            override.textures.forEachIndexed { wireIdx, rawTexId ->
                val slot = wireOverrideSlot(wireIdx) ?: return@forEachIndexed
                val resolved = textureResolver.resolve(rawTexId) ?: continue
                val _ = keys.add(
                    DressingRoomTextureKey(
                        id = resolved,
                        colorSpace = dressingRoomTextureColorSpace(slot),
                        usage = dressingRoomTextureUsage(slot),
                    ),
                )
            }
        }
    }
    for (legacyMat in snapshot.legacyMaterials.values) {
        textureResolver.resolve(legacyMat.normMap)?.let { resolved ->
            val _ = keys.add(DressingRoomTextureKey(resolved, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL))
        }
        textureResolver.resolve(legacyMat.specMap)?.let { resolved ->
            val _ = keys.add(DressingRoomTextureKey(resolved, TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA))
        }
    }
    return keys
}

/**
 * Result bundle for a studio GPU texture upload, carrying its storage [pixelFormat]
 * (`RG8`, `RGBA8`, `ASTC_*`, `ETC2_*`), exact uploaded [gpuBytes] across all mip levels,
 * and whether shaders must decode sRGB manually.
 */
data class StudioUploadedTexture<T : Any>(
    val texture: T,
    val pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    val gpuBytes: Long = 0L,
    val requiresShaderSrgbDecode: Boolean = false,
)

/**
 * Usage- and color-space-aware texture cache for [OfflineDressingRoomRenderer],
 * [OfflineBuildStudioRenderer], and [ArSpatialInspectorRenderer].
 *
 * Allows the same asset [UUID] to coexist across `SRGB_COLOR`, `LINEAR_DATA`, and
 * `TANGENT_NORMAL` usages without format or mip-filtering collisions while tracking
 * per-entry `RG8` normal encoding and shader sRGB decode requirements.
 */
class DressingRoomTextureCache<T : Any>(
    val supportsSrgbTextureUpload: Boolean,
) {
    private val entries = LinkedHashMap<DressingRoomTextureKey, T>()
    private val entryPixelFormats = LinkedHashMap<DressingRoomTextureKey, TexturePixelFormat>()
    private val entryRequiresShaderSrgbDecode = LinkedHashMap<DressingRoomTextureKey, Boolean>()

    val size: Int
        get() = entries.size

    val colorRequiresShaderSrgbDecode: Boolean
        get() = dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.SRGB, supportsSrgbTextureUpload)

    fun contains(key: DressingRoomTextureKey): Boolean = key in entries

    fun hasAny(id: UUID): Boolean = entries.keys.any { it.id == id }

    fun texture(id: UUID, usage: TextureUsage): T? = entries[DressingRoomTextureKey.forUsage(id, usage)]

    fun colorTexture(id: UUID): T? = entries[DressingRoomTextureKey(id, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR)]

    fun linearTexture(id: UUID): T? = entries[DressingRoomTextureKey(id, TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA)]

    fun normalTexture(id: UUID): T? = entries[DressingRoomTextureKey(id, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL)]

    fun normalTextureIsRg8(id: UUID): Boolean = entryPixelFormats[DressingRoomTextureKey(id, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL)] == TexturePixelFormat.RG8

    fun pixelFormatFor(key: DressingRoomTextureKey): TexturePixelFormat? = entryPixelFormats[key]

    fun colorTextureRequiresShaderSrgbDecode(id: UUID): Boolean = entryRequiresShaderSrgbDecode[DressingRoomTextureKey(id, TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR)]
        ?: colorRequiresShaderSrgbDecode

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
            entryPixelFormats[key] = texData.pixelFormat
            entryRequiresShaderSrgbDecode[key] = dressingRoomRequiresShaderSrgbDecode(key.colorSpace, supportsSrgbTextureUpload)
        }
    }

    /**
     * Uploads a single usage-aware [key] using pre-prepared [texData] and stores its GPU handle,
     * [StudioUploadedTexture.pixelFormat], and [StudioUploadedTexture.requiresShaderSrgbDecode].
     */
    fun uploadPreparedEntry(
        key: DressingRoomTextureKey,
        texData: TextureData,
        createTexture: (DressingRoomTextureKey, TextureData) -> StudioUploadedTexture<T>?,
    ): StudioUploadedTexture<T>? {
        if (key in entries) return null
        val firstLevel = texData.levels.firstOrNull() ?: return null
        if (texData.width <= 0 || texData.height <= 0 || firstLevel.isEmpty()) return null
        val uploaded = createTexture(key, texData) ?: return null
        entries[key] = uploaded.texture
        entryPixelFormats[key] = uploaded.pixelFormat
        entryRequiresShaderSrgbDecode[key] = uploaded.requiresShaderSrgbDecode
        return uploaded
    }

    /** Removes every cached entry for [id] across all color spaces and usages, returning the evicted textures. */
    fun remove(id: UUID): List<T> {
        val matchingKeys = entries.keys.filter { it.id == id }
        val removed = ArrayList<T>(matchingKeys.size)
        for (key in matchingKeys) {
            entries.remove(key)?.let { val _ = removed.add(it) }
            val _ = entryPixelFormats.remove(key)
            val _ = entryRequiresShaderSrgbDecode.remove(key)
        }
        return removed
    }

    fun destroyAll(destroyTexture: (T) -> Unit) {
        for (tex in entries.values) {
            destroyTexture(tex)
        }
        entries.clear()
        entryPixelFormats.clear()
        entryRequiresShaderSrgbDecode.clear()
    }

    /** Drops entries without destroying GPU textures (CPU-only abandon). */
    fun clear() {
        entries.clear()
        entryPixelFormats.clear()
        entryRequiresShaderSrgbDecode.clear()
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
    usage: TextureUsage = TextureUsage.LINEAR_DATA,
    colorSpace: TextureColorSpace = studioTextureColorSpace(usage),
    preparedLevelCount: Int = 1,
): DressingRoomMipPlan = resolveStudioMipPlan(
    width = width,
    height = height,
    internalFormat = internalFormat,
    allowGpuMipmapGeneration = allowGpuMipmapGeneration,
    formatMipmappable = formatMipmappable,
    usage = usage,
    colorSpace = colorSpace,
    preparedLevelCount = preparedLevelCount,
)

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
