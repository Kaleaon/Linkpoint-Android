package app.linkpoint.viewer.world

import android.graphics.Bitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LIGHT_FAR_CLIP
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightCandidate
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.resolveFilamentLights
import app.linkpoint.core.scene.selectNearbyLights
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoatIridescence
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import com.google.android.filament.Texture
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Pure-Kotlin render quality and frame-pacing profile for [OfflineBuildStudioRenderer].
 */
internal data class BuildStudioRenderProfile(
    val deviceTier: DeviceTier,
    val capTo30Fps: Boolean,
    val antiAliasingEnabled: Boolean,
    val resolutionProfile: WorldRenderOptimization.RenderResolutionProfile,
    val anisotropyLevel: Float = 0f,
    val shadowsEnabled: Boolean = false,
    val shadowMapSize: Int = 0,
    val ssaoEnabled: Boolean = false,
    val ssaoResolution: Float = 0.5f,
    val ssaoQuality: FilamentQualityLevel = FilamentQualityLevel.LOW,
    val screenSpaceRefractionEnabled: Boolean = false,
    val hdrColorBufferQuality: FilamentQualityLevel = FilamentQualityLevel.HIGH,
    val dithering: FilamentDithering = FilamentDithering.NONE,
)

internal fun resolveBuildStudioRenderProfile(
    deviceTier: DeviceTier,
    postProcessingSupported: Boolean,
    batterySaverEnabled: Boolean = false,
    thermalTier: ThermalHeadroomTier = ThermalHeadroomTier.NORMAL,
    gameMode: AndroidGameMode = AndroidGameMode.UNSUPPORTED,
): BuildStudioRenderProfile {
    val isConstrained = deviceTier == DeviceTier.CONSTRAINED
    val effectiveBatteryEco = batterySaverEnabled || gameMode == AndroidGameMode.BATTERY
    val dynamicResolutionEnabled = isConstrained || effectiveBatteryEco || thermalTier != ThermalHeadroomTier.NORMAL
    val base = resolveStudioBaseRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        dynamicResolutionEnabled = dynamicResolutionEnabled,
        batterySaverEnabled = batterySaverEnabled,
        thermalTier = thermalTier,
        gameMode = gameMode,
    )
    return BuildStudioRenderProfile(
        deviceTier = deviceTier,
        capTo30Fps = base.capTo30Fps,
        antiAliasingEnabled = base.antiAliasingEnabled,
        resolutionProfile = base.resolutionProfile,
        anisotropyLevel = base.anisotropyLevel,
        shadowsEnabled = base.shadowsEnabled,
        shadowMapSize = base.shadowMapSize,
        ssaoEnabled = base.ssaoEnabled,
        ssaoResolution = base.ssaoResolution,
        ssaoQuality = base.ssaoQuality,
        screenSpaceRefractionEnabled = base.screenSpaceRefractionEnabled,
        hdrColorBufferQuality = base.hdrColorBufferQuality,
        dithering = base.dithering,
    )
}

/**
 * Immutable token representing an active cached-texture decode batch started by
 * [BuildStudioTextureLoadQueue].
 */
internal data class BuildStudioTextureLoadBatch(
    val generation: Long,
    val ids: List<UUID>,
)

/**
 * Pure-Kotlin texture load queue coordinator for [OfflineBuildStudioRenderer].
 *
 * Tracks [pendingTextureIds], [inFlightTextureIds], and [attemptedTextureIds] separately so
 * overlapping scene edits queue newly discovered texture UUIDs without cancelling an active
 * decode batch, record UUIDs in [attemptedTextureIds] only after completion, and release
 * [inFlightTextureIds] on cancellation so interrupted textures remain retryable.
 */
internal class BuildStudioTextureLoadQueue {
    private val lock = Any()
    private val pendingIds = LinkedHashSet<UUID>()
    private val inFlightIds = LinkedHashSet<UUID>()
    private val attemptedIds = LinkedHashSet<UUID>()
    private var nextGeneration: Long = 0L
    private var activeBatchGeneration: Long = 0L

