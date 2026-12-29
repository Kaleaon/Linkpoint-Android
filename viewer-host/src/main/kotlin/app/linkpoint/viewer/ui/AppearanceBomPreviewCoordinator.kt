package app.linkpoint.viewer.ui

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates client-only Bakes on Mesh (BoM) compositing previews for the Appearance Editor.
 *
 * When a resident picks or clears any of the 34 wearable texture slots in
 * [AvatarTextureSlots.WEARABLE_SLOTS], this coordinator gathers the active worn and draft wearable
 * layers for the target [BakedTextureLayer] in canonical order, decodes their textures off the
 * main thread via [awaitTexture], composites them with [AvatarLayerCompositor.compositeToRgba],
 * and registers or hot-reloads an ephemeral synthetic texture in [LocalTextureRegistry] bound via
 * [applyLocalBomOverride].
 *
 * Guardrails:
 * - Never mutates authoritative `AvatarAppearanceState` or sends simulator packets.
 * - Never overwrites or deletes user-managed Studio local texture BoM bindings that exist outside
 *   the appearance editor session.
 * - Cancels stale composite jobs per baked channel if the user selects another texture before a
 *   prior decode finishes.
 * - Fails closed without committing a partial composite if any contributing worn wearable or
 *   required texture fails to fetch or convert.
 */
