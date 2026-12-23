package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import java.util.UUID

/**
 * Collects all non-null texture [UUID]s referenced by renderable prims in [objects], preserving
 * deterministic encounter order.
 */
internal fun collectActiveBuildStudioTextureIds(objects: Iterable<SimObject>): LinkedHashSet<UUID> {
    val active = LinkedHashSet<UUID>()
    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val textures = obj.textures ?: continue
        val defaultId = textures.default.textureId
        if (defaultId != FaceAppearance.NULL_ID) {
            val _ = active.add(defaultId)
        }
        for (faceIdx in textures.explicitFaces) {
            val id = textures.face(faceIdx).textureId
            if (id != FaceAppearance.NULL_ID) {
                val _ = active.add(id)
            }
        }
    }
    return active
}

/**
 * Selects up to `DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects` renderable prims for
 * synchronous GPU upload in [OfflineBuildStudioRenderer].
 *
 * Priority order when the scene exceeds the tier cap:
 * 1. Directly selected prims ([selectedLocalIds])
 * 2. Other prims belonging to selected linksets
 * 3. Remaining prims ordered by squared distance from world position to [cameraTarget]
 *
 * Ties within each priority bucket break deterministically by [SimObject.localId] ascending.
 */
internal fun selectBuildStudioPrimsForUpload(
    scene: SceneStore,
    selectedLocalIds: Collection<Long>,
    cameraTarget: Vec3,
    deviceTier: DeviceTier,
    objects: List<SimObject> = scene.snapshot(),
): List<SimObject> {
    val maxPrims = DeviceTierDefaults.forTier(deviceTier).maxDrawnObjects
    if (maxPrims <= 0) return emptyList()

    val renderable = ArrayList<SimObject>(objects.size)
    for (obj in objects) {
        if (!obj.isAvatar && obj.pcode == PCode.PRIM) {
            val _ = renderable.add(obj)
        }
    }
    if (renderable.size <= maxPrims) return renderable

    val selectedSet = HashSet<Long>(selectedLocalIds.size * 2 + 1)
    for (id in selectedLocalIds) {
        val _ = selectedSet.add(id)
    }

    val selectedLinksetIds = HashSet<Long>(selectedSet.size * 2 + 1)
    for (id in selectedSet) {
        val _ = selectedLinksetIds.add(id)
        val obj = scene.get(id) ?: continue
        for (member in scene.linksetMembers(obj)) {
            val _ = selectedLinksetIds.add(member.localId)
        }
    }

    class ScoredPrim(
        val obj: SimObject,
        val priority: Int,
        val distanceSq: Float,
    )

    val scored = ArrayList<ScoredPrim>(renderable.size)
    for (obj in renderable) {
        val priority = when {
            obj.localId in selectedSet -> 0
            obj.localId in selectedLinksetIds -> 1
            else -> 2
        }
        val worldPos = scene.worldTransform(obj)?.first ?: obj.position
        val dx = worldPos.x - cameraTarget.x
        val dy = worldPos.y - cameraTarget.y
        val dz = worldPos.z - cameraTarget.z
        val rawDistSq = dx * dx + dy * dy + dz * dz
        val distSq = if (rawDistSq.isFinite()) rawDistSq else Float.POSITIVE_INFINITY
        val _ = scored.add(ScoredPrim(obj = obj, priority = priority, distanceSq = distSq))
    }

    scored.sortWith(
        compareBy<ScoredPrim> { it.priority }
            .thenBy { it.distanceSq }
            .thenBy { it.obj.localId },
    )

    val result = ArrayList<SimObject>(maxPrims)
    for (i in 0 until maxPrims) {
        val _ = result.add(scored[i].obj)
    }
    return result
}

/**
 * Pure-Kotlin cumulative GPU texture budget, unreferenced eviction, and tier-cap controller for
 * [OfflineBuildStudioRenderer].
 *
 * Tracks resident GPU texture count and decoded byte footprint across multiple load passes against
 * [maxOfflineGpuTexturesForTier] and [DressingRoomTextureBudget.maxDecodedBytes], guaranteeing
 * flush + unbind-before-destroy whenever resident textures are evicted.
 */