    val pendingTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(pendingIds) }

    val inFlightTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(inFlightIds) }

    val attemptedTextureIds: Set<UUID>
        get() = synchronized(lock) { LinkedHashSet(attemptedIds) }

    val isBatchRunning: Boolean
        get() = synchronized(lock) { inFlightIds.isNotEmpty() }

    val hasPending: Boolean
        get() = synchronized(lock) { pendingIds.isNotEmpty() }

    /**
     * Enqueues [ids] that are not already pending, in-flight, or completed in [attemptedIds].
     * Returns `true` if at least one new UUID was added to [pendingTextureIds].
     */
    fun enqueue(ids: Iterable<UUID>): Boolean = synchronized(lock) {
        var addedAny = false
        for (id in ids) {
            if (id !in pendingIds && id !in inFlightIds && id !in attemptedIds) {
                val _ = pendingIds.add(id)
                addedAny = true
            }
        }
        addedAny
    }

    /**
     * Enqueues new eligible UUIDs from [prioritizedIds] and reorders existing [pendingTextureIds]
     * so higher-priority entries decode ahead of lower-priority pending entries. Any previously
     * pending UUIDs absent from [prioritizedIds] remain queued after the prioritized entries in
     * their original relative order. Returns `true` if at least one new UUID was added.
     */
    fun enqueuePrioritized(prioritizedIds: Iterable<UUID>): Boolean = synchronized(lock) {
        var addedAny = false
        val reordered = LinkedHashSet<UUID>()
        for (id in prioritizedIds) {
            if (id in pendingIds) {
                val _ = reordered.add(id)
            } else if (id !in inFlightIds && id !in attemptedIds) {
                val _ = reordered.add(id)
                addedAny = true
            }
        }
        for (id in pendingIds) {
            val _ = reordered.add(id)
        }
        pendingIds.clear()
        val _ = pendingIds.addAll(reordered)
        addedAny
    }

    /**
     * Moves all currently pending UUIDs into [inFlightTextureIds] and returns a new
     * [BuildStudioTextureLoadBatch] if no batch is currently running and [pendingTextureIds]
     * is non-empty; otherwise returns `null`.
     */
    fun startNextBatch(): BuildStudioTextureLoadBatch? = synchronized(lock) {
        if (inFlightIds.isNotEmpty() || pendingIds.isEmpty()) return@synchronized null
        val batchIds = ArrayList<UUID>(pendingIds)
        pendingIds.clear()
        val _ = inFlightIds.addAll(batchIds)
        val generation = ++nextGeneration
        activeBatchGeneration = generation
        BuildStudioTextureLoadBatch(generation = generation, ids = batchIds)
    }

    fun isActiveBatch(batch: BuildStudioTextureLoadBatch): Boolean = synchronized(lock) {
        activeBatchGeneration == batch.generation && batch.generation != 0L
    }

    /**
     * Completes [batch], removing its UUIDs from [inFlightTextureIds] and recording only
     * [completedIds] (uploaded textures, cache misses, or decode errors) in [attemptedTextureIds].
     * UUIDs omitted from [completedIds] (e.g. skipped due to texture budget limits) remain
     * eligible for future loads; any omitted UUID present in [requeueActiveIds] is immediately
     * returned to [pendingTextureIds] so follow-up batches can drain it without another edit.
     */
    fun completeBatch(
        batch: BuildStudioTextureLoadBatch,
        completedIds: Iterable<UUID>,
        requeueActiveIds: Set<UUID> = emptySet(),
    ): Boolean = synchronized(lock) {
        if (activeBatchGeneration != batch.generation || batch.generation == 0L) {
            return@synchronized false
        }
        val completedSet = if (completedIds is Set<UUID>) completedIds else completedIds.toSet()
        val _ = inFlightIds.removeAll(batch.ids.toSet())
        for (id in completedSet) {
            val _ = attemptedIds.add(id)
            val _ = pendingIds.remove(id)
        }
        if (requeueActiveIds.isNotEmpty()) {
            for (id in batch.ids) {
                if (id in requeueActiveIds && id !in completedSet && id !in attemptedIds && id !in inFlightIds) {
                    val _ = pendingIds.add(id)
                }
            }
        }
        if (inFlightIds.isEmpty()) {
            activeBatchGeneration = 0L
        }
        true
    }

    /**
     * Releases [batch] from [inFlightTextureIds] without marking any of its UUIDs as attempted
     * (used in a `finally` block when a decode batch is cancelled or aborted early).
     */
    fun releaseBatch(batch: BuildStudioTextureLoadBatch) {
        synchronized(lock) {
            if (activeBatchGeneration != batch.generation || batch.generation == 0L) {
                return
            }
            val _ = inFlightIds.removeAll(batch.ids.toSet())
            if (inFlightIds.isEmpty()) {
                activeBatchGeneration = 0L
            }
        }
    }

    /** Removes UUIDs no longer referenced by the scene from pending and attempted sets. */
    fun pruneUnreferenced(activeTextureIds: Set<UUID>) {
        synchronized(lock) {
            val _ = pendingIds.retainAll(activeTextureIds)
            val _ = attemptedIds.retainAll(activeTextureIds)
        }
    }

    /** Synchronizes [attemptedTextureIds] with external eviction or tier-upgrade resets. */
    fun retainAttempted(attempted: Set<UUID>) {
        synchronized(lock) {
            val _ = attemptedIds.retainAll(attempted)
        }
    }

    /** Drops queued pending UUIDs without marking them attempted (e.g. when budget is exhausted). */
    fun clearPending() {
        synchronized(lock) {
            pendingIds.clear()
        }
    }

    /** Cancels pending and in-flight tracking without clearing completed [attemptedTextureIds]. */
    fun clearPendingAndInFlight() {
        synchronized(lock) {
            pendingIds.clear()
            inFlightIds.clear()
            nextGeneration++
            activeBatchGeneration = 0L
        }
    }

    /** Resets all pending, in-flight, and attempted tracking during renderer teardown. */
    fun clear() {
        synchronized(lock) {
            pendingIds.clear()
            inFlightIds.clear()
            attemptedIds.clear()
            nextGeneration++
            activeBatchGeneration = 0L
        }
    }
}

internal data class BuildStudioBatchDecodeResult(
    val decodedMap: Map<UUID, TextureData>,
    val missedIds: List<UUID>,
)

/**
 * Pure-Kotlin background batch decode helper for [OfflineBuildStudioRenderer].
 *
 * Iterates through [batchIds], enforcing copy-adjusted slot and decoded-byte budgets across all
 * required [TextureColorSpace] copies. Entries that exceed remaining slots or copy-adjusted bytes
 * are skipped so smaller queued textures behind them can still decode and upload.
 */
internal fun decodeBuildStudioTextureLoadBatch(
    batchIds: Iterable<UUID>,
    batchRequiredColorSpaces: Map<UUID, Set<TextureColorSpace>>,
    remainingSlots: Int,
    remainingBytes: Long,
    decodeTexture: (UUID) -> TextureData?,
): BuildStudioBatchDecodeResult {
    val decodedMap = LinkedHashMap<UUID, TextureData>()
    val missedIds = ArrayList<UUID>()
    if (remainingSlots <= 0 || remainingBytes <= 0L) {
        return BuildStudioBatchDecodeResult(
            decodedMap = decodedMap,
            missedIds = missedIds,
        )
    }
    var plannedSlots = 0
    var decodedBytes = 0L
    for (id in batchIds) {
        if (plannedSlots >= remainingSlots || decodedBytes >= remainingBytes) break
        val spaces = batchRequiredColorSpaces[id].orEmpty().ifEmpty { setOf(TextureColorSpace.SRGB) }
        val neededCopies = spaces.size.coerceAtLeast(1)
        if (neededCopies > remainingSlots - plannedSlots) continue
        val decoded = decodeTexture(id)
        if (decoded == null) {
            val _ = missedIds.add(id)
            continue
        }
        val texBytes = decoded.levels.sumOf { it.size.toLong() }
        val requiredBytes = texBytes * neededCopies.toLong()
        if (requiredBytes > remainingBytes - decodedBytes) continue
        decodedMap[id] = decoded
        plannedSlots += neededCopies
        decodedBytes += requiredBytes
    }
    return BuildStudioBatchDecodeResult(
        decodedMap = decodedMap,
        missedIds = missedIds,
    )
}

