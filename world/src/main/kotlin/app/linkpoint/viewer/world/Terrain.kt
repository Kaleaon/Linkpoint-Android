package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.core.tools.RlvaCameraTextureOverride
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Outcome of one [TerrainRenderer.update] or [FilamentTerrainChunkController.update] frame.
 *
 * @property rebuiltChunks Number of terrain chunks rebuilt or updated in place this frame.
 * @property shadowDirty True only when a shadow-casting chunk was rebuilt or any chunk toggled
 *   its shadow-casting state, avoiding projector shadow invalidation on distant LOD transitions.
 */
data class TerrainUpdateResult(
    val rebuiltChunks: Int,
    val shadowDirty: Boolean,
)

/**
 * Alternates between two persistent native-order direct [ByteBuffer]s for asynchronous Filament
 * composition texture uploads so CPU writes never race with an in-flight `Texture.setImage`.
 */
internal class TerrainCompositionUploadBuffers {
    private var buffers: Array<ByteBuffer>? = null
    private var nextIndex: Int = 0

    fun nextBuffer(byteCount: Int): ByteBuffer {
        var pair = buffers
        if (pair == null || pair[0].capacity() < byteCount) {
            pair = arrayOf(
                ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder()),
                ByteBuffer.allocateDirect(byteCount).order(ByteOrder.nativeOrder()),
            )
            buffers = pair
            nextIndex = 0
        }
        val buf = pair[nextIndex]
        nextIndex = nextIndex xor 1
        buf.clear()
        buf.limit(byteCount)
        return buf
    }

    internal val hasAllocatedBuffers: Boolean
        get() = buffers != null

    fun clear() {
        buffers = null
        nextIndex = 0
    }
}

private fun createSolidTerrainLayerArrayTexture(
    engine: Engine,
    supportsSrgb8A8: Boolean,
    r: Int,
    g: Int,
    b: Int,
    a: Int,
    srgb: Boolean = false,
): Texture {
    val format = if (srgb && supportsSrgb8A8) {
        Texture.InternalFormat.SRGB8_A8
    } else {
        Texture.InternalFormat.RGBA8
    }
    val tex = Texture.Builder()
        .width(1)
        .height(1)
        .depth(4)
        .levels(1)
        .sampler(Texture.Sampler.SAMPLER_2D_ARRAY)
        .format(format)
        .build(engine)
    val buf = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder())
    for (layer in 0..3) {
        buf.put(r.toByte())
        buf.put(g.toByte())
        buf.put(b.toByte())
        buf.put(a.toByte())
    }
    buf.flip()
    tex.uploadImage(engine, 0, 0, 0, 0, 1, 1, 4, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
    return tex
}

/**
 * Shared terrain PBR infrastructure owned by [WorldRenderer] and borrowed by both the root and
 * neighbor [TerrainRenderer] instances so multi-region rendering does not duplicate format probes,
 * staging pools, slice caches, or immutable 1x1x4 default array textures.
 */
internal class SharedTerrainPbrResources(
    val formatProfile: TerrainPbrArrayFormatProfile,
    val stagingPool: NativeBufferPool,
    val sliceCache: TerrainPbrSliceCache,
    val defaultDetailArray: Texture,
    val defaultNormalArray: Texture,
    val defaultMrArray: Texture,
    val defaultEmissiveArray: Texture,
) {
    internal inline fun destroy(destroyTexture: (Texture) -> Unit) {
        destroyTexture(defaultDetailArray)
        destroyTexture(defaultNormalArray)
        destroyTexture(defaultMrArray)
        destroyTexture(defaultEmissiveArray)
        sliceCache.clear()
        stagingPool.clear()
    }

    fun destroy(engine: Engine) {
        destroy { engine.destroyTexture(it) }
    }

    fun clearCpuOnly() {
        sliceCache.clear()
        stagingPool.clear()
    }

    companion object {
        fun create(
            engine: Engine,
            supportsSrgb8A8: Boolean,
            deviceTier: DeviceTier,
            maxTextureDimension: Int,
        ): SharedTerrainPbrResources {
            val initialDim = resolveTerrainPbrArrayDimension(deviceTier, maxTextureDimension)
            val formatProfile = probeTerrainPbrArrayFormatProfile(engine)
            val stagingPool = createTerrainPbrStagingPool(deviceTier)
            val sliceCache = TerrainPbrSliceCache(
                dim = initialDim,
                maxEntries = resolveTerrainPbrSliceCacheMaxEntries(deviceTier),
                blockCompressor = NativeTextureCompressor.takeIf { it.isAvailable },
                stagingPool = stagingPool,
            )
            return SharedTerrainPbrResources(
                formatProfile = formatProfile,
                stagingPool = stagingPool,
                sliceCache = sliceCache,
                defaultDetailArray = createSolidTerrainLayerArrayTexture(
                    engine = engine,
                    supportsSrgb8A8 = supportsSrgb8A8,
                    r = 255,
                    g = 255,
                    b = 255,
                    a = 255,
                    srgb = true,
                ),
                defaultNormalArray = createSolidTerrainLayerArrayTexture(
                    engine = engine,
                    supportsSrgb8A8 = supportsSrgb8A8,
                    r = 128,
                    g = 128,
                    b = 255,
                    a = 255,
                ),
                defaultMrArray = createSolidTerrainLayerArrayTexture(
                    engine = engine,
                    supportsSrgb8A8 = supportsSrgb8A8,
                    r = 255,
                    g = 255,
                    b = 255,
                    a = 255,
                ),
                defaultEmissiveArray = createSolidTerrainLayerArrayTexture(
                    engine = engine,
                    supportsSrgb8A8 = supportsSrgb8A8,
                    r = 255,
                    g = 255,
                    b = 255,
                    a = 255,
                    srgb = true,
                ),
            )
        }
    }
}

/**
 * Pure-Kotlin ownership holder for [TerrainRenderer]'s lit and chunk material instances.
 *
 * When [useLitMaterial] is `true`, [chunkInstance] aliases [litInstance] and [destroy] only
 * destroys [litInstance] once. When [useLitMaterial] is `false` (software OpenGL ES),
 * [chunkInstance] is a dedicated caller-owned unlit instance created via [createUnlitInstance]
 * — never borrowed from [Materials]'s evictable face cache — so cache eviction/trim cannot
 * destroy it while [TerrainRenderer] is alive, and [destroy] unregisters and destroys both
 * instances cleanly.
 */
internal class TerrainMaterialOwnership<T : Any>(
    val useLitMaterial: Boolean,
    litInstance: T,
    createUnlitInstance: () -> T,
) {
    var litInstance: T = litInstance
        private set

    private val dedicatedUnlitInstance: T? = if (useLitMaterial) null else createUnlitInstance()

    val chunkInstance: T
        get() = dedicatedUnlitInstance ?: litInstance

    val ownsDedicatedChunkInstance: Boolean
        get() = dedicatedUnlitInstance != null

    /**
     * Replace the owned [litInstance] in place and return the previous handle so the caller can
     * unregister and defer-retire it after rebinding all live chunks.
     */
    fun replaceLitInstance(nextLitInstance: T): T {
        val previous = litInstance
        litInstance = nextLitInstance
        return previous
    }

    inline fun destroy(
        unregisterLit: (T) -> Unit,
        unregisterUnlit: (T) -> Unit,
        destroyInstance: (T) -> Unit,
    ) {
        unregisterLit(litInstance)
        destroyInstance(litInstance)
        dedicatedUnlitInstance?.let { unlit ->
            unregisterUnlit(unlit)
            destroyInstance(unlit)
        }
    }

    inline fun retire(
        retireLit: (T) -> Unit,
        retireUnlit: (T) -> Unit,
    ) {
        retireLit(litInstance)
        dedicatedUnlitInstance?.let { unlit ->
            retireUnlit(unlit)
        }
    }
}

/**
 * Pure-Kotlin teardown orchestrator for [TerrainRenderer] separating live neighbor eviction
 * (`deferGpuResources = true`) from flushed full renderer teardown (`deferGpuResources = false`).
 *
 * Chunk entities and mesh buffers are always detached/destroyed immediately so evicted terrain
 * disappears on the current frame. In live mode, owned `MaterialInstance`s are retired via
 * [retireMaterials] and owned textures (`composition`, allocated PBR arrays, and the four
 * `default*Array` fallbacks when [ownsDefaultArrays] is `true`) are enqueued via [retireTexture]
 * instead of destroyed synchronously. When a renderer borrows shared default arrays from
 * [SharedTerrainPbrResources], [ownsDefaultArrays] is `false` so live neighbor eviction leaves
 * the shared default textures alive for the root and remaining neighbors.
 */