class AppearanceBomPreviewCoordinator(
    private val scope: CoroutineScope,
    private val localTextures: LocalTextureRegistry,
    private val applyLocalBomOverride: (bakedSlot: Int, localTextureId: UUID) -> Boolean,
    private val clearLocalBomOverride: (bakedSlot: Int) -> Boolean,
    private val hotReloadLocalTexture: (
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
    ) -> LocalTextureEntry?,
    private val removeLocalTexture: (localTextureId: UUID) -> Unit,
    private val evictLocalTextureIds: (Collection<UUID>) -> Unit,
    private val wornWearablesProvider: () -> Map<WearableType, List<WornWearable>>,
    private val editorStateProvider: () -> BodyShapeEditorState,
    private val fetchWornWearable: suspend (WearableType, UUID?) -> LLWearable?,
    private val awaitTexture: suspend (UUID, Int) -> TextureData?,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val previewSize: Int = AvatarLayerCompositor.DEFAULT_BAKE_SIZE,
) {
    private val lock = Any()
    private val tokenSeq = AtomicLong(0L)
    private val ownedPreviewIds = LinkedHashMap<Int, UUID>()
    private val activeJobs = HashMap<Int, Job>()
    private val activeTokens = HashMap<Int, Long>()
    private val loadingSlotsByBaked = HashMap<Int, Set<Int>>()
    private val fetchedWearableCache = LinkedHashMap<WearableCacheKey, LLWearable>()
    private val ephemeralAlphaMasks = LinkedHashMap<Int, J2kImage>()
    private var alphaPreviewSessionActive: Boolean = false

    private val _loadingTextureSlots = MutableStateFlow<Set<Int>>(emptySet())

    /** Set of `ETextureIndex` wearable texture slots currently building a BoM composite preview. */
    val loadingTextureSlots: StateFlow<Set<Int>> = _loadingTextureSlots.asStateFlow()

    private data class WearableCacheKey(
        val type: WearableType,
        val itemId: UUID?,
        val assetId: UUID?,
    )

    private sealed interface LayerInputCollectionOutcome {
        data class Ready(val inputs: List<AvatarLayerCompositor.LayerInput>) : LayerInputCollectionOutcome
        data object Failed : LayerInputCollectionOutcome
    }

    /**
     * Trigger an off-thread BoM composite preview for the baked channel affected by [teIndex]
     * (any of the 34 slots in [AvatarTextureSlots.WEARABLE_SLOTS]).
     */
    fun previewTextureSlotEdit(teIndex: Int) {
        val slotEntry = AvatarTextureSlots.slotByIndex(teIndex) ?: return
        val bakedLayer = BakedTextureLayer.fromBakeIndex(slotEntry.bakedIndex) ?: return
        scheduleComposite(bakedLayer = bakedLayer, loadingTeIndices = setOf(teIndex))
    }

    /**
     * Re-composite all baked channels affected by [wearableType] (for example, when restoring a
     * discarded wearable edit via Undo or adjusting a wearable tint slider).
     *
     * Pass a positive [debounceMs] to coalesce rapid consecutive slider drags before decoding and
     * compositing.
     */
    fun previewWearableChannels(
        wearableType: WearableType,
        debounceMs: Long = 0L,
    ) {
        previewWearableChannels(listOf(wearableType), debounceMs = debounceMs)
    }

    /**
     * Re-composite all baked channels affected by [wearableTypes], deduplicating shared
     * [BakedTextureLayer] channels so each channel is scheduled once with all combined loading
     * slots.
     *
     * Pass a positive [debounceMs] to coalesce rapid consecutive slider drags before decoding and
     * compositing.
     */
    fun previewWearableChannels(
        wearableTypes: Collection<WearableType>,
        debounceMs: Long = 0L,
    ) {
        if (wearableTypes.isEmpty()) return
        val editorState = editorStateProvider()
        for ((bakedIndex, loadingIndices) in loadingSlotsByBakedIndex(wearableTypes)) {
            val bakedLayer = BakedTextureLayer.fromBakeIndex(bakedIndex) ?: continue
            if (!hasOtherDirtyWearableForBakedSlot(editorState, bakedLayer.textureEntrySlot) &&
                !hasEphemeralAlphaMaskForBakedSlot(bakedLayer.textureEntrySlot)
            ) {
                clearBakedSlot(bakedLayer.textureEntrySlot)
                continue
            }
            scheduleComposite(
                bakedLayer = bakedLayer,
                loadingTeIndices = loadingIndices,
                debounceMs = debounceMs,
            )
        }
    }

    /**
     * Reconcile BoM preview overrides for [wearableTypes] on editor re-entry, scheduling only
     * baked channels that do not already hold an active owned preview in [ownedPreviewIds] and
     * [localTextures] (or an in-flight composite job).
     */
    fun reconcileMissingPreviews(wearableTypes: Collection<WearableType>) {
        if (wearableTypes.isEmpty()) return
        for ((bakedIndex, loadingIndices) in loadingSlotsByBakedIndex(wearableTypes)) {
            val bakedLayer = BakedTextureLayer.fromBakeIndex(bakedIndex) ?: continue
            if (hasActiveOwnedPreview(bakedLayer.textureEntrySlot)) continue
            scheduleComposite(
                bakedLayer = bakedLayer,
                loadingTeIndices = loadingIndices,
            )
        }
    }

    /**
     * Re-composite only the baked channels affected by [wearableTypes] that already hold an active
     * owned preview in [ownedPreviewIds] or an in-flight composite job in [activeJobs] (for
     * example, when stacked worn layers are reordered while unsaved appearance edits remain open).
     *
     * Clean channels without owned previews and channels holding external Studio BoM overrides are
     * left untouched.
     */
    fun recompositeOwnedPreviewsForWearableTypes(wearableTypes: Collection<WearableType>) {
        if (wearableTypes.isEmpty()) return
        for ((bakedIndex, loadingIndices) in loadingSlotsByBakedIndex(wearableTypes)) {
            val bakedLayer = BakedTextureLayer.fromBakeIndex(bakedIndex) ?: continue
            if (!hasActiveOwnedPreview(bakedLayer.textureEntrySlot)) continue
            scheduleComposite(
                bakedLayer = bakedLayer,
                loadingTeIndices = loadingIndices,
            )
        }
    }

    /**
     * Push ephemeral client-only BoM alpha mask overlays (keyed by alpha `ETextureIndex`, e.g.,
     * `HEAD_ALPHA`, `UPPER_ALPHA`, `LOWER_ALPHA`, `EYES_ALPHA`, `HAIR_ALPHA`) into the live BoM
     * composite preview without mutating authoritative avatar appearance or user-managed Studio
     * BoM bindings.
     *
     * Channels whose ephemeral alpha mask is removed are cleanly restored (re-composited if
     * another dirty wearable draft targets that channel, or cleared and evicted otherwise).
     */
    fun setEphemeralAlphaMaskPreviews(masksByTeIndex: Map<Int, J2kImage>) {
        val validMasks = LinkedHashMap<Int, J2kImage>()
        val nextBakedToLoading = LinkedHashMap<Int, LinkedHashSet<Int>>()
        for ((teIndex, image) in masksByTeIndex) {
            val slot = AvatarTextureSlots.slotByIndex(teIndex) ?: continue
            if (!slot.isAlphaMask) continue
            validMasks[teIndex] = image
            val _ = nextBakedToLoading.getOrPut(slot.bakedIndex) { LinkedHashSet() }.add(teIndex)
        }

        val previousBakedIndices: Set<Int>
        synchronized(lock) {
            previousBakedIndices = ephemeralAlphaMasks.keys
                .mapNotNullTo(LinkedHashSet()) { te -> AvatarTextureSlots.slotByIndex(te)?.bakedIndex }
            ephemeralAlphaMasks.clear()
            ephemeralAlphaMasks.putAll(validMasks)
        }

        val editorState = editorStateProvider()
        val allAffectedBakedIndices = LinkedHashSet<Int>().apply {
            val _ = addAll(previousBakedIndices)
            val _ = addAll(nextBakedToLoading.keys)
        }
        for (bakedIndex in allAffectedBakedIndices) {
            val bakedLayer = BakedTextureLayer.fromBakeIndex(bakedIndex) ?: continue
            val loadingIndices = nextBakedToLoading[bakedIndex]
            if (!loadingIndices.isNullOrEmpty()) {
                scheduleComposite(
                    bakedLayer = bakedLayer,
                    loadingTeIndices = loadingIndices,
                )
            } else if (hasOtherDirtyWearableForBakedSlot(editorState, bakedLayer.textureEntrySlot)) {
                scheduleComposite(
                    bakedLayer = bakedLayer,
                    loadingTeIndices = emptySet(),
                )
            } else {
                clearBakedSlot(bakedLayer.textureEntrySlot)
            }
        }
        synchronized(lock) {
            evictFetchedWearableCacheIfIdleLocked()
        }
    }

    /**
     * Marks whether an interactive alpha body map preview sheet is currently open so aggressive
     * memory trims do not clear active `AlphaBodyMapSheet` previews.
     */
    fun setAlphaPreviewSessionActive(active: Boolean) {
        synchronized(lock) {
            alphaPreviewSessionActive = active
        }
    }

    /**
     * Releases cached wearable assets and idle preview buffers according to [tier] while
     * preserving active `AlphaBodyMapSheet` previews and dirty wearable draft previews.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val ownedToRelease = ArrayList<Pair<Int, UUID>>()
        synchronized(lock) {
            if (activeJobs.isEmpty()) {
                fetchedWearableCache.clear()
            }
            if (tier.isAggressive && !alphaPreviewSessionActive) {
                ephemeralAlphaMasks.clear()
                val editorState = editorStateProvider()
                val iterator = ownedPreviewIds.entries.iterator()
                while (iterator.hasNext()) {
                    val (bakedSlot, ownedId) = iterator.next()
                    val isBusy = activeJobs[bakedSlot]?.isActive == true
                    val hasDirtyWearable = hasOtherDirtyWearableForBakedSlot(editorState, bakedSlot)
                    if (!isBusy && !hasDirtyWearable) {
                        val _ = ownedToRelease.add(bakedSlot to ownedId)
                        iterator.remove()
                        val _ = activeTokens.remove(bakedSlot)
                        val _ = loadingSlotsByBaked.remove(bakedSlot)
                    }
                }
                evictFetchedWearableCacheIfIdleLocked()
                publishLoadingSlotsLocked()
            }
        }
        for ((bakedSlot, ownedId) in ownedToRelease) {
            releaseOwnedOverride(bakedSlot = bakedSlot, ownedId = ownedId)
        }
    }

    /**
     * Clear all ephemeral alpha mask overlays and restore affected baked channels without touching
     * user-managed Studio BoM bindings.
     */
    fun clearEphemeralAlphaMaskPreviews() {
        setEphemeralAlphaMaskPreviews(emptyMap())
    }

    /**
     * Observe [draftState] and clear all owned BoM preview overrides whenever
     * [BodyShapeEditorState.dirtySlots] becomes empty while this coordinator still holds owned
     * previews or in-flight composite jobs (for example, on `selfId` changes, `reset`,
     * `onDiscardAll`, `onRevert`, or undoing the last dirty edit), or prune any individual baked
     * channel whose owned preview or in-flight composite job no longer has any dirty wearable
     * targeting it even while unrelated slots (such as `SHAPE`) remain dirty.
     */
    fun attachDraftLifecycleObserver(draftState: StateFlow<BodyShapeEditorState>) {
        val _ = scope.launch {
            draftState.collect { state ->
                val hasAlphaMasks = synchronized(lock) { ephemeralAlphaMasks.isNotEmpty() }
                if (state.dirtySlots.isEmpty() && !hasAlphaMasks) {
                    if (hasOwnedPreviews()) {
                        clearAll()
                    }
                    return@collect
                }
                val trackedBakedSlots = synchronized(lock) {
                    if (ownedPreviewIds.isEmpty() && activeJobs.isEmpty()) {
                        emptyList()
                    } else {
                        (ownedPreviewIds.keys + activeJobs.keys).toList()
                    }
                }
                for (bakedSlot in trackedBakedSlots) {
                    if (!hasOtherDirtyWearableForBakedSlot(state, bakedSlot) &&
                        !hasEphemeralAlphaMaskForBakedSlot(bakedSlot)
                    ) {
                        clearBakedSlot(bakedSlot)
                    }
                }
            }
        }
    }

    /** Return true if this coordinator currently holds any owned preview IDs or active jobs. */
    fun hasOwnedPreviews(): Boolean = synchronized(lock) {
        ownedPreviewIds.isNotEmpty() || activeJobs.isNotEmpty()
    }

    /**
     * Clear ephemeral appearance preview BoM overrides for all baked channels affected by
     * [wearableType], evicting any cached worn wearable snapshots for [wearableType] and
     * re-compositing a channel if another dirty wearable draft still targets that same baked
     * channel (when [recompositeRemainingDirty] is true) or if an active ephemeral alpha mask
     * targets that channel.
     */
    fun clearForWearableType(
        wearableType: WearableType,
        recompositeRemainingDirty: Boolean = false,
    ) {
        synchronized(lock) {
            val _ = fetchedWearableCache.keys.removeAll { it.type == wearableType }
        }
        val affectedBakedSlots = AvatarTextureSlots.affectedBakedSlots(wearableType)
        if (affectedBakedSlots.isEmpty()) return
        val editorState = if (recompositeRemainingDirty) editorStateProvider() else null
        for (bakedSlot in affectedBakedSlots) {
            val shouldRecomposite =
                (
                    recompositeRemainingDirty &&
                        editorState != null &&
                        hasOtherDirtyWearableForBakedSlot(editorState, bakedSlot)
                    ) || hasEphemeralAlphaMaskForBakedSlot(bakedSlot)
            if (shouldRecomposite) {
                val bakedLayer = BakedTextureLayer.entries.firstOrNull { it.textureEntrySlot == bakedSlot }
                if (bakedLayer != null) {
                    scheduleComposite(bakedLayer = bakedLayer, loadingTeIndices = emptySet())
                    continue
                }
            }
            clearBakedSlot(bakedSlot)
        }
    }

    /**
     * Cancel all in-flight composite jobs, clear all ephemeral appearance preview BoM overrides
     * (without touching user-managed Studio BoM bindings), and evict their synthetic local
     * textures.
     */
    fun clearAll() {
        val jobsToCancel: List<Job>
        val ownedSnapshot: List<Pair<Int, UUID>>
        synchronized(lock) {
            jobsToCancel = activeJobs.values.toList()
            activeJobs.clear()
            activeTokens.clear()
            loadingSlotsByBaked.clear()
            ownedSnapshot = ownedPreviewIds.entries.map { it.key to it.value }
            ownedPreviewIds.clear()
            fetchedWearableCache.clear()
            ephemeralAlphaMasks.clear()
            publishLoadingSlotsLocked()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
        for ((bakedSlot, ownedId) in ownedSnapshot) {
            releaseOwnedOverride(bakedSlot = bakedSlot, ownedId = ownedId)
        }
    }

    /** Return a snapshot of `(bakedSlot -> syntheticLocalTextureId)` currently owned by this coordinator. */
    internal fun ownedPreviewTextureIds(): Map<Int, UUID> = synchronized(lock) {
        LinkedHashMap(ownedPreviewIds)
    }

    internal fun fetchedWearableCacheSize(): Int = synchronized(lock) {
        fetchedWearableCache.size
    }

    internal fun ephemeralAlphaMaskCount(): Int = synchronized(lock) {
        ephemeralAlphaMasks.size
    }

    private fun scheduleComposite(
        bakedLayer: BakedTextureLayer,
        loadingTeIndices: Set<Int>,
        debounceMs: Long = 0L,
    ) {
        val bakedSlot = bakedLayer.textureEntrySlot
        if (hasExternalStudioBomOverride(bakedSlot)) {
            return
        }

        val token = tokenSeq.incrementAndGet()
        val previousJob: Job?
        synchronized(lock) {
            previousJob = activeJobs.remove(bakedSlot)
            activeTokens[bakedSlot] = token
            if (loadingTeIndices.isNotEmpty()) {
                loadingSlotsByBaked[bakedSlot] = loadingTeIndices
            } else {
                val _ = loadingSlotsByBaked.remove(bakedSlot)
            }
            publishLoadingSlotsLocked()
        }
        previousJob?.cancel()

        val job = scope.launch(computeDispatcher) {
            try {
                if (debounceMs > 0L) {
                    delay(debounceMs)
                    ensureActive()
                }
                val wornSnapshot = wornWearablesProvider()
                val editorSnapshot = editorStateProvider()
                val boundedSize = previewSize.coerceIn(16, AvatarLayerCompositor.MAX_BAKE_SIZE)
                val inputs = when (
                    val outcome = collectLayerInputs(
                        bakedLayer = bakedLayer,
                        wornWearables = wornSnapshot,
                        editorState = editorSnapshot,
                        targetSize = boundedSize,
                    )
                ) {
                    is LayerInputCollectionOutcome.Ready -> outcome.inputs
                    LayerInputCollectionOutcome.Failed -> return@launch
                }
                ensureActive()

                val rgbaTopDown = AvatarLayerCompositor.compositeToRgba(
                    layer = bakedLayer,
                    inputs = inputs,
                    bakeSize = boundedSize,
                )
                val rgbaBottomUp = flipRgbaVertically(rgbaTopDown, boundedSize, boundedSize)
                val hasAlpha = rgbaHasTransparency(rgbaBottomUp)
                ensureActive()

                commitCompositeResult(
                    bakedLayer = bakedLayer,
                    token = token,
                    size = boundedSize,
                    rgbaBottomUp = rgbaBottomUp,
                    hasAlpha = hasAlpha,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Best-effort client preview: keep existing authoritative avatar textures intact.
            } finally {
                synchronized(lock) {
                    if (activeTokens[bakedSlot] == token) {
                        val _ = activeJobs.remove(bakedSlot)
                        val _ = loadingSlotsByBaked.remove(bakedSlot)
                        publishLoadingSlotsLocked()
                    }
                }
            }
        }

        synchronized(lock) {
            if (activeTokens[bakedSlot] == token) {
                activeJobs[bakedSlot] = job
            } else {
                job.cancel()
            }
        }
    }

    private suspend fun collectLayerInputs(
        bakedLayer: BakedTextureLayer,
        wornWearables: Map<WearableType, List<WornWearable>>,
        editorState: BodyShapeEditorState,
        targetSize: Int,
    ): LayerInputCollectionOutcome {
        val inputs = ArrayList<AvatarLayerCompositor.LayerInput>()
        for (wearableType in bakedLayer.contributingWearables) {
            val slotsForType = bakedLayer.textureSlotsFor(wearableType)
            if (slotsForType.isEmpty()) continue

            val wornList = wornWearables[wearableType].orEmpty()
            val resolvedWearables = ArrayList<LLWearable>()
            if (wornList.isNotEmpty()) {
                for (worn in wornList) {
                    val wearable = resolveWearable(wearableType, worn, editorState)
                        ?: return LayerInputCollectionOutcome.Failed
                    val _ = resolvedWearables.add(wearable)
                }
            } else {
                val fallbackDraft = editorState.activeWearableFor(wearableType, null)
                if (fallbackDraft != null) {
                    val _ = resolvedWearables.add(fallbackDraft)
                }
            }

            for (wearable in resolvedWearables) {
                val textures = wearable.textures
                if (textures.isEmpty()) continue
                val (tintR, tintG, tintB) = AvatarLayerCompositor.extractWearableTint(wearableType, wearable.parameters)
                for (slotEntry in slotsForType) {
                    val texId = textures[slotEntry.teIndex] ?: continue
                    if (AvatarTextureSlots.isUnsetTexture(texId) ||
                        AvatarTextureSlots.isBomSentinel(texId)
                    ) {
                        continue
                    }
                    if (AvatarTextureSlots.isInvisibleTexture(texId)) {
                        if (slotEntry.isAlphaMask) {
                            val _ = inputs.add(
                                AvatarLayerCompositor.LayerInput(
                                    image = ZERO_ALPHA_MASK_IMAGE,
                                    isAlphaMask = true,
                                ),
                            )
                        }
                        continue
                    }
                    val decoded = awaitTexture(texId, targetSize)
                        ?: return LayerInputCollectionOutcome.Failed
                    val topDownImage = withContext(computeDispatcher) {
                        textureDataToTopDownJ2kImage(decoded, targetSize)
                    } ?: return LayerInputCollectionOutcome.Failed
                    val _ = inputs.add(
                        AvatarLayerCompositor.LayerInput(
                            image = topDownImage,
                            isAlphaMask = slotEntry.isAlphaMask,
                            tintR = tintR,
                            tintG = tintG,
                            tintB = tintB,
                        ),
                    )
                }
            }
        }
        val alphaSlotsForBaked = bakedLayer.textureSlotsFor(WearableType.ALPHA)
        if (alphaSlotsForBaked.isNotEmpty()) {
            val activeEphemeralMasks = synchronized(lock) {
                alphaSlotsForBaked.mapNotNull { slotEntry -> ephemeralAlphaMasks[slotEntry.teIndex] }
            }
            for (maskImage in activeEphemeralMasks) {
                val _ = inputs.add(
                    AvatarLayerCompositor.LayerInput(
                        image = maskImage,
                        isAlphaMask = true,
                    ),
                )
            }
        }
        return LayerInputCollectionOutcome.Ready(inputs)
    }

    private suspend fun resolveWearable(
        wearableType: WearableType,
        worn: WornWearable,
        editorState: BodyShapeEditorState,
    ): LLWearable? {
        editorState.activeWearableFor(wearableType, worn.itemId)?.let { return it }
        val key = WearableCacheKey(wearableType, worn.itemId, worn.assetId)
        synchronized(lock) {
            fetchedWearableCache[key]
        }?.let { return it }

        val fetched = try {
            fetchWornWearable(wearableType, worn.itemId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } ?: return null

        synchronized(lock) {
            if (fetchedWearableCache.size >= MAX_FETCHED_WEARABLE_CACHE) {
                val oldest = fetchedWearableCache.keys.firstOrNull()
                if (oldest != null) {
                    val _ = fetchedWearableCache.remove(oldest)
                }
            }
            fetchedWearableCache[key] = fetched
        }
        return fetched
    }

    private fun commitCompositeResult(
        bakedLayer: BakedTextureLayer,
        token: Long,
        size: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
    ) {
        val bakedSlot = bakedLayer.textureEntrySlot
        val existingOwnedId: UUID?
        synchronized(lock) {
            if (activeTokens[bakedSlot] != token) return
            existingOwnedId = ownedPreviewIds[bakedSlot]
        }

        // Never overwrite a user-managed Studio BoM binding on this channel.
        val currentBinding = localTextures.bomBindingForSlot(bakedSlot)?.localTextureId
        if (currentBinding != null && currentBinding != existingOwnedId) {
            if (existingOwnedId != null) {
                synchronized(lock) {
                    if (ownedPreviewIds[bakedSlot] == existingOwnedId) {
                        val _ = ownedPreviewIds.remove(bakedSlot)
                    }
                }
                removeLocalTexture(existingOwnedId)
            }
            return
        }

        if (existingOwnedId != null) {
            val updated = hotReloadLocalTexture(
                existingOwnedId,
                size,
                size,
                rgbaBottomUp,
                hasAlpha,
            )
            if (updated != null) {
                if (localTextures.bomBindingForSlot(bakedSlot)?.localTextureId != updated.id) {
                    val _ = applyLocalBomOverride(bakedSlot, updated.id)
                }
                return
            }
        }

        val (entry, evicted) = localTextures.register(
            displayName = "appearance_preview_${bakedLayer.name.lowercase()}",
            width = size,
            height = size,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = hasAlpha,
            pngBytes = ByteArray(0),
            usage = TextureUsage.SRGB_COLOR,
        )
        if (evicted.isNotEmpty()) {
            evictLocalTextureIds(evicted)
        }

        val shouldBind: Boolean
        synchronized(lock) {
            if (activeTokens[bakedSlot] == token) {
                ownedPreviewIds[bakedSlot] = entry.id
                shouldBind = true
            } else {
                shouldBind = false
            }
        }
        if (shouldBind) {
            val _ = applyLocalBomOverride(bakedSlot, entry.id)
        } else {
            removeLocalTexture(entry.id)
        }
    }

    private fun clearBakedSlot(bakedSlot: Int) {
        val jobToCancel: Job?
        val ownedId: UUID?
        synchronized(lock) {
            jobToCancel = activeJobs.remove(bakedSlot)
            val _ = activeTokens.remove(bakedSlot)
            val _ = loadingSlotsByBaked.remove(bakedSlot)
            ownedId = ownedPreviewIds.remove(bakedSlot)
            evictFetchedWearableCacheIfIdleLocked()
            publishLoadingSlotsLocked()
        }
        jobToCancel?.cancel()
        if (ownedId != null) {
            releaseOwnedOverride(bakedSlot = bakedSlot, ownedId = ownedId)
        }
    }

    private fun evictFetchedWearableCacheIfIdleLocked() {
        if (ownedPreviewIds.isEmpty() && activeJobs.isEmpty() && ephemeralAlphaMasks.isEmpty()) {
            fetchedWearableCache.clear()
        }
    }

    private fun releaseOwnedOverride(
        bakedSlot: Int,
        ownedId: UUID,
    ) {
        if (localTextures.bomBindingForSlot(bakedSlot)?.localTextureId == ownedId) {
            val _ = clearLocalBomOverride(bakedSlot)
        }
        removeLocalTexture(ownedId)
    }

    private fun hasExternalStudioBomOverride(bakedSlot: Int): Boolean {
        val ownedId = synchronized(lock) { ownedPreviewIds[bakedSlot] }
        val currentBinding = localTextures.bomBindingForSlot(bakedSlot)?.localTextureId
        return currentBinding != null && currentBinding != ownedId
    }

    private fun hasActiveOwnedPreview(bakedSlot: Int): Boolean {
        val (ownedId, hasActiveJob) = synchronized(lock) {
            ownedPreviewIds[bakedSlot] to (activeJobs[bakedSlot]?.isActive == true)
        }
        if (hasActiveJob) return true
        if (ownedId == null) return false
        val currentBinding = localTextures.bomBindingForSlot(bakedSlot)?.localTextureId
        return currentBinding == ownedId && localTextures.resolveBomOverride(bakedSlot) == ownedId
    }

    private fun loadingSlotsByBakedIndex(
        wearableTypes: Collection<WearableType>,
    ): Map<Int, Set<Int>> {
        val loadingByBakedIndex = LinkedHashMap<Int, LinkedHashSet<Int>>()
        for (wearableType in wearableTypes) {
            for (slot in AvatarTextureSlots.wearableSlotsFor(wearableType)) {
                val _ = loadingByBakedIndex
                    .getOrPut(slot.bakedIndex) { LinkedHashSet() }
                    .add(slot.teIndex)
            }
        }
        return loadingByBakedIndex
    }

    private fun hasOtherDirtyWearableForBakedSlot(
        editorState: BodyShapeEditorState,
        bakedSlot: Int,
    ): Boolean = editorState.dirtySlots.any { (dirtyType, _) ->
        bakedSlot in AvatarTextureSlots.affectedBakedSlots(dirtyType)
    }

    private fun hasEphemeralAlphaMaskForBakedSlot(bakedSlot: Int): Boolean = synchronized(lock) {
        ephemeralAlphaMasks.keys.any { teIndex ->
            val bakedIndex = AvatarTextureSlots.slotByIndex(teIndex)?.bakedIndex ?: return@any false
            AvatarTextureSlots.bakedIndexToSlot(bakedIndex) == bakedSlot
        }
    }

    private fun publishLoadingSlotsLocked() {
        if (loadingSlotsByBaked.isEmpty()) {
            _loadingTextureSlots.value = emptySet()
        } else {
            val combined = LinkedHashSet<Int>()
            for (slots in loadingSlotsByBaked.values) {
                val _ = combined.addAll(slots)
            }
            _loadingTextureSlots.value = combined
        }
    }

    companion object {
        const val TINT_PREVIEW_DEBOUNCE_MS = 40L
        private const val MAX_FETCHED_WEARABLE_CACHE = 32
        private val ZERO_ALPHA_MASK_IMAGE = J2kImage(
            width = 1,
            height = 1,
            components = 4,
            data = byteArrayOf(0, 0, 0, 0),
        )
    }
}

/**
 * Convert an uncompressed RGBA8 [TextureData] mip chain into a top-row-first [J2kImage] suitable
 * for [AvatarLayerCompositor.compositeToRgba], selecting the smallest mip level covering
 * [targetSize] to stay memory-bounded.
 */
internal fun textureDataToTopDownJ2kImage(
    data: TextureData,
    targetSize: Int = AvatarLayerCompositor.DEFAULT_BAKE_SIZE,
): J2kImage? {
    if (data.pixelFormat != TexturePixelFormat.RGBA8) return null
    if (data.levels.isEmpty() || data.width <= 0 || data.height <= 0) return null
    val safeTarget = targetSize.coerceAtLeast(1)

    var firstValidLevel = -1
    var coveringLevel = -1
    for (levelIndex in data.levels.indices) {
        val raw = data.levels[levelIndex]
        val lw = data.levelWidth(levelIndex)
        val lh = data.levelHeight(levelIndex)
        val requiredBytes = lw.toLong() * lh.toLong() * 4L
        if (raw.isEmpty() || requiredBytes <= 0L || raw.size.toLong() < requiredBytes) continue
        if (firstValidLevel < 0) firstValidLevel = levelIndex
        if (lw >= safeTarget && lh >= safeTarget) {
            coveringLevel = levelIndex
        }
    }
    val selectedLevel = if (coveringLevel >= 0) coveringLevel else firstValidLevel
    if (selectedLevel < 0) return null

    val raw = data.levels[selectedLevel]
    val lw = data.levelWidth(selectedLevel)
    val lh = data.levelHeight(selectedLevel)
    val totalBytes = lw * lh * 4
    val topDownBytes = if (data.isTopDown) {
        if (raw.size == totalBytes) raw.copyOf() else raw.copyOf(totalBytes)
    } else {
        flipRgbaVertically(raw, lw, lh)
    }
    return J2kImage(
        width = lw,
        height = lh,
        components = 4,
        data = topDownBytes,
    )
}

/** Flip an RGBA8 pixel buffer vertically between top-row-first and bottom-row-first layouts. */
internal fun flipRgbaVertically(
    rgba: ByteArray,
    width: Int,
    height: Int,
): ByteArray {
    if (width <= 0 || height <= 0) return ByteArray(0)
    val rowBytes = width * 4
    val totalBytes = rowBytes * height
    if (rgba.size < totalBytes) return ByteArray(0)
    val flipped = ByteArray(totalBytes)
    for (y in 0 until height) {
        val srcOffset = (height - 1 - y) * rowBytes
        rgba.copyInto(
            destination = flipped,
            destinationOffset = y * rowBytes,
            startIndex = srcOffset,
            endIndex = srcOffset + rowBytes,
        )
    }
    return flipped
}

/** Return true if any pixel in an RGBA8 buffer has alpha `< 255`. */
internal fun rgbaHasTransparency(rgba: ByteArray): Boolean {
    var i = 3
    while (i < rgba.size) {
        if ((rgba[i].toInt() and 0xFF) < 255) return true
        i += 4
    }
    return false
}