internal data class BuildStudioBatchCommitResult(
    val uploadedCount: Int,
    val completedIds: Set<UUID>,
    val skippedStaleDecodedCount: Int,
    val shouldLaunchNextBatch: Boolean,
)

/**
 * Pure-Kotlin main-thread batch completion helper for [OfflineBuildStudioRenderer].
 *
 * Filters [decodedMap] and [missedIds] against [activeRequiredColorSpaces] before uploading or
 * recording attempts, re-queues active unuploaded [BuildStudioTextureLoadBatch.ids] when
 * remaining texture budget allows another load (and the batch either made progress or its tier
 * budget expanded mid-batch), and indicates whether a follow-up batch should launch immediately.
 */
internal fun <T : Any> finishBuildStudioTextureLoadBatch(
    batch: BuildStudioTextureLoadBatch,
    decodedMap: Map<UUID, TextureData>,
    missedIds: Iterable<UUID>,
    activeRequiredColorSpaces: Map<UUID, Set<TextureColorSpace>>,
    initialMaxSlots: Int,
    initialMaxBytes: Long,
    currentDeviceTier: DeviceTier,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    createTexture: (TextureData, Texture.InternalFormat) -> T?,
): BuildStudioBatchCommitResult {
    val completedIds = LinkedHashSet<UUID>()
    for (id in missedIds) {
        if (id !in activeRequiredColorSpaces) continue
        textureBudgetController.markAttempted(id)
        val _ = completedIds.add(id)
    }

    val filteredDecoded = LinkedHashMap<UUID, TextureData>()
    val filteredRequiredColorSpaces = LinkedHashMap<UUID, Set<TextureColorSpace>>()
    var skippedStaleDecodedCount = 0
    for ((id, texData) in decodedMap) {
        val activeSpaces = activeRequiredColorSpaces[id]
        if (activeSpaces == null) {
            skippedStaleDecodedCount++
            continue
        }
        filteredDecoded[id] = texData
        filteredRequiredColorSpaces[id] = activeSpaces.ifEmpty { setOf(TextureColorSpace.SRGB) }
    }

    var uploadedCount = 0
    if (filteredDecoded.isNotEmpty()) {
        uploadedCount = textureBudgetController.commitDecodedTextures(
            decoded = filteredDecoded,
            deviceTier = currentDeviceTier,
            requiredColorSpaces = filteredRequiredColorSpaces,
            createTexture = createTexture,
        )
        for (id in filteredDecoded.keys) {
            val spaces = filteredRequiredColorSpaces[id].orEmpty().ifEmpty { setOf(TextureColorSpace.SRGB) }
            if (textureBudgetController.hasAllColorSpaces(id, spaces)) {
                val _ = completedIds.add(id)
            }
        }
    }

    val remainingSlots = textureBudgetController.remainingTextureSlots(currentDeviceTier)
    val remainingBytes = textureBudgetController.remainingDecodedBytes(currentDeviceTier)
    val hasRemainingBudget = remainingSlots > 0 && remainingBytes > 0L
    val budgetExpanded = textureBudgetController.maxTextureCount(currentDeviceTier) > initialMaxSlots ||
        textureBudgetController.maxDecodedBytes(currentDeviceTier) > initialMaxBytes
    val madeProgress = uploadedCount > 0 || completedIds.isNotEmpty() || skippedStaleDecodedCount > 0
    val requeueActiveIds = if (hasRemainingBudget && (budgetExpanded || madeProgress)) {
        activeRequiredColorSpaces.keys
    } else {
        emptySet()
    }
    val _ = textureLoadQueue.completeBatch(
        batch = batch,
        completedIds = completedIds,
        requeueActiveIds = requeueActiveIds,
    )
    return BuildStudioBatchCommitResult(
        uploadedCount = uploadedCount,
        completedIds = completedIds,
        skippedStaleDecodedCount = skippedStaleDecodedCount,
        shouldLaunchNextBatch = textureLoadQueue.hasPending && hasRemainingBudget,
    )
}

internal data class BuildStudioPreparedBatchDecodeResult(
    val preparedMap: Map<DressingRoomTextureKey, TextureData>,
    val missedIds: List<UUID>,
)

/**
 * Usage-aware background batch decode + mip-chain preparation helper for
 * [OfflineBuildStudioRenderer].
 *
 * Decodes each queued texture UUID once, then runs [prepareStudioTextureMipChain] for each
 * required [TextureUsage] (`SRGB_COLOR`, `LINEAR_DATA`, `TANGENT_NORMAL`) on the worker thread
 * and enforces slot and compressed/mip-chain GPU byte budgets.
 */
internal fun decodeBuildStudioPreparedTextureLoadBatch(
    batchIds: Iterable<UUID>,
    batchRequiredUsages: Map<UUID, Set<TextureUsage>>,
    remainingSlots: Int,
    remainingBytes: Long,
    capabilities: StudioTextureUploadCapabilities,
    blockCompressor: TextureBlockCompressor? = NativeTextureCompressor,
    decodeTexture: (UUID) -> TextureData?,
): BuildStudioPreparedBatchDecodeResult {
    val preparedMap = LinkedHashMap<DressingRoomTextureKey, TextureData>()
    val missedIds = ArrayList<UUID>()
    if (remainingSlots <= 0 || remainingBytes <= 0L) {
        return BuildStudioPreparedBatchDecodeResult(
            preparedMap = preparedMap,
            missedIds = missedIds,
        )
    }
    var plannedSlots = 0
    var plannedBytes = 0L
    for (id in batchIds) {
        if (plannedSlots >= remainingSlots || plannedBytes >= remainingBytes) break
        val usages = batchRequiredUsages[id].orEmpty().ifEmpty { setOf(TextureUsage.SRGB_COLOR) }
        val neededCopies = usages.size.coerceAtLeast(1)
        if (neededCopies > remainingSlots - plannedSlots) continue
        val decoded = decodeTexture(id)
        if (decoded == null) {
            val _ = missedIds.add(id)
            continue
        }
        val preparedEntries = ArrayList<Pair<DressingRoomTextureKey, TextureData>>(neededCopies)
        var requiredBytes = 0L
        for (usage in usages) {
            val prepared = prepareStudioTextureMipChain(
                base = decoded,
                usage = usage,
                capabilities = capabilities,
                blockCompressor = blockCompressor,
            )
            val entryBytes = TextureEviction.gpuBytes(prepared).coerceAtLeast(
                prepared.levels.sumOf { it.size.toLong() },
            )
            requiredBytes += entryBytes
            val _ = preparedEntries.add(DressingRoomTextureKey.forUsage(id, usage) to prepared)
        }
        if (requiredBytes <= 0L || requiredBytes > remainingBytes - plannedBytes) continue
        for ((key, prepared) in preparedEntries) {
            preparedMap[key] = prepared
        }
        plannedSlots += preparedEntries.size
        plannedBytes += requiredBytes
    }
    return BuildStudioPreparedBatchDecodeResult(
        preparedMap = preparedMap,
        missedIds = missedIds,
    )
}