internal fun <TEX : Any> teardownTerrainResources(
    deferGpuResources: Boolean,
    compositionTexture: TEX?,
    defaultDetailArray: TEX,
    defaultNormalArray: TEX,
    defaultMrArray: TEX,
    defaultEmissiveArray: TEX,
    resetChunksAndBuffers: () -> Unit,
    retireMaterials: () -> Unit,
    destroyMaterialsImmediately: () -> Unit,
    destroyPbrArrays: ((TEX) -> Unit) -> Unit,
    retireTexture: (TEX) -> Unit,
    destroyTextureImmediately: (TEX) -> Unit,
    clearCpuCaches: () -> Unit,
    ownsDefaultArrays: Boolean = true,
) {
    resetChunksAndBuffers()
    if (deferGpuResources) {
        retireMaterials()
        compositionTexture?.let(retireTexture)
        destroyPbrArrays(retireTexture)
        if (ownsDefaultArrays) {
            retireTexture(defaultDetailArray)
            retireTexture(defaultNormalArray)
            retireTexture(defaultMrArray)
            retireTexture(defaultEmissiveArray)
        }
    } else {
        destroyMaterialsImmediately()
        compositionTexture?.let(destroyTextureImmediately)
        destroyPbrArrays(destroyTextureImmediately)
        if (ownsDefaultArrays) {
            destroyTextureImmediately(defaultDetailArray)
            destroyTextureImmediately(defaultNormalArray)
            destroyTextureImmediately(defaultMrArray)
            destroyTextureImmediately(defaultEmissiveArray)
        }
    }
    clearCpuCaches()
}

internal const val DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS = 64f
internal const val DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS = 96f

internal fun sanitizeTerrainTriplanarFade(
    enabled: Boolean,
    fadeStartMeters: Float,
    fadeEndMeters: Float,
): Pair<Float, Float> {
    if (!enabled) return 0f to 0f
    val rawStart = if (fadeStartMeters.isFinite()) fadeStartMeters else DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS
    val rawEnd = if (fadeEndMeters.isFinite()) fadeEndMeters else DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS
    if (rawEnd <= 0f) {
        return DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS to DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS
    }
    val start = rawStart.coerceAtLeast(0f)
    val end = maxOf(rawEnd, start + 1f)
    return start to end
}

/**
 * Pure-Kotlin uniform replay for [TerrainRenderer]'s lit [MaterialInstance] (`terrain.mat` /
 * `terrain_low.mat`). Initializes or replays every cached composition, PBR layer array, channel
 * use flag, fallback color, PBR factor, UV transform/offset, tile scale, triplanar flag, and
 * underwater caustics uniform onto a fresh instance without re-uploading GPU textures.
 */
internal fun <TEX : Any> replayTerrainLitUniforms(
    pbrState: TerrainPbrLayerState,
    supportsSrgb8A8: Boolean,
    compositionTexture: TEX?,
    defaultCompositionTexture: TEX,
    detailArray: TEX?,
    defaultDetailArray: TEX,
    normalArray: TEX?,
    defaultNormalArray: TEX,
    mrArray: TEX?,
    defaultMrArray: TEX,
    emissiveArray: TEX?,
    defaultEmissiveArray: TEX,
    isTextureAlive: (TEX) -> Boolean,
    triplanarEnabled: Boolean,
    triplanarFadeStartMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS,
    triplanarFadeEndMeters: Float = DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
    causticsStrength: Float,
    causticsTimeSeconds: Float,
    causticsColorR: Float,
    causticsColorG: Float,
    causticsColorB: Float,
    bindComposition: (TEX) -> Unit,
    bindArraySampler: (String, TEX) -> Unit,
    setFloat: (String, Float) -> Unit,
    setFloat2: (String, Float, Float) -> Unit = { _, _, _ -> },
    setFloat3: (String, Float, Float, Float) -> Unit,
    setFloat4: (String, Float, Float, Float, Float) -> Unit,
) {
    val activeComposition = compositionTexture?.takeIf(isTextureAlive) ?: defaultCompositionTexture
    if (isTextureAlive(activeComposition)) {
        bindComposition(activeComposition)
    }
    for (i in 0..3) {
        val fallback = pbrState.appliedFallbacks[i]
        setFloat3("uFallback$i", fallback[0], fallback[1], fallback[2])
        val baseColor = pbrState.appliedBaseColorFactors[i]
        setFloat3("uBaseColorFactor$i", baseColor[0], baseColor[1], baseColor[2])
        val emissive = pbrState.appliedEmissiveFactors[i]
        setFloat3("uEmissiveFactor$i", emissive[0], emissive[1], emissive[2])
        val baseXf = pbrState.appliedBaseTransforms[i]
        setFloat4("uBaseXform$i", baseXf.m00, baseXf.m01, baseXf.m10, baseXf.m11)
        val normalXf = pbrState.appliedNormalTransforms[i]
        setFloat4("uNormalXform$i", normalXf.m00, normalXf.m01, normalXf.m10, normalXf.m11)
        val mrXf = pbrState.appliedMrTransforms[i]
        setFloat4("uMrXform$i", mrXf.m00, mrXf.m01, mrXf.m10, mrXf.m11)
        val occXf = pbrState.appliedOcclusionTransforms[i]
        setFloat4("uOcclusionXform$i", occXf.m00, occXf.m01, occXf.m10, occXf.m11)
        val emXf = pbrState.appliedEmissiveTransforms[i]
        setFloat4("uEmissiveXform$i", emXf.m00, emXf.m01, emXf.m10, emXf.m11)
    }
    rebindTerrainArraySamplers(
        detailArray = detailArray,
        defaultDetailArray = defaultDetailArray,
        normalArray = normalArray,
        defaultNormalArray = defaultNormalArray,
        mrArray = mrArray,
        defaultMrArray = defaultMrArray,
        emissiveArray = emissiveArray,
        defaultEmissiveArray = defaultEmissiveArray,
        isTextureAlive = isTextureAlive,
        bindSampler = bindArraySampler,
    )
    setFloat4(
        "uDetailUse",
        resolveTerrainSrgbUseFlag(pbrState.detailApplied[0], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.detailApplied[1], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.detailApplied[2], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.detailApplied[3], supportsSrgb8A8),
    )
    setFloat4(
        "uNormalUse",
        if (pbrState.normalApplied[0]) 1f else 0f,
        if (pbrState.normalApplied[1]) 1f else 0f,
        if (pbrState.normalApplied[2]) 1f else 0f,
        if (pbrState.normalApplied[3]) 1f else 0f,
    )
    setFloat4(
        "uMrUse",
        if (pbrState.mrApplied[0]) 1f else 0f,
        if (pbrState.mrApplied[1]) 1f else 0f,
        if (pbrState.mrApplied[2]) 1f else 0f,
        if (pbrState.mrApplied[3]) 1f else 0f,
    )
    setFloat4(
        "uOcclusionUse",
        pbrState.appliedOcclusionUse[0],
        pbrState.appliedOcclusionUse[1],
        pbrState.appliedOcclusionUse[2],
        pbrState.appliedOcclusionUse[3],
    )
    setFloat4(
        "uEmissiveUse",
        resolveTerrainSrgbUseFlag(pbrState.emissiveApplied[0], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.emissiveApplied[1], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.emissiveApplied[2], supportsSrgb8A8),
        resolveTerrainSrgbUseFlag(pbrState.emissiveApplied[3], supportsSrgb8A8),
    )
    setFloat4(
        "uRoughnessFactors",
        pbrState.appliedRoughness[0],
        pbrState.appliedRoughness[1],
        pbrState.appliedRoughness[2],
        pbrState.appliedRoughness[3],
    )
    setFloat4(
        "uMetallicFactors",
        pbrState.appliedMetallic[0],
        pbrState.appliedMetallic[1],
        pbrState.appliedMetallic[2],
        pbrState.appliedMetallic[3],
    )
    setFloat4(
        "uNormalScales",
        pbrState.appliedNormalScale[0],
        pbrState.appliedNormalScale[1],
        pbrState.appliedNormalScale[2],
        pbrState.appliedNormalScale[3],
    )
    setFloat4(
        "uOcclusionStrengths",
        pbrState.appliedOcclusionStrength[0],
        pbrState.appliedOcclusionStrength[1],
        pbrState.appliedOcclusionStrength[2],
        pbrState.appliedOcclusionStrength[3],
    )
    val baseXfs = pbrState.appliedBaseTransforms
    setFloat4("uBaseOffset01", baseXfs[0].offsetU, baseXfs[0].offsetV, baseXfs[1].offsetU, baseXfs[1].offsetV)
    setFloat4("uBaseOffset23", baseXfs[2].offsetU, baseXfs[2].offsetV, baseXfs[3].offsetU, baseXfs[3].offsetV)
    val normalXfs = pbrState.appliedNormalTransforms
    setFloat4("uNormalOffset01", normalXfs[0].offsetU, normalXfs[0].offsetV, normalXfs[1].offsetU, normalXfs[1].offsetV)
    setFloat4("uNormalOffset23", normalXfs[2].offsetU, normalXfs[2].offsetV, normalXfs[3].offsetU, normalXfs[3].offsetV)
    val mrXfs = pbrState.appliedMrTransforms
    setFloat4("uMrOffset01", mrXfs[0].offsetU, mrXfs[0].offsetV, mrXfs[1].offsetU, mrXfs[1].offsetV)
    setFloat4("uMrOffset23", mrXfs[2].offsetU, mrXfs[2].offsetV, mrXfs[3].offsetU, mrXfs[3].offsetV)
    val occXfs = pbrState.appliedOcclusionTransforms
    setFloat4("uOcclusionOffset01", occXfs[0].offsetU, occXfs[0].offsetV, occXfs[1].offsetU, occXfs[1].offsetV)
    setFloat4("uOcclusionOffset23", occXfs[2].offsetU, occXfs[2].offsetV, occXfs[3].offsetU, occXfs[3].offsetV)
    val emXfs = pbrState.appliedEmissiveTransforms
    setFloat4("uEmissiveOffset01", emXfs[0].offsetU, emXfs[0].offsetV, emXfs[1].offsetU, emXfs[1].offsetV)
    setFloat4("uEmissiveOffset23", emXfs[2].offsetU, emXfs[2].offsetV, emXfs[3].offsetU, emXfs[3].offsetV)
    setFloat("uTileScale", 256f / TerrainComposition.DETAIL_TILE_METRES)
    setFloat("uUseTriplanar", if (triplanarEnabled) 1f else 0f)
    val sanitizedFade = sanitizeTerrainTriplanarFade(
        enabled = triplanarEnabled,
        fadeStartMeters = triplanarFadeStartMeters,
        fadeEndMeters = triplanarFadeEndMeters,
    )
    setFloat2("uTriplanarFadeParams", sanitizedFade.first, sanitizedFade.second)
    setFloat("uUnderwaterCausticsStrength", causticsStrength)
    setFloat("uUnderwaterCausticsTime", causticsTimeSeconds)
    setFloat3("uUnderwaterCausticsColor", causticsColorR, causticsColorG, causticsColorB)
}