internal class BuildStudioTextureBudgetController<T : Any>(
    private val textureCache: DressingRoomTextureCache<T>,
) {
    private val residentBytesById = LinkedHashMap<UUID, Long>()
    private val textureMetadataMap = LinkedHashMap<UUID, TextureData>()
    private val attemptedIds = LinkedHashSet<UUID>()

    var residentBytes: Long = 0L
        private set

    val residentCount: Int
        get() = textureCache.size

    val colorRequiresShaderSrgbDecode: Boolean
        get() = textureCache.colorRequiresShaderSrgbDecode

    val attemptedTextureIds: Set<UUID>
        get() = attemptedIds

    val textureMetadata: Map<UUID, TextureData>
        get() = textureMetadataMap

    fun colorTexture(id: UUID): T? = textureCache.colorTexture(id)

    fun metadataFor(id: UUID): TextureData? = textureMetadataMap[id]

    fun maxTextureCount(deviceTier: DeviceTier): Int = maxOfflineGpuTexturesForTier(deviceTier)

    fun maxDecodedBytes(deviceTier: DeviceTier): Long = DressingRoomTextureBudget.forDeviceTier(deviceTier).maxDecodedBytes

    fun remainingTextureSlots(deviceTier: DeviceTier): Int = (maxTextureCount(deviceTier) - residentCount).coerceAtLeast(0)

    fun remainingDecodedBytes(deviceTier: DeviceTier): Long = (maxDecodedBytes(deviceTier) - residentBytes).coerceAtLeast(0L)

    /**
     * Evicts any resident GPU texture whose [UUID] is no longer present in [activeTextureIds].
     * Flushes Filament once before unbinding and destroying evicted textures, and cleans up
     * corresponding metadata and attempted-ID entries. If [flushAndWait] returns `false`,
     * defers eviction and returns `0` without unbinding or destroying resident textures.
     */
    fun evictUnreferenced(
        activeTextureIds: Set<UUID>,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val toEvict = ArrayList<UUID>()
        for (id in residentBytesById.keys) {
            if (id !in activeTextureIds) {
                val _ = toEvict.add(id)
            }
        }
        val staleAttempts = attemptedIds.filter { it !in activeTextureIds && it !in residentBytesById }
        for (id in staleAttempts) {
            val _ = attemptedIds.remove(id)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Enforces [deviceTier] texture count and decoded byte caps against currently resident GPU
     * textures (e.g. after a runtime downgrade in `drainPendingDeviceTier()`), evicting oldest
     * entries first with flush + unbind-before-destroy. If [flushAndWait] returns `false`,
     * defers eviction and returns `0` without unbinding or destroying resident textures.
     */
    fun enforceTierCap(
        deviceTier: DeviceTier,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var projectedCount = residentCount
        var projectedBytes = residentBytes
        val toEvict = ArrayList<UUID>()
        for ((id, bytes) in residentBytesById) {
            if (projectedCount <= maxCount && projectedBytes <= maxBytes) break
            val _ = toEvict.add(id)
            projectedCount--
            projectedBytes = (projectedBytes - bytes).coerceAtLeast(0L)
        }
        if (toEvict.isEmpty()) return 0

        if (!flushAndWait()) return 0
        for (id in toEvict) {
            evictSingleIdLocked(
                id = id,
                onBeforeDestroyTexture = onBeforeDestroyTexture,
                destroyTexture = destroyTexture,
            )
        }
        return toEvict.size
    }

    /**
     * Clears non-resident entries from [attemptedTextureIds] so previously skipped or oversized
     * textures can be retried after a runtime [DeviceTier] upgrade.
     */
    fun clearUnresidentAttempts() {
        val iter = attemptedIds.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in residentBytesById) {
                iter.remove()
            }
        }
    }

    /**
     * Returns active texture IDs that are neither resident nor previously attempted, or an empty
     * list when the cumulative tier count or byte budget is already exhausted.
     */
    fun selectMissingIdsToLoad(
        activeTextureIds: Iterable<UUID>,
        deviceTier: DeviceTier,
    ): List<UUID> {
        if (remainingTextureSlots(deviceTier) <= 0 || remainingDecodedBytes(deviceTier) <= 0L) {
            return emptyList()
        }
        val missing = ArrayList<UUID>()
        for (id in activeTextureIds) {
            if (id !in residentBytesById && id !in attemptedIds) {
                val _ = missing.add(id)
            }
        }
        return missing
    }

    fun markAttempted(id: UUID) {
        val _ = attemptedIds.add(id)
    }

    /**
     * Uploads decoded textures to [textureCache] while enforcing cumulative [deviceTier] count and
     * decoded byte ceilings. Textures skipped due to exhausted budget are NOT added to
     * [attemptedTextureIds] so they remain eligible once space opens up.
     */
    fun commitDecodedTextures(
        decoded: Map<UUID, TextureData>,
        deviceTier: DeviceTier,
        createTexture: (TextureData, Texture.InternalFormat) -> T?,
    ): Int {
        if (decoded.isEmpty()) return 0
        val maxCount = maxTextureCount(deviceTier)
        val maxBytes = maxDecodedBytes(deviceTier)
        var uploadedCount = 0
        for ((id, texData) in decoded) {
            if (id in residentBytesById) continue
            val texBytes = texData.levels.sumOf { it.size.toLong() }
            if (texBytes <= 0L) continue
            if (residentCount >= maxCount || residentBytes + texBytes > maxBytes) {
                continue
            }
            val key = DressingRoomTextureKey(id, TextureColorSpace.SRGB)
            textureCache.uploadMissing(
                keys = listOf(key),
                decoded = mapOf(id to texData),
                createTexture = createTexture,
            )
            if (textureCache.colorTexture(id) != null) {
                residentBytesById[id] = texBytes
                residentBytes += texBytes
                textureMetadataMap[id] = TextureData(
                    width = texData.width,
                    height = texData.height,
                    hasAlpha = texData.hasAlpha,
                    levels = emptyList(),
                    isFullyTransparent = texData.isFullyTransparent,
                    isTopDown = texData.isTopDown,
                )
                val _ = attemptedIds.add(id)
                uploadedCount++
            }
        }
        return uploadedCount
    }

    /**
     * Evicts all resident GPU textures, unbinding each before destruction, and clears metadata and
     * evicted entries from [attemptedTextureIds].
     */
    fun evictAll(
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ): Int {
        val evictedIds = residentBytesById.keys.toList()
        textureCache.destroyAll { tex ->
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        residentBytesById.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        for (id in evictedIds) {
            val _ = attemptedIds.remove(id)
        }
        return evictedIds.size
    }

    /** Drops all CPU-side tracking without touching native GPU handles (abandoned teardown). */
    fun clearCpuOnly() {
        textureCache.clear()
        residentBytesById.clear()
        residentBytes = 0L
        textureMetadataMap.clear()
        attemptedIds.clear()
    }

    private fun evictSingleIdLocked(
        id: UUID,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
    ) {
        for (tex in textureCache.remove(id)) {
            onBeforeDestroyTexture(tex)
            destroyTexture(tex)
        }
        val removedBytes = residentBytesById.remove(id) ?: 0L
        residentBytes = (residentBytes - removedBytes).coerceAtLeast(0L)
        val _ = textureMetadataMap.remove(id)
        val _ = attemptedIds.remove(id)
    }
}

internal data class BuildStudioTrimResult(
    val completed: Boolean,
    val evictedTextures: Int,
)

/**
 * Pure-Kotlin coordinator for non-aggressive memory-trim eviction and lazy post-trim texture
 * reload in [OfflineBuildStudioRenderer].
 */
internal class BuildStudioTrimCoordinator<T : Any>(
    private val textureController: BuildStudioTextureBudgetController<T>,
) {
    @Volatile
    var texturesEvictedByTrim: Boolean = false
        private set

    fun executeNormalTrim(
        cancelTextureLoad: () -> Unit,
        clearPrimScene: () -> Unit,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
        trimMaterials: () -> Unit,
        reclaimRetiredMaterials: () -> Unit,
        clearStagingPool: () -> Unit,
        clearSessionCaches: () -> Unit,
        releaseScratchBuffers: () -> Unit,
        markSceneGeometryDirty: () -> Unit,
        requestActiveFrameIfVisible: () -> Unit,
    ): BuildStudioTrimResult {
        cancelTextureLoad()
        if (!flushAndWait()) {
            clearStagingPool()
            clearSessionCaches()
            releaseScratchBuffers()
            return BuildStudioTrimResult(completed = false, evictedTextures = 0)
        }
        clearPrimScene()
        val evictedCount = textureController.evictAll(
            onBeforeDestroyTexture = onBeforeDestroyTexture,
            destroyTexture = destroyTexture,
        )
        trimMaterials()
        reclaimRetiredMaterials()
        clearStagingPool()
        clearSessionCaches()
        releaseScratchBuffers()
        if (evictedCount > 0) {
            texturesEvictedByTrim = true
        }
        markSceneGeometryDirty()
        requestActiveFrameIfVisible()
        return BuildStudioTrimResult(completed = true, evictedTextures = evictedCount)
    }

    /**
     * Triggers [startTextureLoad] at most once after a normal trim evicted GPU textures, only when
     * rendering is active with a valid `SwapChain` and no texture load job is currently running.
     */
    fun reloadEvictedTexturesIfNeeded(
        hasValidSwapChain: Boolean,
        isLoadRunning: Boolean,
        startTextureLoad: () -> Unit,
    ): Boolean {
        if (!texturesEvictedByTrim || !hasValidSwapChain || isLoadRunning) {
            return false
        }
        texturesEvictedByTrim = false
        startTextureLoad()
        return true
    }

    fun onTexturesUploaded() {
        texturesEvictedByTrim = false
    }
}