/**
 * Usage-aware main-thread batch completion helper for [OfflineBuildStudioRenderer].
 */
internal fun <T : Any> finishBuildStudioPreparedTextureLoadBatch(
    batch: BuildStudioTextureLoadBatch,
    preparedMap: Map<DressingRoomTextureKey, TextureData>,
    missedIds: Iterable<UUID>,
    activeRequiredUsages: Map<UUID, Set<TextureUsage>>,
    initialMaxSlots: Int,
    initialMaxBytes: Long,
    currentDeviceTier: DeviceTier,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    createTexture: (DressingRoomTextureKey, TextureData) -> StudioUploadedTexture<T>?,
): BuildStudioBatchCommitResult {
    val completedIds = LinkedHashSet<UUID>()
    for (id in missedIds) {
        if (id !in activeRequiredUsages) continue
        textureBudgetController.markAttempted(id)
        val _ = completedIds.add(id)
    }

    val filteredPrepared = LinkedHashMap<DressingRoomTextureKey, TextureData>()
    val filteredRequiredUsages = LinkedHashMap<UUID, Set<TextureUsage>>()
    var skippedStaleDecodedCount = 0
    for ((key, texData) in preparedMap) {
        val activeUsages = activeRequiredUsages[key.id]
        if (activeUsages == null || key.usage !in activeUsages) {
            skippedStaleDecodedCount++
            continue
        }
        filteredPrepared[key] = texData
        filteredRequiredUsages[key.id] = activeUsages.ifEmpty { setOf(TextureUsage.SRGB_COLOR) }
    }

    var uploadedCount = 0
    if (filteredPrepared.isNotEmpty()) {
        uploadedCount = textureBudgetController.commitPreparedTextures(
            prepared = filteredPrepared,
            deviceTier = currentDeviceTier,
            requiredUsages = filteredRequiredUsages,
            createTexture = createTexture,
        )
        for (id in filteredRequiredUsages.keys) {
            val usages = filteredRequiredUsages[id].orEmpty().ifEmpty { setOf(TextureUsage.SRGB_COLOR) }
            if (textureBudgetController.hasAllUsages(id, usages)) {
                val _ = completedIds.add(id)
            }
        }
    }

    val remainingSlots = textureBudgetController.remainingTextureSlots(currentDeviceTier)
    val remainingBytes = textureBudgetController.remainingDecodedBytes(currentDeviceTier)
    val hasRemainingBudget = remainingSlots > 0 && remainingBytes > 0L
    val budgetExpanded = textureBudgetController.maxTextureCount(currentDeviceTier) > initialMaxSlots ||
        textureBudgetController.maxDecodedBytes(currentDeviceTier) > initialMaxBytes
    val madeProgress = uploadedCount > 0 || completedIds.isNotEmpty() || skippedStaleDecodedCount > 0
    val requeueActiveIds = if (hasRemainingBudget && (budgetExpanded || madeProgress)) {
        activeRequiredUsages.keys
    } else {
        emptySet()
    }
    val _ = textureLoadQueue.completeBatch(
        batch = batch,
        completedIds = completedIds,
        requeueActiveIds = requeueActiveIds,
    )
    return BuildStudioBatchCommitResult(
        uploadedCount = uploadedCount,
        completedIds = completedIds,
        skippedStaleDecodedCount = skippedStaleDecodedCount,
        shouldLaunchNextBatch = textureLoadQueue.hasPending && hasRemainingBudget,
    )
}

/**
 * Pure-Kotlin face shader and alpha routing decision for offline prim faces.
 */
internal data class BuildStudioFaceDecision(
    val effectiveAlpha: Float,
    val resolvedAlpha: ResolvedFaceAlpha,
    val shader: WorldRenderOptimization.FilamentFaceShader,
) {
    val isHidden: Boolean
        get() = shader == WorldRenderOptimization.FilamentFaceShader.HIDDEN
}

internal fun resolveOfflineStudioFaceAppearance(
    obj: SimObject,
    faceIndex: Int,
): FaceAppearance = if (PCode.isFoliage(obj.pcode)) {
    FoliageMeshGenerator.defaultFaceAppearance(obj, faceIndex)
} else {
    obj.textures?.face(faceIndex) ?: OfflineBuildStudioRenderer.DEFAULT_FACE_APPEARANCE
}

internal fun resolveBuildStudioFaceDecision(
    faceApp: FaceAppearance,
    textureHasAlpha: Boolean,
    textureFullyTransparent: Boolean,
    allowLit: Boolean = true,
    pbrAlphaMode: AlphaMode? = null,
    pbrAlphaCutoff: Float = BUILD_STUDIO_ALPHA_MASK_CUTOFF,
    pbrBaseColorAlpha: Float = 1f,
    transmissionFactor: Float = 0f,
    allowLitRefraction: Boolean = false,
    isUnlit: Boolean = false,
    legacyAlphaMode: LegacyAlphaMode? = null,
    legacyAlphaCutoff: Float = 0f,
    thicknessFactor: Float = 0f,
    isFoliageCard: Boolean = false,
): BuildStudioFaceDecision {
    val effectiveAlpha = (faceApp.color.getOrElse(3) { 1f } * pbrBaseColorAlpha).coerceIn(0f, 1f)
    val effectivePbrAlphaMode = pbrAlphaMode
        ?: if (isFoliageCard && legacyAlphaMode == null) AlphaMode.MASK else null
    val effectivePbrAlphaCutoff = if (pbrAlphaMode != null) {
        pbrAlphaCutoff
    } else if (isFoliageCard) {
        FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
    } else {
        pbrAlphaCutoff
    }
    val resolvedAlpha = AlphaResolver.resolve(
        hud = false,
        isInvisibleTexture = false,
        faceAlpha = effectiveAlpha,
        isBom = false,
        textureHasAlpha = textureHasAlpha,
        textureFullyTransparent = textureFullyTransparent,
        pbrAlphaMode = effectivePbrAlphaMode,
        pbrAlphaCutoff = effectivePbrAlphaCutoff,
        legacyAlphaMode = legacyAlphaMode,
        legacyAlphaCutoff = legacyAlphaCutoff,
    )
    val shader = WorldRenderOptimization.selectFilamentFaceShader(
        resolvedAlpha = resolvedAlpha,
        fullbright = faceApp.fullbright,
        glow = faceApp.glow,
        hud = false,
        allowLitBlend = true,
        allowLit = allowLit,
        isUnlit = isUnlit,
        transmissionFactor = transmissionFactor,
        allowLitRefraction = allowLitRefraction,
        thicknessFactor = thicknessFactor,
    )
    return BuildStudioFaceDecision(
        effectiveAlpha = effectiveAlpha,
        resolvedAlpha = resolvedAlpha,
        shader = shader,
    )
}