/**
 * The region's ground: a 256 x 256 height grid partitioned into an 8 x 8 grid of frustum-culled
 * lit chunks sharing one PBR terrain [MaterialInstance].
 */
class TerrainRenderer internal constructor(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: Materials,
    private val textures: GpuTextures,
    private val materialFetcher: MaterialFetcher? = null,
    private val textureFetcher: TextureFetcher? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    maxTextureDimension: Int = TERRAIN_PBR_ARRAY_DIMENSION,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    private val useLitMaterial: Boolean = true,
    sharedResources: SharedTerrainPbrResources?,
) : FilamentTerrainControlTarget {
    constructor(
        engine: Engine,
        scene: Scene,
        materials: Materials,
        textures: GpuTextures,
        materialFetcher: MaterialFetcher? = null,
        textureFetcher: TextureFetcher? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        maxTextureDimension: Int = TERRAIN_PBR_ARRAY_DIMENSION,
        textureDestroyer: FilamentTextureDestroyer? = null,
        useLitMaterial: Boolean = true,
    ) : this(
        engine = engine,
        scene = scene,
        materials = materials,
        textures = textures,
        materialFetcher = materialFetcher,
        textureFetcher = textureFetcher,
        deviceTier = deviceTier,
        maxTextureDimension = maxTextureDimension,
        textureDestroyer = textureDestroyer,
        useLitMaterial = useLitMaterial,
        sharedResources = null,
    )

    private val pbrState = TerrainPbrLayerState()
    private var currentDeviceTier: DeviceTier = deviceTier
    private var pbrArrayDimension: Int = resolveTerrainPbrArrayDimension(deviceTier, maxTextureDimension)
    private val ownsSharedResources: Boolean = sharedResources == null
    private val sharedPbrResources: SharedTerrainPbrResources = sharedResources ?: SharedTerrainPbrResources.create(
        engine = engine,
        supportsSrgb8A8 = textures.supportsSrgb8A8,
        deviceTier = deviceTier,
        maxTextureDimension = maxTextureDimension,
    )
    private val pbrArrayFormatProfile: TerrainPbrArrayFormatProfile = sharedPbrResources.formatProfile
    private val pbrStagingPool: NativeBufferPool = sharedPbrResources.stagingPool
    private val sliceCache: TerrainPbrSliceCache = sharedPbrResources.sliceCache
    private val uploadedSliceIds = HashSet<UUID>(16)
    private val uploadedPreparedKeys = HashSet<PreparedTerrainSliceKey>(16)
    private var lastTextureCapabilityUrl: String? = null
    internal val secondaryTrimCooldown: TerrainSecondaryTrimCooldown = TerrainSecondaryTrimCooldown()
    private var lastDetailUpdateNanos: Long = 0L
    private var hasDetailUpdateNanos: Boolean = false
    internal val chunkEntities = IntArray(TerrainChunkGrid.CHUNK_COUNT)
    internal val chunkFaces = arrayOfNulls<GpuFace>(TerrainChunkGrid.CHUNK_COUNT)
    internal val chunkInScene = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)

    /**
     * Resident GPU byte estimate for [TerrainRenderer]-owned 4-layer PBR texture arrays and the
     * 256x256 R8 terrain composition texture. Null-safe against `Unsafe.allocateInstance` fixtures.
     */
    val estimatedGpuTextureBytes: Long
        get() {
            val uploader: TerrainPbrArrayUploader<Texture>? = pbrArrayUploader
            val arrayBytes = uploader?.estimatedGpuBytes ?: 0L
            val compBytes = if (composition != null) Heightmap.SIZE.toLong() * Heightmap.SIZE.toLong() else 0L
            return arrayBytes + compBytes
        }

    /** Resident GPU geometry byte estimate for active terrain chunk buffers. */
    @Volatile var estimatedGeometryBytes: Long = 0L
        private set

    /** Number of terrain chunks currently attached to the Filament scene. */
    val activeDrawCalls: Int
        get() {
            var calls = 0
            for (i in 0 until TerrainChunkGrid.CHUNK_COUNT) if (chunkInScene[i] && chunkFaces[i] != null) calls++
            return calls
        }

    /** Total triangles across all terrain chunks currently attached to the Filament scene. */
    val activeTriangleCount: Int
        get() {
            var tris = 0
            for (i in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (chunkInScene[i]) chunkFaces[i]?.let { tris += it.indexCount / 3 }
            }
            return tris
        }
    private val chunkVisibilityBatch = EntityBatchBuffer(initialCapacity = TerrainChunkGrid.CHUNK_COUNT)
    private var composition: Texture? = null
    private var compositionValues: FloatArray? = null
    private var compositionBytes: ByteArray? = null
    private val compositionUploadBuffers = TerrainCompositionUploadBuffers()
    private val defaultDetailArray: Texture = sharedPbrResources.defaultDetailArray
    private val defaultNormalArray: Texture = sharedPbrResources.defaultNormalArray
    private val defaultMrArray: Texture = sharedPbrResources.defaultMrArray
    private val defaultEmissiveArray: Texture = sharedPbrResources.defaultEmissiveArray
    private val pbrArrayUploader: TerrainPbrArrayUploader<Texture>
    private val materialOwnership = TerrainMaterialOwnership(
        useLitMaterial = useLitMaterial,
        litInstance = materials.terrain.createInstance(),
        createUnlitInstance = { materials.createUnlitTerrainInstance() },
    )
    private val instance: MaterialInstance
        get() = materialOwnership.litInstance
    private val chunkMaterialInstance: MaterialInstance
        get() = materialOwnership.chunkInstance
    private val clampSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE,
    )
    private val rebuildThrottle = TerrainRebuildThrottle()
    private val chunkController = FilamentTerrainChunkController(
        sink = object : FilamentTerrainChunkSink<GpuFace> {
            override fun chunkVertexCount(chunk: GpuFace): Int = chunk.vertexCount

            override fun chunkIndexCount(chunk: GpuFace): Int = chunk.indexCount

            override fun updateChunkVertices(
                chunkIdx: Int,
                chunk: GpuFace,
                face: MeshFace,
            ): Boolean {
                val existingEntity = chunkEntities[chunkIdx]
                if (existingEntity == 0) return false
                val existingFace = chunk
                val scratch = face
                val updatedBounds = Geometry.updateVertices(engine, existingFace, scratch)
                if (updatedBounds != null) {
                    val rm = engine.renderableManager
                    val ri = rm.getInstance(existingEntity)
                    if (ri != 0) {
                        rm.setAxisAlignedBoundingBox(ri, updatedBounds)
                    }
                }
                return true
            }

            override fun uploadChunk(
                chunkIdx: Int,
                face: MeshFace,
                castShadows: Boolean,
            ): GpuFace {
                val newFace = Geometry.upload(engine, face)
                val e = EntityManager.get().create()
                RenderableManager.Builder(1)
                    .boundingBox(newFace.bounds)
                    .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, newFace.vb, newFace.ib, 0, newFace.indexCount)
                    .material(0, chunkMaterialInstance)
                    .culling(true)
                    // Spot and directional shadows: terrain shadow casting is distance-gated
                    // per chunk; receiveShadows stays enabled on lit hardware GPUs and off on
                    // software OpenGL ES unlit fallback.
                    .castShadows(castShadows)
                    .receiveShadows(useLitMaterial)
                    .build(engine, e)
                val prevBytes = chunkFaces[chunkIdx]?.estimatedGpuBytes() ?: 0L
                chunkEntities[chunkIdx] = e
                chunkFaces[chunkIdx] = newFace
                estimatedGeometryBytes = (estimatedGeometryBytes - prevBytes + newFace.estimatedGpuBytes()).coerceAtLeast(0L)
                if (visible) {
                    scene.addEntity(e)
                    chunkInScene[chunkIdx] = true
                }
                return newFace
            }

            override fun setChunkCastShadows(
                chunkIdx: Int,
                chunk: GpuFace,
                castShadows: Boolean,
            ) {
                val e = chunkEntities[chunkIdx]
                if (e == 0) return
                val rm = engine.renderableManager
                val ri = rm.getInstance(e)
                if (ri != 0) {
                    rm.setCastShadows(ri, castShadows)
                }
            }

            override fun destroyChunk(chunkIdx: Int, chunk: GpuFace) {
                val e = chunkEntities[chunkIdx]
                if (e != 0) {
                    if (chunkInScene[chunkIdx]) {
                        scene.remove(e)
                        chunkInScene[chunkIdx] = false
                    }
                    engine.destroyEntity(e)
                    EntityManager.get().destroy(e)
                    chunkEntities[chunkIdx] = 0
                }
                chunk.destroy(engine)
                chunkFaces[chunkIdx] = null
                estimatedGeometryBytes = (estimatedGeometryBytes - chunk.estimatedGpuBytes()).coerceAtLeast(0L)
            }

            override fun uploadComposition(
                heights: FloatArray,
                info: TerrainInfo?,
                gridX: Int,
                gridY: Int,
            ) {
                uploadCompositionTexture(heights, info, gridX, gridY)
            }
        },
        throttle = rebuildThrottle,
    )
    private var visible = true
    private var destroyed = false
    private var triplanarEnabled = false
    private var triplanarFadeStartMeters = 0f
    private var triplanarFadeEndMeters = 0f

    val isVisibleInScene: Boolean get() = chunkInScene.any { it }

    override fun setTriplanarEnabled(
        enabled: Boolean,
        fadeStartMeters: Float,
        fadeEndMeters: Float,
    ) {
        val (effectiveStart, effectiveEnd) = sanitizeTerrainTriplanarFade(
            enabled = enabled,
            fadeStartMeters = fadeStartMeters,
            fadeEndMeters = fadeEndMeters,
        )
        if (
            triplanarEnabled == enabled &&
            triplanarFadeStartMeters == effectiveStart &&
            triplanarFadeEndMeters == effectiveEnd
        ) {
            return
        }
        triplanarEnabled = enabled
        triplanarFadeStartMeters = effectiveStart
        triplanarFadeEndMeters = effectiveEnd
        instance.setParameter("uUseTriplanar", if (enabled) 1f else 0f)
        instance.setParameter("uTriplanarFadeParams", effectiveStart, effectiveEnd)
    }

    private val underwaterCausticsStateCache = UnderwaterCausticsStateCache()

    /**
     * Pushes tier-gated procedural underwater caustics uniforms onto `terrain.mat`.
     * Uses [UnderwaterCausticsStateCache] so disabled tiers and steady-state unfrozen daytime
     * frames incur zero JNI parameter updates.
     */
    override fun updateUnderwaterCaustics(
        strength: Float,
        timeSeconds: Float,
        colorR: Float,
        colorG: Float,
        colorB: Float,
        frozen: Boolean,
    ) {
        if (!underwaterCausticsStateCache.updateIfChanged(strength, timeSeconds, colorR, colorG, colorB, frozen)) return
        val cachedStrength = underwaterCausticsStateCache.strength
        instance.setParameter("uUnderwaterCausticsStrength", cachedStrength)
        if (cachedStrength > 0f) {
            instance.setParameter("uUnderwaterCausticsTime", underwaterCausticsStateCache.timeSeconds)
            instance.setParameter(
                "uUnderwaterCausticsColor",
                underwaterCausticsStateCache.color[0],
                underwaterCausticsStateCache.color[1],
                underwaterCausticsStateCache.color[2],
            )
        }
    }

    override fun setVisible(show: Boolean) {
        visible = show
        chunkVisibilityBatch.clear()
        for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
            val e = chunkEntities[idx]
            if (e == 0) continue
            if (show && !chunkInScene[idx]) {
                chunkVisibilityBatch.add(e)
                chunkInScene[idx] = true
            } else if (!show && chunkInScene[idx]) {
                chunkVisibilityBatch.add(e)
                chunkInScene[idx] = false
            }
        }
        if (show) {
            chunkVisibilityBatch.flush { entities -> scene.addEntities(entities) }
        } else {
            chunkVisibilityBatch.flush { entities -> scene.removeEntities(entities) }
        }
    }

    init {
        pbrArrayUploader = TerrainPbrArrayUploader(
            dim = pbrArrayDimension,
            supportsRgba8Mipmaps = textures.supportsRgba8Mipmaps,
            supportsSrgb8A8Mipmaps = resolveTerrainSrgbArrayMipmappable(
                supportsSrgb8A8 = textures.supportsSrgb8A8,
                supportsSrgb8A8Mipmaps = textures.supportsSrgb8A8Mipmaps,
                supportsRgba8Mipmaps = textures.supportsRgba8Mipmaps,
            ),
            stagingPool = pbrStagingPool,
            formatProfile = pbrArrayFormatProfile,
            createTexture = { dim, mipPlan ->
                createArrayTexture(dim, mipPlan, Texture.InternalFormat.RGBA8)
            },
            createSrgbTexture = { dim, mipPlan ->
                val format = if (textures.supportsSrgb8A8) {
                    Texture.InternalFormat.SRGB8_A8
                } else {
                    Texture.InternalFormat.RGBA8
                }
                createArrayTexture(dim, mipPlan, format)
            },
            createCompressedTexture = { dim, levels, pixelFormat, srgb, srgbHardwareDecode ->
                val colorSpace = if (srgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
                val internalFormat = GpuTextures.filamentInternalFormat(
                    format = pixelFormat,
                    colorSpace = colorSpace,
                    isSrgbSupported = { srgbHardwareDecode },
                )
                createCompressedArrayTexture(dim, levels, internalFormat)
            },
            bindTexture = { paramName, tex ->
                instance.setParameter(paramName, tex, materials.sampler)
            },
            uploadSlice = { tex, layer, level, width, height, buf, executor, callback ->
                tex.uploadImage(
                    engine,
                    level,
                    0,
                    0,
                    layer,
                    width,
                    height,
                    1,
                    buf,
                    Texture.Format.RGBA,
                    Texture.Type.UBYTE,
                    executor,
                    callback,
                )
            },
            uploadCompressedSlice = { tex, layer, level, width, height, buf, pixelFormat, srgb, srgbHardwareDecode, sizeInBytes, executor, callback ->
                val colorSpace = if (srgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
                val compressedType = requireNotNull(
                    GpuTextures.filamentCompressedType(
                        format = pixelFormat,
                        colorSpace = colorSpace,
                        isSrgbSupported = { srgbHardwareDecode },
                    ),
                ) { "Missing Filament CompressedType for $pixelFormat ($colorSpace)" }
                tex.uploadCompressedImage(
                    engine = engine,
                    level = level,
                    xOffset = 0,
                    yOffset = 0,
                    zOffset = layer,
                    width = width,
                    height = height,
                    depth = 1,
                    buffer = buf,
                    compressedType = compressedType,
                    compressedSizeInBytes = sizeInBytes,
                    callbackExecutor = executor,
                    callback = callback,
                )
            },
            generateMipmaps = { tex -> tex.generateMipmaps(engine) },
            destroyTexture = { tex ->
                if (textureDestroyer != null) textureDestroyer.destroyImmediately(tex) else engine.destroyTexture(tex)
            },
        )
        applyCachedUniformsToLitInstance(instance)
        materials.registerTerrainInstance(instance)
        if (materialOwnership.ownsDedicatedChunkInstance) {
            materials.registerUnlitTerrainInstance(chunkMaterialInstance)
        }
    }

    private fun applyCachedUniformsToLitInstance(target: MaterialInstance) {
        replayTerrainLitUniforms(
            pbrState = pbrState,
            supportsSrgb8A8 = pbrArrayFormatProfile.srgbHardwareDecode,
            compositionTexture = composition,
            defaultCompositionTexture = materials.white,
            detailArray = pbrArrayUploader.detailArrayTex,
            defaultDetailArray = defaultDetailArray,
            normalArray = pbrArrayUploader.normalArrayTex,
            defaultNormalArray = defaultNormalArray,
            mrArray = pbrArrayUploader.mrArrayTex,
            defaultMrArray = defaultMrArray,
            emissiveArray = pbrArrayUploader.emissiveArrayTex,
            defaultEmissiveArray = defaultEmissiveArray,
            isTextureAlive = ::isTextureBindable,
            triplanarEnabled = triplanarEnabled,
            triplanarFadeStartMeters = triplanarFadeStartMeters,
            triplanarFadeEndMeters = triplanarFadeEndMeters,
            causticsStrength = underwaterCausticsStateCache.strength,
            causticsTimeSeconds = underwaterCausticsStateCache.timeSeconds,
            causticsColorR = underwaterCausticsStateCache.color[0],
            causticsColorG = underwaterCausticsStateCache.color[1],
            causticsColorB = underwaterCausticsStateCache.color[2],
            bindComposition = { tex -> target.setParameter("uComposition", tex, clampSampler) },
            bindArraySampler = { paramName, tex -> target.setParameter(paramName, tex, materials.sampler) },
            setFloat = { name, v -> target.setParameter(name, v) },
            setFloat2 = { name, x, y -> target.setParameter(name, x, y) },
            setFloat3 = { name, x, y, z -> target.setParameter(name, x, y, z) },
            setFloat4 = { name, x, y, z, w -> target.setParameter(name, x, y, z, w) },
        )
    }

    /**
     * Replace the owned lit terrain [MaterialInstance] after [Materials.terrain] swaps in place
     * across a `usesLowTierLitMaterials` tier boundary. Replays all cached composition, PBR array,
     * triplanar, and caustics uniforms onto the replacement instance, registers it with [Materials]
     * (replaying cached lighting/projector/amblit/water-fog globals), rebinds every live chunk
     * entity via `RenderableManager.setMaterialInstanceAt`, and defers destruction of the previous
     * instance via [Materials.retireTerrainInstance].
     *
     * Must be invoked on the Filament render thread.
     */
    override fun replaceLitMaterial() {
        val nextInstance = materials.terrain.createInstance()
        applyCachedUniformsToLitInstance(nextInstance)
        val previousInstance = materialOwnership.replaceLitInstance(nextInstance)
        materials.registerTerrainInstance(nextInstance)
        if (useLitMaterial) {
            val rm = engine.renderableManager
            for (i in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                val entity = chunkEntities[i]
                if (entity == 0) continue
                val ri = rm.getInstance(entity)
                if (ri != 0) {
                    rm.setMaterialInstanceAt(ri, 0, chunkMaterialInstance)
                }
            }
        }
        materials.retireTerrainInstance(previousInstance)
    }

    /** Record all active Filament [MaterialInstance] native handles currently bound to live terrain chunks. */
    override fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
        for (i in 0 until TerrainChunkGrid.CHUNK_COUNT) {
            val entity = chunkEntities[i]
            if (entity == 0) continue
            val ri = rm.getInstance(entity)
            if (ri == 0) continue
            val handle = safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, 0))
            if (handle != 0L) {
                val _ = out.add(handle)
            }
        }
    }

    private fun createArrayTexture(
        dim: Int,
        mipPlan: GpuTextures.Companion.UncompressedMipPlan,
        format: Texture.InternalFormat,
    ): Texture = Texture.Builder()
        .width(dim)
        .height(dim)
        .depth(4)
        .levels(mipPlan.levels)
        .sampler(Texture.Sampler.SAMPLER_2D_ARRAY)
        .format(format)
        .usage(Texture.Usage.DEFAULT or mipPlan.usage)
        .build(engine)

    private fun createCompressedArrayTexture(
        dim: Int,
        levels: Int,
        format: Texture.InternalFormat,
    ): Texture = Texture.Builder()
        .width(dim)
        .height(dim)
        .depth(4)
        .levels(levels)
        .sampler(Texture.Sampler.SAMPLER_2D_ARRAY)
        .format(format)
        .usage(Texture.Usage.DEFAULT)
        .build(engine)

    private fun isTextureBindable(tex: Texture): Boolean = safeTextureNativeObject(tex) != 0L && textureDestroyer?.isPendingDestroy(tex) != true

    private fun retireTexture(tex: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(tex)
        } else if (safeTextureNativeObject(tex) != 0L) {
            engine.destroyTexture(tex)
        }
    }

    private fun destroyTextureImmediately(tex: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.destroyImmediately(tex)
        } else if (safeTextureNativeObject(tex) != 0L) {
            engine.destroyTexture(tex)
        }
    }

    private fun releasePbrArrayTextures() {
        val aliveInstance = safeMaterialNativeObject(instance) != 0L
        val detached = pbrArrayUploader.detachArrays()
        releaseTerrainPbrArrays(
            state = pbrState,
            detailArray = detached.detail,
            normalArray = detached.normal,
            mrArray = detached.mr,
            emissiveArray = detached.emissive,
            rebindDetailDefault = {
                if (aliveInstance && isTextureBindable(defaultDetailArray)) {
                    instance.setParameter("uDetailArray", defaultDetailArray, materials.sampler)
                }
            },
            rebindNormalDefault = {
                if (aliveInstance && isTextureBindable(defaultNormalArray)) {
                    instance.setParameter("uNormalArray", defaultNormalArray, materials.sampler)
                }
            },
            rebindMrDefault = {
                if (aliveInstance && isTextureBindable(defaultMrArray)) {
                    instance.setParameter("uMrArray", defaultMrArray, materials.sampler)
                }
            },
            rebindEmissiveDefault = {
                if (aliveInstance && isTextureBindable(defaultEmissiveArray)) {
                    instance.setParameter("uEmissiveArray", defaultEmissiveArray, materials.sampler)
                }
            },
            resetDetailUse = {
                if (aliveInstance) {
                    instance.setParameter("uDetailUse", 0f, 0f, 0f, 0f)
                }
            },
            resetNormalUse = {
                if (aliveInstance) {
                    instance.setParameter("uNormalUse", 0f, 0f, 0f, 0f)
                }
            },
            resetMrUse = {
                if (aliveInstance) {
                    instance.setParameter("uMrUse", 0f, 0f, 0f, 0f)
                }
            },
            resetEmissiveUse = {
                if (aliveInstance) {
                    instance.setParameter("uEmissiveUse", 0f, 0f, 0f, 0f)
                }
            },
            retireTexture = ::retireTexture,
            resetOcclusionUse = {
                if (aliveInstance) {
                    instance.setParameter("uOcclusionUse", 0f, 0f, 0f, 0f)
                }
            },
        )
    }

    private fun lastDetailUpdateNanosOrClock(): Long = if (hasDetailUpdateNanos) lastDetailUpdateNanos else System.nanoTime()

    private fun releaseSecondaryPbrArrayTextures() {
        val aliveInstance = safeMaterialNativeObject(instance) != 0L
        releaseUnusedSecondaryTerrainPbrArrays(
            state = pbrState,
            uploader = pbrArrayUploader,
            pbrEnabled = false,
            rebindNormalDefault = {
                if (aliveInstance && isTextureBindable(defaultNormalArray)) {
                    instance.setParameter("uNormalArray", defaultNormalArray, materials.sampler)
                }
            },
            rebindMrDefault = {
                if (aliveInstance && isTextureBindable(defaultMrArray)) {
                    instance.setParameter("uMrArray", defaultMrArray, materials.sampler)
                }
            },
            rebindEmissiveDefault = {
                if (aliveInstance && isTextureBindable(defaultEmissiveArray)) {
                    instance.setParameter("uEmissiveArray", defaultEmissiveArray, materials.sampler)
                }
            },
            resetNormalUse = {
                if (aliveInstance) {
                    instance.setParameter("uNormalUse", 0f, 0f, 0f, 0f)
                }
            },
            resetMrUse = {
                if (aliveInstance) {
                    instance.setParameter("uMrUse", 0f, 0f, 0f, 0f)
                }
            },
            resetOcclusionUse = {
                if (aliveInstance) {
                    instance.setParameter("uOcclusionUse", 0f, 0f, 0f, 0f)
                }
            },
            resetEmissiveUse = {
                if (aliveInstance) {
                    instance.setParameter("uEmissiveUse", 0f, 0f, 0f, 0f)
                }
            },
            retireTexture = ::retireTexture,
        )
    }

    /**
     * Three-tier terrain memory trim:
     * - [MemoryTrimTier.MODERATE]: trim staging pools and CPU slice caches; keep all 4 PBR arrays.
     * - [MemoryTrimTier.NORMAL]: trim staging/CPU caches, detach and retire secondary PBR arrays
     *   (`normalArrayTex`, `mrArrayTex`, `emissiveArrayTex`) after rebinding defaults, and start a
     *   bounded suppression cooldown so active frames do not immediately re-upload them.
     * - [MemoryTrimTier.AGGRESSIVE]: clear cooldown and release all 4 PBR arrays.
     */
    override fun trimMemory(tier: MemoryTrimTier) {
        trimMemory(tier, lastDetailUpdateNanosOrClock())
    }

    fun trimMemory(
        tier: MemoryTrimTier,
        nowNanos: Long,
    ) {
        compositionValues = null
        compositionBytes = null
        val uploadBuffers: TerrainCompositionUploadBuffers? = compositionUploadBuffers
        uploadBuffers?.clear()
        sliceCache.trim()
        pbrArrayUploader.trimStagingPool()
        pbrArrayUploader.clearCpuSlices()
        TerrainComposition.clearNoiseCache()
        when (tier) {
            MemoryTrimTier.MODERATE -> Unit

            MemoryTrimTier.NORMAL -> {
                releaseSecondaryPbrArrayTextures()
                secondaryTrimCooldown.activate(nowNanos)
            }

            MemoryTrimTier.AGGRESSIVE -> {
                secondaryTrimCooldown.clear()
                releasePbrArrayTextures()
            }
        }
    }

    /**
     * Trim terrain PBR staging caches and release secondary arrays ([aggressive] = false) or all
     * four PBR array textures ([aggressive] = true) after safely rebinding defaults.
     */
    override fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    /** Clear secondary PBR array suppression cooldown and terrain noise cache when teleporting to a new region. */
    fun onRegionChanged() {
        secondaryTrimCooldown.clear()
        TerrainComposition.clearNoiseCache()
    }

    /**
     * Update terrain PBR array resolution and slice cache capacity for a runtime [DeviceTier] or
     * [maxTextureDimension] change. Retires oversized/mismatched array textures cleanly so active
     * layers re-upload at the target resolution on subsequent [updateDetail] calls.
     */
    override fun updateDeviceTier(tier: DeviceTier) {
        updateDeviceTier(tier, TERRAIN_PBR_ARRAY_DIMENSION)
    }

    override fun updateDeviceTier(
        tier: DeviceTier,
        maxTextureDimension: Int,
    ) {
        val upgraded = tier.ordinal > currentDeviceTier.ordinal
        currentDeviceTier = tier
        if (upgraded) {
            secondaryTrimCooldown.clear()
        }
        val nextDim = resolveTerrainPbrArrayDimension(tier, maxTextureDimension)
        val nextCacheEntries = resolveTerrainPbrSliceCacheMaxEntries(tier)
        val dimChanged = nextDim != pbrArrayDimension
        val _ = sliceCache.updateConfig(nextDim, nextCacheEntries)
        pbrArrayDimension = nextDim
        pbrArrayUploader.updateDimension(nextDim)
        pbrArrayUploader.updateStagingLimits(tier)
        if (dimChanged) {
            pbrArrayUploader.trimStagingPool()
            releasePbrArrayTextures()
        }
    }

    /** Record all texture UUIDs currently bound to terrain detail and PBR material channels. */
    override fun collectActiveTextures(out: MutableSet<UUID>) {
        pbrState.collectActiveTextures(out)
    }

    /** Bind legacy diffuse or glTF 2.0 PBR terrain channels as they finish downloading. */
    @JvmOverloads
    fun updateDetail(
        info: TerrainInfo?,
        textureCapabilityUrl: String? = null,
        pbrEnabled: Boolean = true,
        nowNanos: Long = System.nanoTime(),
        rlvaCameraTextureOverride: RlvaCameraTextureOverride? = null,
    ) {
        lastDetailUpdateNanos = nowNanos
        hasDetailUpdateNanos = true
        if (textureCapabilityUrl != lastTextureCapabilityUrl) {
            lastTextureCapabilityUrl = textureCapabilityUrl
            sliceCache.clearRetryBackoffs()
        }
        if (info == null) return
        val allowSecondaryMaps = !secondaryTrimCooldown.isSuppressed(nowNanos)
        val srgbFormat = pbrArrayFormatProfile.srgbFormat
        val normalFormat = pbrArrayFormatProfile.normalFormat
        val mrFormat = pbrArrayFormatProfile.mrFormat
        val srgbHardwareDecode = pbrArrayFormatProfile.srgbHardwareDecode
        uploadedSliceIds.clear()
        uploadedPreparedKeys.clear()
        try {
            reconcileTerrainPbrLayers<TerrainPreparedSlice>(
                info = info,
                state = pbrState,
                pbrEnabled = pbrEnabled,
                allowSecondaryMaps = allowSecondaryMaps,
                rlvaCameraTextureOverride = rlvaCameraTextureOverride,
                requestMaterial = { id -> val _ = materialFetcher?.request(id) },
                peekMaterial = { id -> materialFetcher?.peek(id) },
                resolveDetailSlice = { id ->
                    sliceCache.requestOrGetPrepared(id, srgbFormat, TextureUsage.SRGB_COLOR, textureFetcher)
                        ?.also { prepared ->
                            if (prepared is TerrainPreparedSlice.Compressed) {
                                val _ = uploadedPreparedKeys.add(
                                    PreparedTerrainSliceKey(id, null, srgbFormat, TextureUsage.SRGB_COLOR),
                                )
                            } else {
                                val _ = uploadedSliceIds.add(id)
                            }
                        }
                },
                resolveNormalSlice = { id ->
                    sliceCache.requestOrGetPrepared(id, normalFormat, TextureUsage.TANGENT_NORMAL, textureFetcher)
                        ?.also { prepared ->
                            if (
                                prepared is TerrainPreparedSlice.Compressed ||
                                prepared is TerrainPreparedSlice.UncompressedMipChain
                            ) {
                                val _ = uploadedPreparedKeys.add(
                                    PreparedTerrainSliceKey(id, null, normalFormat, TextureUsage.TANGENT_NORMAL),
                                )
                            } else {
                                val _ = uploadedSliceIds.add(id)
                            }
                        }
                },
                resolveMrSlice = { id ->
                    sliceCache.requestOrGetPrepared(id, mrFormat, TextureUsage.LINEAR_DATA, textureFetcher)
                        ?.also { prepared ->
                            if (prepared is TerrainPreparedSlice.Compressed) {
                                val _ = uploadedPreparedKeys.add(
                                    PreparedTerrainSliceKey(id, null, mrFormat, TextureUsage.LINEAR_DATA),
                                )
                            } else {
                                val _ = uploadedSliceIds.add(id)
                            }
                        }
                },
                resolveCompositedOcclusionSlice = { _, mrId, occId ->
                    sliceCache.requestOrGetCompositedMr(mrId, occId, mrFormat, textureFetcher)
                        ?.also { prepared ->
                            if (prepared is TerrainPreparedSlice.Compressed) {
                                val _ = uploadedPreparedKeys.add(
                                    PreparedTerrainSliceKey(mrId, occId, mrFormat, TextureUsage.LINEAR_DATA),
                                )
                            } else {
                                val _ = uploadedSliceIds.add(occId)
                            }
                        }
                },
                resolveEmissiveSlice = { id ->
                    sliceCache.requestOrGetPrepared(id, srgbFormat, TextureUsage.SRGB_COLOR, textureFetcher)
                        ?.also { prepared ->
                            if (prepared is TerrainPreparedSlice.Compressed) {
                                val _ = uploadedPreparedKeys.add(
                                    PreparedTerrainSliceKey(id, null, srgbFormat, TextureUsage.SRGB_COLOR),
                                )
                            } else {
                                val _ = uploadedSliceIds.add(id)
                            }
                        }
                },
                uploadDetailSlice = { slot, prepared -> pbrArrayUploader.uploadDetailPreparedSlice(slot, prepared) },
                uploadNormalSlice = { slot, prepared -> pbrArrayUploader.uploadNormalPreparedSlice(slot, prepared) },
                uploadMrSlice = { slot, prepared -> pbrArrayUploader.uploadMrPreparedSlice(slot, prepared) },
                uploadOcclusionSlice = { slot, prepared -> pbrArrayUploader.uploadOcclusionPreparedSlice(slot, prepared) },
                uploadEmissiveSlice = { slot, prepared -> pbrArrayUploader.uploadEmissivePreparedSlice(slot, prepared) },
                updateDetailUse = { applied ->
                    instance.setParameter(
                        "uDetailUse",
                        resolveTerrainSrgbUseFlag(applied[0], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[1], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[2], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[3], srgbHardwareDecode),
                    )
                },
                updateNormalUse = { applied ->
                    instance.setParameter(
                        "uNormalUse",
                        if (applied[0]) 1f else 0f,
                        if (applied[1]) 1f else 0f,
                        if (applied[2]) 1f else 0f,
                        if (applied[3]) 1f else 0f,
                    )
                },
                updateMrUse = { applied ->
                    instance.setParameter(
                        "uMrUse",
                        if (applied[0]) 1f else 0f,
                        if (applied[1]) 1f else 0f,
                        if (applied[2]) 1f else 0f,
                        if (applied[3]) 1f else 0f,
                    )
                },
                updateEmissiveUse = { applied ->
                    instance.setParameter(
                        "uEmissiveUse",
                        resolveTerrainSrgbUseFlag(applied[0], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[1], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[2], srgbHardwareDecode),
                        resolveTerrainSrgbUseFlag(applied[3], srgbHardwareDecode),
                    )
                },
                updateFallbackColor = { slot, r, g, b -> instance.setParameter("uFallback$slot", r, g, b) },
                updateBaseColorFactor = { slot, r, g, b -> instance.setParameter("uBaseColorFactor$slot", r, g, b) },
                updateEmissiveFactor = { slot, r, g, b -> instance.setParameter("uEmissiveFactor$slot", r, g, b) },
                updateRoughnessFactors = { f -> instance.setParameter("uRoughnessFactors", f[0], f[1], f[2], f[3]) },
                updateMetallicFactors = { f -> instance.setParameter("uMetallicFactors", f[0], f[1], f[2], f[3]) },
                updateNormalScales = { f -> instance.setParameter("uNormalScales", f[0], f[1], f[2], f[3]) },
                updateOcclusionStrengths = { f -> instance.setParameter("uOcclusionStrengths", f[0], f[1], f[2], f[3]) },
                updateOcclusionUse = { f -> instance.setParameter("uOcclusionUse", f[0], f[1], f[2], f[3]) },
                updateBaseTransform = { slot, xf -> instance.setParameter("uBaseXform$slot", xf.m00, xf.m01, xf.m10, xf.m11) },
                updateBaseOffsets = { xfs ->
                    instance.setParameter("uBaseOffset01", xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    instance.setParameter("uBaseOffset23", xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                updateNormalTransform = { slot, xf -> instance.setParameter("uNormalXform$slot", xf.m00, xf.m01, xf.m10, xf.m11) },
                updateNormalOffsets = { xfs ->
                    instance.setParameter("uNormalOffset01", xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    instance.setParameter("uNormalOffset23", xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                updateMrTransform = { slot, xf -> instance.setParameter("uMrXform$slot", xf.m00, xf.m01, xf.m10, xf.m11) },
                updateMrOffsets = { xfs ->
                    instance.setParameter("uMrOffset01", xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    instance.setParameter("uMrOffset23", xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                updateOcclusionTransform = { slot, xf -> instance.setParameter("uOcclusionXform$slot", xf.m00, xf.m01, xf.m10, xf.m11) },
                updateOcclusionOffsets = { xfs ->
                    instance.setParameter("uOcclusionOffset01", xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    instance.setParameter("uOcclusionOffset23", xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                updateEmissiveTransform = { slot, xf -> instance.setParameter("uEmissiveXform$slot", xf.m00, xf.m01, xf.m10, xf.m11) },
                updateEmissiveOffsets = { xfs ->
                    instance.setParameter("uEmissiveOffset01", xfs[0].offsetU, xfs[0].offsetV, xfs[1].offsetU, xfs[1].offsetV)
                    instance.setParameter("uEmissiveOffset23", xfs[2].offsetU, xfs[2].offsetV, xfs[3].offsetU, xfs[3].offsetV)
                },
                onUnbindTexture = { textures.touch(it) },
                hasMrCompanionSlice = { slot -> pbrArrayUploader.hasMrRgbSlice(slot) },
                hasOcclusionCompanionSlice = { slot -> pbrArrayUploader.hasOccAlphaSlice(slot) },
            )
            sliceCache.evictAll(uploadedSliceIds)
            sliceCache.evictPrepared(uploadedPreparedKeys)
        } finally {
            uploadedSliceIds.clear()
            uploadedPreparedKeys.clear()
        }
        val aliveInstance = safeMaterialNativeObject(instance) != 0L
        releaseUnusedSecondaryTerrainPbrArrays(
            state = pbrState,
            uploader = pbrArrayUploader,
            pbrEnabled = pbrEnabled && allowSecondaryMaps && !shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false),
            rebindNormalDefault = {
                if (aliveInstance && isTextureBindable(defaultNormalArray)) {
                    instance.setParameter("uNormalArray", defaultNormalArray, materials.sampler)
                }
            },
            rebindMrDefault = {
                if (aliveInstance && isTextureBindable(defaultMrArray)) {
                    instance.setParameter("uMrArray", defaultMrArray, materials.sampler)
                }
            },
            rebindEmissiveDefault = {
                if (aliveInstance && isTextureBindable(defaultEmissiveArray)) {
                    instance.setParameter("uEmissiveArray", defaultEmissiveArray, materials.sampler)
                }
            },
            resetNormalUse = {
                if (aliveInstance) {
                    instance.setParameter("uNormalUse", 0f, 0f, 0f, 0f)
                }
            },
            resetMrUse = {
                if (aliveInstance) {
                    instance.setParameter("uMrUse", 0f, 0f, 0f, 0f)
                }
            },
            resetOcclusionUse = {
                if (aliveInstance) {
                    instance.setParameter("uOcclusionUse", 0f, 0f, 0f, 0f)
                }
            },
            resetEmissiveUse = {
                if (aliveInstance) {
                    instance.setParameter("uEmissiveUse", 0f, 0f, 0f, 0f)
                }
            },
            retireTexture = ::retireTexture,
        )
        pbrArrayUploader.flushDirtyMipmaps()
    }

    /** Rebind all terrain detail and PBR array samplers with the updated [Materials.sampler]. */
    override fun rebindDetailSamplers() {
        if (safeMaterialNativeObject(instance) == 0L) return
        rebindTerrainArraySamplers(
            detailArray = pbrArrayUploader.detailArrayTex,
            defaultDetailArray = defaultDetailArray,
            normalArray = pbrArrayUploader.normalArrayTex,
            defaultNormalArray = defaultNormalArray,
            mrArray = pbrArrayUploader.mrArrayTex,
            defaultMrArray = defaultMrArray,
            emissiveArray = pbrArrayUploader.emissiveArrayTex,
            defaultEmissiveArray = defaultEmissiveArray,
            isTextureAlive = ::isTextureBindable,
            bindSampler = { paramName, tex ->
                instance.setParameter(paramName, tex, materials.sampler)
            },
        )
    }

    /** Reset cached PBR slices, resolved materials, and bound detail/PBR uniforms for a live texture/material flush. */
    override fun resetPbrCaches() {
        secondaryTrimCooldown.clear()
        resetTerrainPbrCaches(
            state = pbrState,
            onUnbindTexture = { textures.touch(it) },
            resetSliceCache = { sliceCache.reset() },
            isMaterialAlive = { safeMaterialNativeObject(instance) != 0L },
            setFloat3 = { name, x, y, z -> instance.setParameter(name, x, y, z) },
            setFloat4 = { name, x, y, z, w -> instance.setParameter(name, x, y, z, w) },
        )
    }

    /**
     * Hook retained for [GpuTextures.onBeforeDestroyTexture] callers. Terrain detail and emissive
     * layers now upload into [TerrainRenderer]-owned `uDetailArray`/`uEmissiveArray` textures
     * rather than binding [GpuTextures]-owned per-slot textures directly.
     */
    fun onBeforeDestroyTexture(oldTexture: Texture, replacement: Texture?) = Unit

    /**
     * Rebuild dirty terrain chunks (budgeted per frame, nearest-to-camera first), update
     * composition texture when new patches arrive, and toggle per-chunk shadow casting by distance.
     */
    internal fun update(
        h: Heightmap,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        nowNanos: Long,
        step: Int = TerrainLodPolicy.STEP_FULL,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        effectiveLodFactor: Float = Float.NaN,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        minStep: Int = TerrainLodPolicy.STEP_FULL,
        maxChunksPerFrame: Int = FilamentTerrainChunkController.DEFAULT_MAX_CHUNKS_PER_FRAME,
        shadowRadiusMeters: Float = TerrainLodPolicy.DEFAULT_SHADOW_CAST_DISTANCE_METERS,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ): TerrainUpdateResult = chunkController.update(
        h = h,
        info = info,
        gridX = gridX,
        gridY = gridY,
        nowNanos = nowNanos,
        step = step,
        camX = camX,
        camY = camY,
        camZ = camZ,
        effectiveLodFactor = effectiveLodFactor,
        budgetTier = budgetTier,
        minStep = minStep,
        maxChunksPerFrame = maxChunksPerFrame,
        shadowRadiusMeters = shadowRadiusMeters,
        offsetX = offsetX,
        offsetY = offsetY,
        scaleX = scaleX,
        scaleY = scaleY,
        neighbors = neighbors,
    )

    private fun uploadCompositionTexture(
        heights: FloatArray,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
    ) {
        val n = Heightmap.SIZE
        val sampleCount = n * n
        val valuesScratch = compositionValues?.takeIf { it.size == sampleCount }
            ?: FloatArray(sampleCount).also { compositionValues = it }
        val bytesScratch = compositionBytes?.takeIf { it.size == sampleCount }
            ?: ByteArray(sampleCount).also { compositionBytes = it }
        val values = if (info != null) {
            TerrainComposition.compose(
                heights,
                n,
                TerrainComposition.Params(info.startHeights, info.heightRanges, gridX * 256.0, gridY * 256.0),
                valuesScratch,
            )
        } else {
            valuesScratch.fill(1.5f)
            valuesScratch
        }
        val bytes = TerrainComposition.toBytes(values, bytesScratch)
        val tex = composition ?: Texture.Builder()
            .width(n)
            .height(n)
            .levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.R8)
            .build(engine)
            .also { created ->
                composition = created
                instance.setParameter("uComposition", created, clampSampler)
            }
        val buf = compositionUploadBuffers.nextBuffer(bytes.size)
        for (j in n - 1 downTo 0) {
            buf.put(bytes, j * n, n)
        }
        buf.flip()
        tex.uploadImage(engine, 0, buf.duplicate().order(ByteOrder.nativeOrder()), Texture.Format.R, Texture.Type.UBYTE)
    }

    internal fun releaseOwnedPbrResources(destroyTexture: (Texture) -> Unit) {
        if (!ownsSharedResources) return
        destroyTexture(defaultDetailArray)
        destroyTexture(defaultNormalArray)
        destroyTexture(defaultMrArray)
        destroyTexture(defaultEmissiveArray)
        sliceCache.clear()
    }

    override fun destroy() {
        if (destroyed) return
        destroyed = true
        chunkController.reset()
        estimatedGeometryBytes = 0L
        compositionValues = null
        compositionBytes = null
        compositionUploadBuffers.clear()
        materialOwnership.destroy(
            unregisterLit = { materials.unregisterTerrainInstance(it) },
            unregisterUnlit = { materials.unregisterUnlitTerrainInstance(it) },
            destroyInstance = { engine.destroyMaterialInstance(it) },
        )
        composition?.let { engine.destroyTexture(it) }
        composition = null
        secondaryTrimCooldown.clear()
        pbrArrayUploader.destroy()
        releaseOwnedPbrResources(::destroyTextureImmediately)
        lastTextureCapabilityUrl = null
        pbrState.clearAll { textures.touch(it) }
    }

    override fun destroyDeferred() {
        if (destroyed) return
        destroyed = true
        val activeComposition = composition
        composition = null
        teardownTerrainResources(
            deferGpuResources = true,
            compositionTexture = activeComposition,
            defaultDetailArray = defaultDetailArray,
            defaultNormalArray = defaultNormalArray,
            defaultMrArray = defaultMrArray,
            defaultEmissiveArray = defaultEmissiveArray,
            resetChunksAndBuffers = {
                chunkController.reset()
                estimatedGeometryBytes = 0L
                compositionValues = null
                compositionBytes = null
                compositionUploadBuffers.clear()
            },
            retireMaterials = {
                materialOwnership.retire(
                    retireLit = { materials.retireTerrainInstance(it) },
                    retireUnlit = { materials.retireUnlitTerrainInstance(it) },
                )
            },
            destroyMaterialsImmediately = {},
            destroyPbrArrays = { releaseTexture ->
                pbrArrayUploader.destroy(onDestroyTexture = releaseTexture)
            },
            retireTexture = ::retireTexture,
            destroyTextureImmediately = ::destroyTextureImmediately,
            clearCpuCaches = {
                secondaryTrimCooldown.clear()
                if (ownsSharedResources) {
                    sliceCache.clear()
                }
                lastTextureCapabilityUrl = null
                pbrState.clearAll { textures.touch(it) }
            },
            ownsDefaultArrays = ownsSharedResources,
        )
    }
}