internal const val BUILD_STUDIO_ALPHA_MASK_CUTOFF = 0.5f

/**
 * Pure-Kotlin per-face material resolution for [OfflineBuildStudioRenderer], enforcing strict
 * glTF 2.0 PBR precedence over legacy Blinn-Phong [LegacyMaterial] parameters, textures, UV
 * transforms, emissive alpha masking, and alpha routing.
 */
internal data class BuildStudioFaceMaterialResolution(
    val baseTextureId: UUID?,
    val normalTextureId: UUID?,
    val mrOrSpecTextureId: UUID?,
    val emissiveTextureId: UUID?,
    val occlusionTextureId: UUID?,
    val effectivePbr: ResolvedPbr,
    val baseKhr: TextureTransform?,
    val normalKhr: TextureTransform?,
    val mrKhr: TextureTransform?,
    val emissiveKhr: TextureTransform?,
    val occlusionKhr: TextureTransform?,
    val emissiveMask: Boolean,
    val legacyNormalUv: Boolean,
    val legacyAlphaMode: LegacyAlphaMode?,
    val legacyAlphaCutoff: Float,
    val extendedPbr: ExtendedPbrPlan = ExtendedPbrPlan(),
)

internal fun resolveBuildStudioFaceMaterial(
    faceApp: FaceAppearance,
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    allowExtendedPbr: Boolean = true,
): BuildStudioFaceMaterialResolution {
    val effectivePbr = resolveEffectiveFacePbr(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        isBom = false,
        isGpuSkinned = false,
        hud = false,
        shininess = faceApp.shininess,
    )
    val baseTextureId = pbr?.textures?.get(TextureSlot.BASE_COLOR)?.takeUnless { it == FaceAppearance.NULL_ID }
        ?: faceApp.textureId.takeIf { it != FaceAppearance.NULL_ID }
    val normalTextureId = resolveEffectiveNormalTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )?.takeUnless { it == FaceAppearance.NULL_ID }
    val mrOrSpecTextureId = resolveEffectiveMrOrSpecTextureId(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )?.takeUnless { it == FaceAppearance.NULL_ID }
    val emissiveTextureId = pbr?.textures?.get(TextureSlot.EMISSIVE)?.takeUnless { it == FaceAppearance.NULL_ID }
    val occlusionTextureId = pbr?.textures?.get(TextureSlot.OCCLUSION)?.takeUnless { it == FaceAppearance.NULL_ID }
    val baseKhr = pbr?.textures?.get(TextureSlot.BASE_COLOR)
        ?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
    val normalKhr = normalTextureId?.let { effectivePbr.transforms[TextureSlot.NORMAL] }
    val mrKhr = mrOrSpecTextureId?.let {
        if (pbr != null) {
            pbr.transforms[TextureSlot.METALLIC_ROUGHNESS]
        } else {
            effectivePbr.legacySpecular?.specTransform
        }
    }
    val emissiveKhr = emissiveTextureId?.let { pbr.transforms[TextureSlot.EMISSIVE] }
    val occlusionKhr = occlusionTextureId?.let { pbr.transforms[TextureSlot.OCCLUSION] }
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val legacyNormalUv = normalTextureId != null && resolveLegacyNormalUv(
        pbr = pbr,
        legacyMaterial = legacyMaterial,
        hud = false,
    )
    val extendedPbr = resolveBuildStudioExtendedPbrPlan(
        pbr = effectivePbr,
        allowExtendedPbr = allowExtendedPbr,
    )
    return BuildStudioFaceMaterialResolution(
        baseTextureId = baseTextureId,
        normalTextureId = normalTextureId,
        mrOrSpecTextureId = mrOrSpecTextureId,
        emissiveTextureId = emissiveTextureId,
        occlusionTextureId = occlusionTextureId,
        effectivePbr = effectivePbr,
        baseKhr = baseKhr,
        normalKhr = normalKhr,
        mrKhr = mrKhr,
        emissiveKhr = emissiveKhr,
        occlusionKhr = occlusionKhr,
        emissiveMask = emissiveMask,
        legacyNormalUv = legacyNormalUv,
        legacyAlphaMode = if (pbr == null) legacyMaterial?.diffuseAlphaMode else null,
        legacyAlphaCutoff = if (pbr == null) legacyMaterial?.normalizedAlphaCutoff ?: 0f else 0f,
        extendedPbr = extendedPbr,
    )
}

/**
 * Pure-Kotlin extended PBR texture binding bundle for Offline Build Studio lit faces.
 */
internal data class BuildStudioExtendedPbrBinding<T>(
    val clearcoatTexture: T? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatChannelMask: Float = 0f,
    val clearcoatNormalTexture: T? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val clearcoatNormalMapIsRg8: Boolean = false,
    val sheenTexture: T? = null,
    val sheenKhr: TextureTransform? = null,
    val sheenChannelMask: Float = 0f,
    val sheenTextureRequiresShaderSrgbDecode: Boolean = false,
    val anisotropyTexture: T? = null,
    val anisotropyKhr: TextureTransform? = null,
    val iridescenceKhr: TextureTransform? = null,
    val iridescenceChannelMask: Float = ClearcoatIridescenceChannelMask.NONE,
    val diffuseTransmissionKhr: TextureTransform? = null,
    val diffuseTransmissionChannelMask: Float = DiffuseTransmissionChannelMask.NONE,
)

internal data class BuildStudioPackedTexture<T>(
    val texture: T,
    val outputTransform: TextureTransform,
    val requiresShaderSrgbDecode: Boolean = false,
)

internal fun <T : Any> resolveBuildStudioExtendedPbrBinding(
    plan: ExtendedPbrPlan,
    shader: WorldRenderOptimization.FilamentFaceShader,
    deviceTier: DeviceTier,
    allowLit: Boolean = true,
    colorRequiresShaderSrgbDecode: Boolean = false,
    colorTexture: (UUID) -> T?,
    linearTexture: (UUID) -> T?,
    normalTexture: (UUID) -> T? = linearTexture,
    normalTextureIsRg8: (UUID) -> Boolean = { false },
    targetMaxDimension: Int = 0,
    packedClearcoat: (SplitClearcoatKey) -> BuildStudioPackedTexture<T>? = { null },
    packedSheen: (SplitSheenKey) -> BuildStudioPackedTexture<T>? = { null },
    packedClearcoatIridescence: ((ClearcoatIridescencePackKey) -> Pair<T, TextureTransform>?)? = null,
    packedDiffuseTransmission: ((DiffuseTransmissionPackKey) -> Pair<T, TextureTransform>?)? = null,
): BuildStudioExtendedPbrBinding<T> {
    if (!plan.hasAnyId ||
        !isBuildStudioExtendedPbrEnabled(deviceTier = deviceTier, allowLit = allowLit) ||
        !shaderSupportsBuildStudioExtendedPbr(shader)
    ) {
        return BuildStudioExtendedPbrBinding()
    }
    val clearcoatTex: T?
    val clearcoatKhr: TextureTransform?
    val clearcoatChannelMask: Float
    val iridescenceKhr: TextureTransform?
    val iridescenceChannelMask: Float
    if (plan.iridescenceId == null && plan.iridescenceThicknessId == null) {
        if (plan.clearcoatNeedsPacked && plan.clearcoatId != null && plan.clearcoatRoughnessId != null) {
            val packed = if (targetMaxDimension > 0) {
                packedClearcoat(
                    SplitClearcoatKey(
                        clearcoatTextureId = plan.clearcoatId,
                        clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
                        clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
                        clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = targetMaxDimension,
                    ),
                )
            } else {
                null
            }
            val sel = resolveProgressiveClearcoat(
                clearcoatTextureId = plan.clearcoatId,
                clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
                clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
                clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
                clearcoatTexture = linearTexture(plan.clearcoatId),
                clearcoatRoughnessTexture = linearTexture(plan.clearcoatRoughnessId),
                packedTexture = packed?.texture,
                packedTransform = packed?.outputTransform,
            )
            clearcoatTex = sel.texture
            clearcoatKhr = sel.texture?.let { sel.transform }
            clearcoatChannelMask = sel.channelMask
        } else {
            clearcoatTex = plan.clearcoatId?.let(linearTexture)
            clearcoatKhr = clearcoatTex?.let { plan.clearcoatKhr }
            clearcoatChannelMask = if (clearcoatTex != null) plan.clearcoatChannelMask else 0f
        }
        iridescenceKhr = null
        iridescenceChannelMask = ClearcoatIridescenceChannelMask.NONE
    } else {
        val rawClearcoatTex = plan.clearcoatId?.let(linearTexture)
        val rawIridescenceTex = plan.iridescenceId?.let(linearTexture)
        val rawIridescenceThicknessTex = plan.iridescenceThicknessId?.let(linearTexture)
        val packKey = plan.buildClearcoatIridescencePackKey(targetDim = 512)
        val packed = if (packKey != null) packedClearcoatIridescence?.invoke(packKey) else null
        val ccIridSel = resolveProgressiveClearcoatIridescence(
            clearcoatId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatChannelMask = plan.clearcoatChannelMask,
            clearcoatTexture = rawClearcoatTex,
            iridescenceId = plan.iridescenceId,
            iridescenceTransform = plan.iridescenceKhr ?: TextureTransform(),
            iridescenceTexture = rawIridescenceTex,
            iridescenceThicknessId = plan.iridescenceThicknessId,
            iridescenceThicknessTransform = plan.iridescenceThicknessKhr ?: TextureTransform(),
            iridescenceThicknessTexture = rawIridescenceThicknessTex,
            packedTexture = packed?.first,
            packedTransform = packed?.second,
        )
        clearcoatTex = ccIridSel.texture
        clearcoatKhr = if (ccIridSel.texture != null) ccIridSel.clearcoatTransform else null
        clearcoatChannelMask = ccIridSel.clearcoatChannelMask
        iridescenceKhr = if (ccIridSel.texture != null && ccIridSel.iridescenceChannelMask > 0f) {
            ccIridSel.iridescenceTransform
        } else {
            null
        }
        iridescenceChannelMask = ccIridSel.iridescenceChannelMask
    }
    val clearcoatNormalTex = plan.clearcoatNormalId?.let(normalTexture)
    val clearcoatNormalKhr = clearcoatNormalTex?.let { plan.clearcoatNormalKhr }
    val clearcoatNormalMapIsRg8 = clearcoatNormalTex != null && normalTextureIsRg8(plan.clearcoatNormalId)
    val sheenTex: T?
    val sheenKhr: TextureTransform?
    val sheenChannelMask: Float
    val sheenNeedsSrgbDecode: Boolean
    val diffuseTransmissionKhr: TextureTransform?
    val diffuseTransmissionChannelMask: Float
    val sheenOwnsSlot = plan.sheenId != null && plan.sheenChannelMask > 0.5f
    if (sheenOwnsSlot || (plan.diffuseTransmissionId == null && plan.diffuseTransmissionColorId == null)) {
        if (plan.sheenNeedsPacked && plan.sheenId != null && plan.sheenRoughnessId != null) {
            val packed = if (targetMaxDimension > 0) {
                packedSheen(
                    SplitSheenKey(
                        sheenColorTextureId = plan.sheenId,
                        sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
                        sheenRoughnessTextureId = plan.sheenRoughnessId,
                        sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
                        targetMaxDimension = targetMaxDimension,
                    ),
                )
            } else {
                null
            }
            val sel = resolveProgressiveSheen(
                sheenColorTextureId = plan.sheenId,
                sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
                sheenRoughnessTextureId = plan.sheenRoughnessId,
                sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
                sheenColorTexture = colorTexture(plan.sheenId),
                sheenRoughnessTexture = linearTexture(plan.sheenRoughnessId),
                packedTexture = packed?.texture,
                packedTransform = packed?.outputTransform,
            )
            sheenTex = sel.texture
            sheenKhr = sel.texture?.let { sel.transform }
            sheenChannelMask = sel.channelMask
            sheenNeedsSrgbDecode = if (sel.usingPackedRgba) {
                packed?.requiresShaderSrgbDecode == true
            } else {
                sel.texture != null && sel.usesSrgb && colorRequiresShaderSrgbDecode
            }
        } else {
            sheenTex = plan.sheenId?.let { id ->
                if (plan.sheenUsesSrgb) colorTexture(id) else linearTexture(id)
            }
            sheenKhr = sheenTex?.let { plan.sheenKhr }
            sheenChannelMask = if (sheenTex != null) plan.sheenChannelMask else 0f
            sheenNeedsSrgbDecode = sheenTex != null && plan.sheenUsesSrgb && colorRequiresShaderSrgbDecode
        }
        diffuseTransmissionKhr = null
        diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.NONE
    } else {
        val rawDtColorTex = plan.diffuseTransmissionColorId?.let(colorTexture)
        val rawDtTex = plan.diffuseTransmissionId?.let { id ->
            if (id == plan.diffuseTransmissionColorId && plan.diffuseTransmissionKhr == plan.diffuseTransmissionColorKhr) {
                rawDtColorTex ?: linearTexture(id)
            } else {
                linearTexture(id)
            }
        }
        val dtPackKey = plan.buildDiffuseTransmissionPackKey(targetDim = 512)
        val dtPacked = if (dtPackKey != null) packedDiffuseTransmission?.invoke(dtPackKey) else null
        val sheenDtSel = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = plan.diffuseTransmissionId,
            diffuseTransmissionTransform = plan.diffuseTransmissionKhr ?: TextureTransform(),
            diffuseTransmissionTexture = rawDtTex,
            diffuseTransmissionColorId = plan.diffuseTransmissionColorId,
            diffuseTransmissionColorTransform = plan.diffuseTransmissionColorKhr ?: TextureTransform(),
            diffuseTransmissionColorTexture = rawDtColorTex,
            packedTexture = dtPacked?.first,
            packedTransform = dtPacked?.second,
        )
        sheenTex = sheenDtSel.texture
        sheenKhr = null
        sheenChannelMask = sheenDtSel.sheenChannelMask
        sheenNeedsSrgbDecode = sheenDtSel.texture != null && sheenDtSel.usesSrgb && colorRequiresShaderSrgbDecode
        diffuseTransmissionKhr = if (sheenDtSel.texture != null && sheenDtSel.diffuseTransmissionChannelMask > 0.5f) {
            sheenDtSel.diffuseTransmissionTransform
        } else {
            null
        }
        diffuseTransmissionChannelMask = sheenDtSel.diffuseTransmissionChannelMask
    }
    val anisotropyTex = plan.anisotropyId?.let(linearTexture)
    val anisotropyKhr = anisotropyTex?.let { plan.anisotropyKhr }
    return BuildStudioExtendedPbrBinding(
        clearcoatTexture = clearcoatTex,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatNormalTexture = clearcoatNormalTex,
        clearcoatNormalKhr = clearcoatNormalKhr,
        clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
        sheenTexture = sheenTex,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
        anisotropyTexture = anisotropyTex,
        anisotropyKhr = anisotropyKhr,
        iridescenceKhr = iridescenceKhr,
        iridescenceChannelMask = iridescenceChannelMask,
        diffuseTransmissionKhr = diffuseTransmissionKhr,
        diffuseTransmissionChannelMask = diffuseTransmissionChannelMask,
    )
}

/**
 * Pure-Kotlin unlit [Materials.face] argument bundle for Offline Build Studio faces.
 */
internal data class BuildStudioUnlitFaceArgs<T>(
    val app: FaceAppearance,
    val texture: T?,
    val blend: Boolean,
    val light: Lighting,
    val doubleSided: Boolean,
    val outputLinear: Boolean,
    val pbr: ResolvedPbr?,
    val khr: TextureTransform?,
    val masked: Boolean,
    val cutoff: Float,
    val baseTextureRequiresShaderSrgbDecode: Boolean,
    val emissiveTexture: T?,
    val emissiveKhr: TextureTransform?,
    val emissiveTextureRequiresShaderSrgbDecode: Boolean,
)

internal fun <T> resolveBuildStudioUnlitFaceArgs(
    faceApp: FaceAppearance,
    decision: BuildStudioFaceDecision,
    baseTex: T?,
    baseNeedsSrgbDecode: Boolean,
    lighting: Lighting,
    outputLinear: Boolean,
    pbr: ResolvedPbr? = null,
    khr: TextureTransform? = null,
    emissiveTex: T? = null,
    emissiveKhr: TextureTransform? = null,
    emissiveNeedsSrgbDecode: Boolean = false,
): BuildStudioUnlitFaceArgs<T> {
    val masked = decision.shader == WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK
    val blend = decision.shader == WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND
    return BuildStudioUnlitFaceArgs(
        app = faceApp,
        texture = baseTex,
        blend = blend,
        light = lighting,
        doubleSided = pbr?.doubleSided == true,
        outputLinear = outputLinear,
        pbr = pbr,
        khr = khr,
        masked = masked,
        cutoff = if (masked) decision.resolvedAlpha.alphaCutoff else BUILD_STUDIO_ALPHA_MASK_CUTOFF,
        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        emissiveTexture = emissiveTex,
        emissiveKhr = emissiveKhr,
        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
    )
}

/**
 * Converts a decoded [TextureData] (top-down or bottom-up RGBA8) to top-row-first RGBA8
 * downsampled to [targetMax] for Filament upload.
 */
internal fun normalizeBuildStudioRgbaToTopDown(
    rgba: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    targetMax: Int,
): TextureData? {
    if (width <= 0 || height <= 0) return null
    val expectedBytes = width.toLong() * height.toLong() * 4L
    if (rgba.size.toLong() < expectedBytes) return null
    val topDownBytes = if (isTopDown) {
        rgba
    } else {
        val flipped = ByteArray(width * height * 4)
        val rowBytes = width * 4
        for (y in 0 until height) {
            val srcOffset = (height - 1 - y) * rowBytes
            val dstOffset = y * rowBytes
            System.arraycopy(rgba, srcOffset, flipped, dstOffset, rowBytes)
        }
        flipped
    }
    val sized = TextureOps.downsampleToMaxDimension(
        img = J2kImage(width = width, height = height, components = 4, data = topDownBytes),
        targetMaxDimension = targetMax.coerceAtLeast(1),
    )
    val topDown = TextureOps.toTopDownRgba(sized)
    return TextureData(
        width = sized.width,
        height = sized.height,
        hasAlpha = topDown.hasAlpha,
        levels = listOf(topDown.rgba),
        isFullyTransparent = topDown.isFullyTransparent,
        isTopDown = true,
    )
}

/**
 * Decodes an offline Build Studio texture [id] as top-down RGBA8 downsampled to [targetMax].
 *
 * Local synthetic UUIDs (`4c504c54-...`) are hydrated from [localAssetStore] first (supporting
 * PNG and WebP local assets via [StudioLocalAssetStore.resolveTextureData] or [encodedImageDecoder])
 * before falling back to [assetCacheManager] J2K decoding.
 */
internal fun decodeBuildStudioTexture(
    id: UUID,
    targetMax: Int,
    maxSourcePixels: Long,
    localAssetStore: StudioLocalAssetStore? = null,
    assetCacheManager: AssetCacheManager? = null,
    effectiveGrid: String = GridCacheKey.DEFAULT,
    encodedImageDecoder: (ByteArray, Int) -> TextureData? = ::decodeAndroidPngOrWebpToTopDown,
): TextureData? {
    if (LocalTextureRegistry.isLocalTextureId(id) && localAssetStore != null) {
        localAssetStore.ensureLoaded()
        val hydrated = runCatching { localAssetStore.resolveTextureData(id) }.getOrNull()
        val level0 = hydrated?.levels?.firstOrNull()
        if (hydrated != null && level0 != null) {
            normalizeBuildStudioRgbaToTopDown(
                rgba = level0,
                width = hydrated.width,
                height = hydrated.height,
                isTopDown = hydrated.isTopDown,
                targetMax = targetMax,
            )?.let { return it }
        }
        val rawBytes = runCatching { localAssetStore.readPngBytes(id) }.getOrNull()
            ?: runCatching {
                val webpFile = java.io.File(localAssetStore.assetsDir, "$id.webp")
                if (webpFile.isFile) webpFile.readBytes() else null
            }.getOrNull()
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            val decodedLocal = runCatching { encodedImageDecoder(rawBytes, targetMax) }.getOrNull()
            if (decodedLocal != null) return decodedLocal
        }
    }

    val cache = assetCacheManager ?: return null
    val bytes = cache.readCachedBytesForGrid(effectiveGrid, CacheBucket.TEXTURES, "tex_$id")
        ?: return null
    return try {
        val discardLevels = J2kHeader.discardLevelsFor(bytes, targetMax)
        val img = J2kDecoder.decode(
            bytes = bytes,
            discardLevels = discardLevels,
            maxSourcePixels = maxSourcePixels.coerceAtLeast(1L),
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
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

internal fun decodeAndroidPngOrWebpToTopDown(
    bytes: ByteArray,
    targetMax: Int,
): TextureData? {
    val bmp = BoundedBitmapDecoder.decodeByteArray(
        bytes = bytes,
        maxEdgePx = targetMax.coerceAtLeast(1),
        preferredConfig = Bitmap.Config.ARGB_8888,
    ) ?: return null
    return try {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgba = ByteArray(w * h * 4)
        for (i in pixels.indices) {
            val argb = pixels[i]
            val d = i * 4
            rgba[d] = ((argb ushr 16) and 0xFF).toByte()
            rgba[d + 1] = ((argb ushr 8) and 0xFF).toByte()
            rgba[d + 2] = (argb and 0xFF).toByte()
            rgba[d + 3] = ((argb ushr 24) and 0xFF).toByte()
        }
        normalizeBuildStudioRgbaToTopDown(
            rgba = rgba,
            width = w,
            height = h,
            isTopDown = true,
            targetMax = targetMax,
        )
    } finally {
        bmp.recycle()
    }
}

/**
 * Resolves offline Build Studio prim lights (`obj.light` and optional `obj.lightImage`) into
 * capped [FilamentLightSpec]s for Filament `POINT` and `SPOT` entity creation.
 */
internal fun resolveOfflineStudioLights(
    scene: SceneStore,
    objects: Iterable<SimObject>,
    selectedLocalIds: Set<Long>,
    cameraPos: Vec3,
    deviceTier: DeviceTier,
): List<FilamentLightSpec> {
    val maxLights = DeviceTierDefaults.forTier(deviceTier).maxFilamentLocalLights
    if (maxLights <= 0) return emptyList()
    val candidates = ArrayList<LightCandidate>()
    for (obj in objects) {
        if (obj.isAvatar || obj.pcode != PCode.PRIM) continue
        val light = obj.light ?: continue
        val (worldPos, worldRot) = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        val _ = candidates.add(
            LightCandidate(
                localId = obj.localId,
                position = worldPos,
                params = light,
                isMoving = false,
                isSelected = obj.localId in selectedLocalIds,
                rotation = worldRot,
                lightImage = obj.lightImage,
            ),
        )
    }
    if (candidates.isEmpty()) return emptyList()
    val nearby = selectNearbyLights(
        candidates = candidates,
        cameraPos = cameraPos,
        farClip = LIGHT_FAR_CLIP,
        deferred = true,
        localLightCount = maxLights,
    ).take(maxLights)
    return resolveFilamentLights(nearby)
}
