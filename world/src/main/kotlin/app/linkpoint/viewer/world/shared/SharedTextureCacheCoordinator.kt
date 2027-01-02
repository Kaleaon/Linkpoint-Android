package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.KeyedTextureLruTracker
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.viewer.world.TextureUploadBudget
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Composition-based coordinator owning backend-agnostic GPU texture streaming, per-frame upload
 * budgeting, predictive preview-mip promotion, media texture lifecycle tracking, and VRAM-bounded
 * LRU eviction for both Filament and OpenGL ES texture caches.
 */
class SharedTextureCacheCoordinator<T : Any>(
    internal val fetcher: TextureFetcher,
    private val sharedPool: SharedRenderResourcePool?,
    internal val backend: TextureCacheBackend<T>,
    private val maxUploadsPerFrame: Int,
    private val maxPreloadUploadsPerFrame: Int = DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME,
    private val maxUploadBytesPerFrame: Long = DEFAULT_MAX_UPLOAD_BYTES_PER_FRAME,
    internal val clockMs: () -> Long = System::currentTimeMillis,
    private val clockNs: () -> Long = System::nanoTime,
    private val maxUploadTimeBudgetNs: Long = TextureUploadBudget.DEFAULT_MAX_TIME_BUDGET_NS,
    private val forceLinearColorSpace: Boolean = false,
    initialBudgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES,
    collectActiveTextureIds: (() -> Set<UUID>)? = null,
    collectActiveTextureIdsInto: ((MutableSet<UUID>) -> Unit)? = null,
) {
    /**
     * Lazy on-demand collector of texture UUIDs currently bound to active scene surfaces.
     * Prefer [collectActiveTextureIdsInto] on hot render-thread paths to avoid allocating a new
     * `HashSet` per scan. Reassigning either collector invalidates the per-frame active-ID cache.
     */
    var collectActiveTextureIds: (() -> Set<UUID>)? = collectActiveTextureIds
        set(value) {
            field = value
            // Clearing the scratch collector on reassignment ensures tests or callers that
            // override [collectActiveTextureIds] after renderer wiring take effect immediately.
            collectActiveTextureIdsInto = null
            invalidateFrameActiveTextureIds()
        }

    /**
     * Allocation-free scratch-set collector of texture UUIDs currently bound to active scene
     * surfaces. Takes precedence over [collectActiveTextureIds] when non-null and populates the
     * coordinator's reusable render-thread scratch set once per frame.
     */
    var collectActiveTextureIdsInto: ((MutableSet<UUID>) -> Unit)? = collectActiveTextureIdsInto
        set(value) {
            field = value
            invalidateFrameActiveTextureIds()
        }

    internal val activeTextureIdsScratch = HashSet<UUID>()
    internal var cachedFrameActiveTextureIds: Set<UUID>? = null
    internal var cachedFrameActiveTextureIdsValid: Boolean = false
    internal var cachedFrameActiveTextureIdsAtMs: Long = Long.MIN_VALUE
    internal var frameEvictionExhausted: Boolean = false
    internal var frameEvictionExhaustedProtectedMediaId: UUID? = null
    internal var frameEvictionExhaustedAtMs: Long = Long.MIN_VALUE
    internal var evictionLruScanCountForTest: Int = 0

    internal fun invalidateFrameActiveTextureIds() {
        cachedFrameActiveTextureIdsValid = false
        cachedFrameActiveTextureIds = null
        cachedFrameActiveTextureIdsAtMs = Long.MIN_VALUE
        clearFrameEvictionExhausted()
    }

    internal fun clearFrameEvictionExhausted() {
        frameEvictionExhausted = false
        frameEvictionExhaustedProtectedMediaId = null
        frameEvictionExhaustedAtMs = Long.MIN_VALUE
    }

    internal fun resolveFrameActiveTextureIds(nowMs: Long = clockMs()): Set<UUID>? {
        val scratchCollector = collectActiveTextureIdsInto
        val setCollector = collectActiveTextureIds
        if (scratchCollector == null && setCollector == null) {
            cachedFrameActiveTextureIdsValid = false
            cachedFrameActiveTextureIds = null
            cachedFrameActiveTextureIdsAtMs = Long.MIN_VALUE
            return null
        }
        if (cachedFrameActiveTextureIdsValid) {
            val ageMs = kotlin.math.abs(nowMs - cachedFrameActiveTextureIdsAtMs)
            if (ageMs < ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS) {
                return cachedFrameActiveTextureIds
            }
            invalidateFrameActiveTextureIds()
        }
        val resolved: Set<UUID> = if (scratchCollector != null) {
            activeTextureIdsScratch.clear()
            scratchCollector.invoke(activeTextureIdsScratch)
            activeTextureIdsScratch
        } else {
            requireNotNull(setCollector).invoke()
        }
        cachedFrameActiveTextureIds = resolved
        cachedFrameActiveTextureIdsAtMs = nowMs
        cachedFrameActiveTextureIdsValid = true
        return resolved
    }
    internal val textures = HashMap<TextureCacheKey, T>()
    internal val residentFullKeys = ConcurrentHashMap.newKeySet<TextureCacheKey>()
    internal val residentFullIds = ConcurrentHashMap.newKeySet<UUID>()
    internal val residentHasAlphaById = ConcurrentHashMap<UUID, Boolean>()
    internal val residentMediaKeys = ConcurrentHashMap.newKeySet<MediaTextureKey>()

    internal data class TextureHintKey(
        val colorSpace: TextureColorSpace,
        val usage: TextureUsage,
        val allowCompactRgb565: Boolean = true,
    )

    private data class HintEventKey(
        val id: UUID,
        val usage: TextureUsage,
    )

    internal sealed interface LruEntryKey {
        val id: UUID

        data class Asset(val key: TextureCacheKey) : LruEntryKey {
            override val id: UUID get() = key.id
        }

        data class Media(override val id: UUID) : LruEntryKey
    }

    /** Per-UUID requested color space + usage + RGB565 eligibility hints for queued priority uploads. */
    internal val queuedHints = HashMap<UUID, LinkedHashSet<TextureHintKey>>()
    private val readyEventQueue = ConcurrentLinkedQueue<HintEventKey>()
    private val readyEventPending = ConcurrentHashMap.newKeySet<HintEventKey>()
    private val failedEventQueue = ConcurrentLinkedQueue<HintEventKey>()
    private val failedEventPending = ConcurrentHashMap.newKeySet<HintEventKey>()

    // A pending fetch callback must finish its enqueue before teardown can clear the queues.
    internal val completionEventLock = Any()

    @Volatile
    internal var destroyed = false

    internal val fetcherCompletionListener = object : TextureFetcher.CompletionListener {
        override fun onFullReady(id: UUID, usage: TextureUsage) {
            if (destroyed) return
            enqueueReadyEvent(id, usage)
        }

        override fun onFailed(id: UUID, usage: TextureUsage) {
            if (destroyed) return
            enqueueFailedEvent(id, usage)
        }
    }

    init {
        fetcher.addCompletionListener(fetcherCompletionListener)
    }

    // Bakes-on-Mesh sentinel ids name a baked avatar slot, never a fetchable
    // asset: asset paths fail closed for them exactly like the null UUID.
    // Media textures keep the null-only rule (media lookup runs first).
    private fun isNonFetchableTextureId(id: UUID): Boolean = id == FaceAppearance.NULL_ID || AvatarTextureSlots.isBomSentinel(id)

    // Active-frame protection must not shield a stale null/BoM asset entry:
    // faces bound to a sentinel id are active every frame, so id-only
    // protection would keep such an entry resident forever. Media entries
    // keyed by a sentinel id stay protected (null-only media rule).
    internal fun isActiveFrameProtected(key: LruEntryKey, activeIds: Set<UUID>): Boolean = key.id in activeIds && !(key is LruEntryKey.Asset && isNonFetchableTextureId(key.id))

    private fun enqueueReadyEvent(id: UUID, usage: TextureUsage) {
        if (isNonFetchableTextureId(id)) return
        synchronized(completionEventLock) {
            if (destroyed) return
            val event = HintEventKey(id, usage)
            if (readyEventPending.add(event)) {
                val _ = readyEventQueue.add(event)
            }
        }
    }

    private fun enqueueFailedEvent(id: UUID, usage: TextureUsage) {
        if (isNonFetchableTextureId(id)) return
        synchronized(completionEventLock) {
            if (destroyed) return
            val event = HintEventKey(id, usage)
            if (failedEventPending.add(event)) {
                val _ = failedEventQueue.add(event)
            }
        }
    }

    internal fun clearReadyEvents() {
        while (true) {
            val event = readyEventQueue.poll() ?: break
            val _ = readyEventPending.remove(event)
        }
        readyEventPending.clear()
    }

    internal fun clearFailedEvents() {
        while (true) {
            val event = failedEventQueue.poll() ?: break
            val _ = failedEventPending.remove(event)
        }
        failedEventPending.clear()
    }
    internal val lru = KeyedTextureLruTracker<LruEntryKey>()
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = maxUploadsPerFrame,
        maxPreloadUploadsPerFrame = maxPreloadUploadsPerFrame,
        maxBytesPerFrame = maxUploadBytesPerFrame,
        maxTimeBudgetNs = maxUploadTimeBudgetNs,
        nanoClock = clockNs,
    )
    internal val loadQueue = PriorityTextureLoadQueue()

    val uploadsDeferredThisFrame: Boolean get() = uploadBudget.deferredThisFrame

    @Volatile
    var budgetBytes: Long = initialBudgetBytes.coerceAtLeast(1L)

    internal data class MediaTextureKey(
        val id: UUID,
        val colorSpace: TextureColorSpace,
    )

    internal val mediaTextures = HashMap<MediaTextureKey, T>()
    internal val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    internal val mediaBytes = HashMap<MediaTextureKey, Long>()
    internal val mediaLastUsed = HashMap<UUID, Long>()
    internal var mediaBytesUsed = 0L
    internal data class ResidentTextureInfo(
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int,
        val isPreviewMip: Boolean,
    )

    internal val assetBytes = HashMap<TextureCacheKey, Long>()
    internal val assetHasAlpha = HashMap<TextureCacheKey, Boolean>()
    internal val residentBytesById = ConcurrentHashMap<UUID, Long>()
    internal val residentInfoById = ConcurrentHashMap<UUID, ResidentTextureInfo>()
    private val evictedTextureCount = java.util.concurrent.atomic.AtomicLong(0L)
    private val evictedTextureBytes = java.util.concurrent.atomic.AtomicLong(0L)

    val textureBytesUsed: Long get() = (lru.bytesUsed - mediaBytesUsed).coerceAtLeast(0L)
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed
    val gpuTextureEvictions: Long get() = evictedTextureCount.get()
    val gpuTextureEvictedBytes: Long get() = evictedTextureBytes.get()
    val previewMipCount: Int get() = textures.values.count { backend.isPreviewMip(it) }
    var upgradedOnGpuCount: Int = 0
        private set

    /**
     * Thread-safe, lock-free lookup of currently resident GPU bytes for [id] (sum of uploaded
     * mip chains and media surfaces for that UUID), or `null` when not currently resident.
     * Never triggers texture downloads or render-thread locks.
     */
    fun residentBytesForTexture(id: UUID): Long? = residentBytesById[id]?.takeIf { it > 0L }

    /**
     * Thread-safe, lock-free snapshot of all currently resident GPU textures read directly from
     * [residentBytesById] and [residentInfoById] without acquiring render-thread locks.
     */
    fun residentTextureSnapshots(): Map<UUID, ResidentTextureSnapshot> {
        if (residentBytesById.isEmpty()) return emptyMap()
        val result = LinkedHashMap<UUID, ResidentTextureSnapshot>(residentBytesById.size)
        for ((id, bytes) in residentBytesById) {
            if (bytes <= 0L) continue
            val info = residentInfoById[id]
            result[id] = ResidentTextureSnapshot(
                id = id,
                width = info?.width ?: 0,
                height = info?.height ?: 0,
                targetMaxDimension = info?.targetMaxDimension ?: 0,
                isPreviewMip = info?.isPreviewMip ?: !residentFullIds.contains(id),
                residentGpuBytes = bytes,
            )
        }
        return result
    }

    internal fun adjustResidentBytes(id: UUID, deltaBytes: Long) {
        if (deltaBytes == 0L) return
        val remaining = residentBytesById.compute(id) { _, current ->
            val next = (current ?: 0L) + deltaBytes
            if (next <= 0L) null else next
        }
        if (remaining == null) {
            val _ = residentInfoById.remove(id)
        }
    }

    internal fun updateResidentInfo(
        id: UUID,
        width: Int,
        height: Int,
        targetMaxDimension: Int,
        isPreviewMip: Boolean,
    ) {
        val safeW = width.coerceAtLeast(0)
        val safeH = height.coerceAtLeast(0)
        val safeTarget = targetMaxDimension.coerceAtLeast(maxOf(safeW, safeH))
        val _ = residentInfoById.compute(id) { _, existing ->
            if (existing == null) {
                ResidentTextureInfo(safeW, safeH, safeTarget, isPreviewMip)
            } else {
                val mergedW = if (safeW > 0) maxOf(existing.width, safeW) else existing.width
                val mergedH = if (safeH > 0) maxOf(existing.height, safeH) else existing.height
                val mergedTarget = maxOf(existing.targetMaxDimension, safeTarget)
                ResidentTextureInfo(mergedW, mergedH, mergedTarget, isPreviewMip && existing.isPreviewMip)
            }
        }
    }

    internal fun recordGpuEviction(bytes: Long) {
        val _ = evictedTextureCount.incrementAndGet()
        val _ = evictedTextureBytes.addAndGet(bytes.coerceAtLeast(0L))
    }

    fun beginFrameBudget(budget: AdaptiveFrameGovernor.BudgetSnapshot? = null) {
        val nowNs = clockNs()
        if (budget != null) {
            uploadBudget.beginFrame(
                timeBudgetNs = budget.uploadTimeBudgetNs,
                maxUploads = budget.maxUploadsPerFrame,
                maxPreloadUploads = budget.maxPreloadUploadsPerFrame,
                maxBytes = budget.maxUploadBytesPerFrame,
                nowNanos = nowNs,
            )
        } else {
            uploadBudget.beginFrame(nowNanos = nowNs)
        }
        lru.beginFrame()
        invalidateFrameActiveTextureIds()
    }

    fun canAcceptForegroundUpload(): Boolean = !uploadBudget.deferredThisFrame &&
        (uploadBudget.uploadsThisFrame == 0 || uploadBudget.canUpload(0L, nowNanos = clockNs()))

    private fun normalizeColorSpace(colorSpace: TextureColorSpace): TextureColorSpace = if (forceLinearColorSpace) TextureColorSpace.LINEAR else colorSpace

    private fun normalizeMediaColorSpace(colorSpace: TextureColorSpace): TextureColorSpace = when {
        forceLinearColorSpace -> TextureColorSpace.LINEAR
        backend.supportsSrgbMedia() -> colorSpace
        else -> TextureColorSpace.SRGB
    }

    internal fun activeMediaColorSpaces(): List<TextureColorSpace> = when {
        forceLinearColorSpace -> MEDIA_COLOR_SPACES_LINEAR_ONLY
        backend.supportsSrgbMedia() -> MEDIA_COLOR_SPACES_SRGB_AND_LINEAR
        else -> MEDIA_COLOR_SPACES_SRGB_ONLY
    }

    internal fun hasAnyMediaResident(id: UUID): Boolean = mediaTextures.containsKey(MediaTextureKey(id, TextureColorSpace.SRGB)) ||
        mediaTextures.containsKey(MediaTextureKey(id, TextureColorSpace.LINEAR))

    private fun hasAnyMediaResidentConcurrent(id: UUID): Boolean = residentMediaKeys.contains(MediaTextureKey(id, TextureColorSpace.SRGB)) ||
        residentMediaKeys.contains(MediaTextureKey(id, TextureColorSpace.LINEAR))

    private fun isUsageCompatible(data: TextureData, requestedUsage: TextureUsage): Boolean {
        if (data.usage == requestedUsage) return true
        if (requestedUsage.isTangentNormalMap || data.usage.isTangentNormalMap) return false
        if (requestedUsage.preservesAlphaCoverage != data.usage.preservesAlphaCoverage) return false
        return data.pixelFormat == TexturePixelFormat.RGBA8 && !data.isTopDown
    }

    private fun peekCompatiblePooled(id: UUID, usage: TextureUsage): SharedTextureEntry? {
        val pool = sharedPool ?: return null
        pool.peekTexture(id, usage)?.takeIf { isUsageCompatible(it.data, usage) }?.let { return it }
        if (usage.isTangentNormalMap || usage.preservesAlphaCoverage) return null
        val alternateUsage = if (usage == TextureUsage.SRGB_COLOR) TextureUsage.LINEAR_DATA else TextureUsage.SRGB_COLOR
        return pool.peekTexture(id, alternateUsage)?.takeIf { isUsageCompatible(it.data, usage) }
    }

    private fun getCompatiblePooled(id: UUID, usage: TextureUsage): SharedTextureEntry? {
        val pool = sharedPool ?: return null
        val candidate = peekCompatiblePooled(id, usage) ?: return null
        return pool.getTexture(id, candidate.data.usage)?.takeIf { isUsageCompatible(it.data, usage) }
    }

    /**
     * Record a render-thread color-space and RGB565 compaction hint for [id] without inserting it
     * into the foreground [loadQueue]. Never relaxes an existing `allowCompactRgb565 = false`
     * restriction for linear data maps.
     */
    fun recordHint(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) {
        if (isNonFetchableTextureId(id)) return
        val resolvedCs = normalizeColorSpace(colorSpace)
        val set = queuedHints.getOrPut(id) { LinkedHashSet(2) }
        val nonCompactHint = TextureHintKey(resolvedCs, usage, allowCompactRgb565 = false)
        // Never relax a false (non-compact) restriction if any slot requested full precision;
        // a non-compact upload satisfies both non-compact and compact callers.
        if (allowCompactRgb565) {
            if (!set.contains(nonCompactHint)) {
                val _ = set.add(TextureHintKey(resolvedCs, usage, allowCompactRgb565 = true))
            }
        } else {
            val _ = set.remove(TextureHintKey(resolvedCs, usage, allowCompactRgb565 = true))
            val _ = set.add(nonCompactHint)
        }
        if (!isResidentFull(id, resolvedCs, usage, allowCompactRgb565)) {
            if (fetcher.peek(id, usage) != null) {
                enqueueReadyEvent(id, usage)
            } else if (fetcher.failure(id, usage) != null) {
                enqueueFailedEvent(id, usage)
            }
        }
    }

    /**
     * Record a backend-agnostic predictive prefetch usage hint into [queuedHints] so both
     * streamer-driven ([warmReadyPrefetches]) and fallback ([warmPreviewMip]) uploads target
     * the exact color space and RGB565 eligibility required by this backend.
     */
    fun recordPrefetchHint(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ) {
        if (forceLinearColorSpace) {
            recordHint(id, TextureColorSpace.LINEAR, usageHint.allowCompactRgb565)
            return
        }
        var recordedAny = false
        if (usageHint.wantsSrgb) {
            recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = true)
            recordedAny = true
        }
        if (usageHint.wantsLinear) {
            recordHint(id, TextureColorSpace.LINEAR, allowCompactRgb565 = usageHint.allowCompactRgb565ForLinear)
            recordedAny = true
        }
        if (!recordedAny) {
            recordHint(id, TextureColorSpace.SRGB, allowCompactRgb565 = usageHint.allowCompactRgb565)
        }
    }

    fun enqueuePriorityLocal(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int,
        highPriority: Boolean,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ) {
        if (isNonFetchableTextureId(id)) return
        recordHint(id, colorSpace, allowCompactRgb565, usage)
        loadQueue.enqueue(id, priorityTier, distanceSq, targetMaxDimension, highPriority, usage = usage)
    }

    fun drainPriorityQueueAndCollectUploaded(
        maxItems: Int = maxUploadsPerFrame,
        maxPriorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_DISTANT,
    ): Set<UUID> {
        if (maxItems <= 0) return emptySet()
        var uploadedIds: HashSet<UUID>? = null
        val streamer = sharedPool?.textureStreamer
        var remaining = maxItems
        if (streamer != null) {
            streamer.drainReadyForGpu(
                maxItems = remaining,
                maxPriorityTier = maxPriorityTier,
                shouldContinue = { canAcceptForegroundUpload() },
                consumer = { req, entry ->
                    if (tryUploadSharedEntry(req, entry)) {
                        val set = uploadedIds ?: HashSet<UUID>().also { uploadedIds = it }
                        val _ = set.add(req.id)
                        remaining = (remaining - 1).coerceAtLeast(0)
                    }
                    !uploadBudget.deferredThisFrame && remaining > 0
                },
            )
        }
        if (remaining > 0 && !uploadBudget.deferredThisFrame) {
            loadQueue.drainBudgeted(
                maxItems = remaining,
                maxPriorityTier = maxPriorityTier,
                shouldContinue = { canAcceptForegroundUpload() },
                consumer = { req ->
                    val hints = queuedHints[req.id]?.toList()
                        ?: listOf(
                            TextureHintKey(
                                TextureColorSpace.LINEAR,
                                TextureUsage.LINEAR_DATA,
                                allowCompactRgb565 = true,
                            ),
                        )
                    var anyUploaded = false
                    for (hintKey in hints) {
                        val prev = peekResident(req.id, hintKey.colorSpace, hintKey.usage, hintKey.allowCompactRgb565)
                        val res = get(
                            id = req.id,
                            highPriority = req.highPriority,
                            targetMaxDimension = req.targetMaxDimension,
                            colorSpace = hintKey.colorSpace,
                            allowCompactRgb565 = hintKey.allowCompactRgb565,
                            usage = hintKey.usage,
                        )
                        if (res != null && (prev == null || res !== prev)) {
                            anyUploaded = true
                        }
                        if (uploadBudget.deferredThisFrame) break
                    }
                    if (anyUploaded) {
                        val set = uploadedIds ?: HashSet<UUID>().also { uploadedIds = it }
                        val _ = set.add(req.id)
                    }
                    if (!uploadBudget.deferredThisFrame) {
                        pruneCompletedHints(req.id)
                    }
                    !uploadBudget.deferredThisFrame
                },
            )
        }
        drainFailedHintEvents()
        if (remaining > 0 && !uploadBudget.deferredThisFrame && !readyEventQueue.isEmpty()) {
            uploadedIds = drainReadyHintEvents(remaining, uploadedIds)
        }
        return uploadedIds ?: emptySet()
    }

    private fun drainFailedHintEvents() {
        while (true) {
            val event = failedEventQueue.poll() ?: break
            val _ = failedEventPending.remove(event)
            val hints = queuedHints[event.id] ?: continue
            val it = hints.iterator()
            while (it.hasNext()) {
                if (it.next().usage == event.usage) {
                    it.remove()
                }
            }
            if (hints.isEmpty()) {
                val _ = queuedHints.remove(event.id)
            }
        }
    }

    private fun drainReadyHintEvents(
        initialRemaining: Int,
        existingUploadedIds: HashSet<UUID>?,
    ): HashSet<UUID>? {
        var remaining = initialRemaining
        var uploadedIds = existingUploadedIds
        var deferredEvents: ArrayList<HintEventKey>? = null
        while (remaining > 0 && !uploadBudget.deferredThisFrame && canAcceptForegroundUpload()) {
            val event = readyEventQueue.poll() ?: break
            val _ = readyEventPending.remove(event)
            val hints = queuedHints[event.id] ?: continue
            drainReadyPeekCountForTest++
            val readyData = fetcher.peek(event.id, event.usage) ?: continue
            var anyUploaded = false
            var deferred = false
            val it = hints.iterator()
            while (it.hasNext()) {
                val hintKey = it.next()
                if (hintKey.usage != event.usage) continue
                if (isResidentFull(event.id, hintKey.colorSpace, hintKey.usage, hintKey.allowCompactRgb565)) {
                    it.remove()
                    continue
                }
                if (remaining <= 0 || uploadBudget.deferredThisFrame || !canAcceptForegroundUpload()) {
                    deferred = true
                    break
                }
                val prev = peekResident(event.id, hintKey.colorSpace, hintKey.usage, hintKey.allowCompactRgb565)
                val res = get(
                    id = event.id,
                    highPriority = false,
                    targetMaxDimension = readyData.targetMaxDimension,
                    colorSpace = hintKey.colorSpace,
                    allowCompactRgb565 = hintKey.allowCompactRgb565,
                    usage = hintKey.usage,
                )
                if (res != null && (prev == null || res !== prev)) {
                    anyUploaded = true
                    remaining = (remaining - 1).coerceAtLeast(0)
                }
                if (res != null && !backend.isPreviewMip(res)) {
                    it.remove()
                } else if (uploadBudget.deferredThisFrame) {
                    deferred = true
                    break
                }
            }
            if (anyUploaded) {
                val set = uploadedIds ?: HashSet<UUID>().also { uploadedIds = it }
                val _ = set.add(event.id)
            }
            if (hints.isEmpty()) {
                val _ = queuedHints.remove(event.id)
            }
            if (deferred) {
                val list = deferredEvents ?: ArrayList<HintEventKey>(2).also { deferredEvents = it }
                val _ = list.add(event)
            }
        }
        deferredEvents?.let { deferred ->
            for (event in deferred) {
                enqueueReadyEvent(event.id, event.usage)
            }
        }
        return uploadedIds
    }

    fun warmReadyPrefetches(
        maxItems: Int = maxPreloadUploadsPerFrame,
        defaultColorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): Int {
        if (maxItems <= 0) return 0
        val streamer = sharedPool?.textureStreamer ?: return 0
        return streamer.drainReadyForGpu(
            maxItems = maxItems,
            maxPriorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
            shouldContinue = { uploadBudget.canPreload(0L, nowNanos = clockNs()) },
            consumer = { req, entry ->
                val _ = tryUploadSharedEntry(req, entry, defaultColorSpace = defaultColorSpace)
                uploadBudget.canPreload(0L, nowNanos = clockNs())
            },
        )
    }

    private fun shouldPromote(existing: T, candidate: TextureData): Boolean {
        if (candidate.targetMaxDimension > fetcher.maxDimension) return false
        if (backend.isPreviewMip(existing)) {
            return !candidate.isPreviewMip || candidate.targetMaxDimension > backend.targetMaxDimension(existing)
        }
        return candidate.targetMaxDimension > backend.targetMaxDimension(existing)
    }

    private fun purgeIncompatible(
        id: UUID,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        poolUsage: TextureUsage = usage,
    ) {
        val _ = sharedPool?.removeTexture(id, poolUsage)
        fetcher.evictLocalPrepared(id, usage)
        fetcher.release(id, usage)
    }

    private fun requestCompatibleDecode(
        id: UUID,
        highPriority: Boolean,
        targetMaxDimension: Int,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = when {
        highPriority -> fetcher.requestAvatarProgressive(id, usage = usage)
        targetMaxDimension < fetcher.maxDimension -> fetcher.requestForDistance(id, targetMaxDimension, highPriority = false, usage = usage)
        else -> fetcher.request(id, highPriority = false, usage = usage)
    }

    private fun purgeIncompatibleAndReRequest(
        id: UUID,
        highPriority: Boolean,
        targetMaxDimension: Int,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        poolUsage: TextureUsage = usage,
    ) {
        purgeIncompatible(id, usage, poolUsage = poolUsage)
        val _ = requestCompatibleDecode(id, highPriority, targetMaxDimension, usage)
    }

    private fun tryUploadSharedEntry(
        req: PriorityTextureLoadQueue.Request,
        entry: SharedTextureEntry,
        defaultColorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): Boolean {
        val id = req.id
        if (isNonFetchableTextureId(id)) return false
        if (hasAnyMediaResident(id)) {
            pruneCompletedHints(id)
            return false
        }
        val isPrefetchTier = req.priorityTier >= PriorityTextureLoadQueue.TIER_PREVIEW_MIP
        req.usageHint?.let { recordPrefetchHint(id, it) }
        val fallbackColorSpace = normalizeColorSpace(if (isPrefetchTier) defaultColorSpace else TextureColorSpace.LINEAR)
        val fallbackUsage = if (entry.data.usage.isTangentNormalMap) {
            entry.data.usage
        } else {
            defaultTextureUsage(fallbackColorSpace)
        }
        val hints = queuedHints[id]?.toList()
            ?: listOf(
                TextureHintKey(
                    fallbackColorSpace,
                    fallbackUsage,
                    allowCompactRgb565 = true,
                ),
            )
        var anyUploaded = false
        for (hintKey in hints) {
            if (!isUsageCompatible(entry.data, hintKey.usage)) continue
            val colorSpace = hintKey.colorSpace
            val nonCompactKey = TextureCacheKey(id, colorSpace, hintKey.usage, allowCompactRgb565 = false)
            val key = if (hintKey.allowCompactRgb565 && textures.containsKey(nonCompactKey)) {
                nonCompactKey
            } else {
                TextureCacheKey(id, colorSpace, hintKey.usage, hintKey.allowCompactRgb565)
            }
            val uploadAllowCompactRgb565 = key.allowCompactRgb565
            val existing = textures[key]
            if (existing != null) {
                if (!isPrefetchTier) {
                    lru.recordTouch(LruEntryKey.Asset(key))
                }
                if (!backend.isPreviewMip(existing) && !shouldPromote(existing, entry.data)) continue
                if (!backend.isUploadCompatible(entry.data, entry, colorSpace, uploadAllowCompactRgb565)) {
                    purgeIncompatibleAndReRequest(
                        id,
                        highPriority = req.highPriority,
                        targetMaxDimension = req.targetMaxDimension,
                        usage = hintKey.usage,
                        poolUsage = entry.data.usage,
                    )
                    return anyUploaded
                }
                if (!shouldPromote(existing, entry.data)) continue
                val upgraded = promoteFromPreview(key, existing, entry.data, entry, uploadAllowCompactRgb565)
                if (upgraded === existing && uploadBudget.deferredThisFrame) {
                    sharedPool?.textureStreamer?.requeueReadyForGpu(req)
                    return anyUploaded
                }
                if (upgraded !== existing) anyUploaded = true
                continue
            }
            if (!backend.isUploadCompatible(entry.data, entry, colorSpace, uploadAllowCompactRgb565)) {
                purgeIncompatibleAndReRequest(
                    id,
                    highPriority = req.highPriority,
                    targetMaxDimension = req.targetMaxDimension,
                    usage = hintKey.usage,
                    poolUsage = entry.data.usage,
                )
                return anyUploaded
            }
            val b = backend.estimateBytes(entry.data, colorSpace, uploadAllowCompactRgb565)
            val nowNs = clockNs()
            val allowed = if (isPrefetchTier) {
                uploadBudget.canPreload(b, nowNanos = nowNs)
            } else {
                uploadBudget.canUpload(b, nowNanos = nowNs)
            }
            if (!allowed) {
                if (!isPrefetchTier) uploadBudget.markDeferred()
                sharedPool?.textureStreamer?.requeueReadyForGpu(req)
                return anyUploaded
            }
            val uploaded = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
                backend.upload(id, entry.data, entry, colorSpace, uploadAllowCompactRgb565)
            }
            if (!backend.isValid(uploaded)) continue
            uploadBudget.recordUpload(b)
            evictFor(b)
            recordResident(
                key = key,
                uploaded = uploaded,
                byteSize = b,
                markUsedThisFrame = !isPrefetchTier,
                hasAlpha = entry.data.hasAlpha,
                width = entry.data.width,
                height = entry.data.height,
            )
            anyUploaded = true
        }
        if (!uploadBudget.deferredThisFrame) {
            pruneCompletedHints(id)
        }
        return anyUploaded
    }

    fun peekResident(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): T? {
        if (id == FaceAppearance.NULL_ID) return null
        mediaTextures[MediaTextureKey(id, normalizeMediaColorSpace(colorSpace))]?.let {
            return backend.resolveMediaTextureView(it, colorSpace)
        }
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        val resolvedCs = normalizeColorSpace(colorSpace)
        val nonCompact = textures[TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565 = false)]
        if (nonCompact != null || !allowCompactRgb565) return nonCompact
        return textures[TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565 = true)]
    }

    /** Inspect any resident variant of [id] (media, SRGB, LINEAR, or TANGENT_NORMAL) without triggering a fetch. */
    fun peekAnyResident(id: UUID): T? {
        if (id == FaceAppearance.NULL_ID) return null
        mediaTextures[MediaTextureKey(id, TextureColorSpace.SRGB)]?.let { return it }
        mediaTextures[MediaTextureKey(id, TextureColorSpace.LINEAR)]?.let { return it }
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        for (variant in ASSET_KEY_VARIANTS) {
            textures[TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565)]?.let { return it }
        }
        return null
    }

    /**
     * Thread-safe, lock-free lookup of whether a currently resident GPU texture for [id]
     * contains an alpha channel.
     *
     * Returns `null` for [FaceAppearance.NULL_ID], non-media BoM sentinels, and non-resident
     * textures (fail-closed), `true` (or the backend-reported value) for resident media textures,
     * and the backend-reported or decoded `hasAlpha` flag for resident asset textures. Safe to
     * call from background culling threads.
     */
    fun peekHasAlpha(id: UUID): Boolean? {
        if (id == FaceAppearance.NULL_ID) return null
        if (hasAnyMediaResidentConcurrent(id)) return residentHasAlphaById[id] ?: true
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        return residentHasAlphaById[id]
    }

    internal fun refreshResidentHasAlpha(id: UUID) {
        var foundOpaque = false
        for (cs in TextureColorSpace.entries) {
            val media = mediaTextures[MediaTextureKey(id, cs)] ?: continue
            when (backend.hasAlpha(media) ?: true) {
                true -> {
                    residentHasAlphaById[id] = true
                    return
                }

                false -> foundOpaque = true
            }
        }
        if (!AvatarTextureSlots.isBomSentinel(id)) {
            for (variant in ASSET_KEY_VARIANTS) {
                val key = TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565)
                val tex = textures[key] ?: continue
                when (backend.hasAlpha(tex) ?: assetHasAlpha[key]) {
                    true -> {
                        residentHasAlphaById[id] = true
                        return
                    }

                    false -> foundOpaque = true

                    null -> Unit
                }
            }
        }
        if (foundOpaque) {
            residentHasAlphaById[id] = false
        } else {
            val _ = residentHasAlphaById.remove(id)
        }
    }

    fun isResidentFull(id: UUID): Boolean = id != FaceAppearance.NULL_ID &&
        (hasAnyMediaResident(id) || (!AvatarTextureSlots.isBomSentinel(id) && residentFullIds.contains(id)))

    fun isResidentFull(
        id: UUID,
        colorSpace: TextureColorSpace,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
        allowCompactRgb565: Boolean = true,
    ): Boolean {
        if (id == FaceAppearance.NULL_ID) return false
        if (residentMediaKeys.contains(MediaTextureKey(id, normalizeMediaColorSpace(colorSpace)))) return true
        if (AvatarTextureSlots.isBomSentinel(id)) return false
        val resolvedCs = normalizeColorSpace(colorSpace)
        if (residentFullKeys.contains(TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565 = false))) return true
        return allowCompactRgb565 && residentFullKeys.contains(TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565 = true))
    }

    internal val queuedHintCount: Int get() = queuedHints.size

    internal fun hasQueuedHints(id: UUID): Boolean = !isNonFetchableTextureId(id) && queuedHints.containsKey(id)

    internal val readyEventQueueSizeForTest: Int get() = readyEventQueue.size

    internal val failedEventQueueSizeForTest: Int get() = failedEventQueue.size

    internal var drainReadyPeekCountForTest: Int = 0
        private set

    internal fun markResidentFullForTest(id: UUID, resident: Boolean) {
        val key = TextureCacheKey(id, TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA, allowCompactRgb565 = true)
        if (resident) {
            val _ = residentFullKeys.add(key)
            val _ = residentFullIds.add(id)
        } else {
            for (variant in ASSET_KEY_VARIANTS) {
                val _ = residentFullKeys.remove(TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565))
            }
            val _ = residentFullIds.remove(id)
        }
    }

    internal fun setHasAlphaForTest(id: UUID, hasAlpha: Boolean?) {
        if (hasAlpha == null) {
            val _ = residentHasAlphaById.remove(id)
        } else {
            residentHasAlphaById[id] = hasAlpha
        }
    }

    internal fun insertResidentAssetForTest(id: UUID, texture: T, byteSize: Long, hasAlpha: Boolean? = null) {
        val key = TextureCacheKey(id, TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA, allowCompactRgb565 = true)
        recordResident(key, texture, byteSize, markUsedThisFrame = false, hasAlpha = hasAlpha)
    }

    fun warmPreviewMip(
        id: UUID,
        usageHint: PredictiveTextureUsageHint,
    ): Boolean {
        if (isNonFetchableTextureId(id)) return false
        recordPrefetchHint(id, usageHint)
        val targets = queuedHints[id]?.toList() ?: return false
        return warmPreviewMipTargets(id, targets)
    }

    fun warmPreviewMip(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ): Boolean {
        if (isNonFetchableTextureId(id)) return false
        val resolvedCs = normalizeColorSpace(colorSpace)
        return warmPreviewMipTargets(
            id = id,
            targets = listOf(TextureHintKey(resolvedCs, usage, allowCompactRgb565)),
        )
    }

    private fun warmPreviewMipTargets(
        id: UUID,
        targets: List<TextureHintKey>,
    ): Boolean {
        if (hasAnyMediaResident(id)) {
            pruneCompletedHints(id)
            return false
        }
        val missingTargets = targets.filter { hintKey ->
            val resolvedCs = normalizeColorSpace(hintKey.colorSpace)
            val nonCompactKey = TextureCacheKey(id, resolvedCs, hintKey.usage, allowCompactRgb565 = false)
            if (hintKey.allowCompactRgb565) {
                !textures.containsKey(nonCompactKey) &&
                    !textures.containsKey(TextureCacheKey(id, resolvedCs, hintKey.usage, allowCompactRgb565 = true))
            } else {
                !textures.containsKey(nonCompactKey)
            }
        }
        if (missingTargets.isEmpty()) {
            pruneCompletedHints(id)
            return false
        }
        var anyWarmed = false
        for (hintKey in missingTargets) {
            val resolvedCs = normalizeColorSpace(hintKey.colorSpace)
            val usage = hintKey.usage
            val allowCompactRgb565 = hintKey.allowCompactRgb565
            val nonCompactKey = TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565 = false)
            if (textures.containsKey(nonCompactKey)) continue
            val key = TextureCacheKey(id, resolvedCs, usage, allowCompactRgb565)
            if (textures.containsKey(key)) continue
            val pooled = peekCompatiblePooled(id, usage)
            val mip = pooled?.data ?: fetcher.peekMip(id, usage) ?: continue
            if (!backend.isUploadCompatible(mip, pooled, resolvedCs, allowCompactRgb565)) {
                purgeIncompatible(id, usage, poolUsage = pooled?.data?.usage ?: usage)
                if (mip.isPreviewMip) {
                    val _ = fetcher.requestMip(id, mip.targetMaxDimension, usage = usage)
                } else {
                    val _ = requestCompatibleDecode(id, highPriority = false, targetMaxDimension = mip.targetMaxDimension, usage = usage)
                }
                continue
            }
            val b = backend.estimateBytes(mip, resolvedCs, allowCompactRgb565)
            if (!uploadBudget.canPreload(b, nowNanos = clockNs())) break
            val uploaded = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
                backend.upload(id, mip, pooled, resolvedCs, allowCompactRgb565)
            }
            if (!backend.isValid(uploaded)) continue
            uploadBudget.recordUpload(b)
            evictFor(b)
            recordResident(
                key = key,
                uploaded = uploaded,
                byteSize = b,
                markUsedThisFrame = false,
                hasAlpha = mip.hasAlpha,
                width = mip.width,
                height = mip.height,
            )
            if (pooled == null) {
                if (sharedPool != null && sharedPool.isBackendSwapPinned) {
                    val _ = sharedPool.putTexture(id, mip)
                }
                if (mip.isPreviewMip) fetcher.releaseMip(id, usage) else fetcher.release(id, usage)
            }
            anyWarmed = true
        }
        pruneCompletedHints(id)
        return anyWarmed
    }

    fun get(
        id: UUID,
        highPriority: Boolean = false,
        targetMaxDimension: Int = fetcher.maxDimension,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
        allowCompactRgb565: Boolean = true,
        usage: TextureUsage = defaultTextureUsage(colorSpace),
    ): T? {
        if (id == FaceAppearance.NULL_ID) return null
        mediaTextures[MediaTextureKey(id, normalizeMediaColorSpace(colorSpace))]?.let {
            mediaLastUsed[id] = clockMs()
            lru.recordTouch(LruEntryKey.Media(id))
            return backend.resolveMediaTextureView(it, colorSpace)
        }
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        val resolvedColorSpace = normalizeColorSpace(colorSpace)
        val nonCompactKey = TextureCacheKey(id, resolvedColorSpace, usage, allowCompactRgb565 = false)
        val requestedKey = TextureCacheKey(id, resolvedColorSpace, usage, allowCompactRgb565)
        val activeCap = fetcher.maxDimension
        val effectiveTarget = minOf(targetMaxDimension, activeCap)
        var existingKey = if (allowCompactRgb565 && textures.containsKey(nonCompactKey)) nonCompactKey else requestedKey
        var existing = textures[existingKey]
        if (existing != null && backend.targetMaxDimension(existing) > activeCap) {
            evictResident(existingKey)
            if (existingKey != requestedKey) {
                existingKey = requestedKey
                existing = textures[existingKey]
                if (existing != null && backend.targetMaxDimension(existing) > activeCap) {
                    evictResident(existingKey)
                    existing = null
                }
            } else {
                existing = null
            }
        }
        if (existing != null) {
            val residentTarget = backend.targetMaxDimension(existing)
            lru.recordTouch(LruEntryKey.Asset(existingKey))
            if (!backend.isPreviewMip(existing) && residentTarget >= effectiveTarget) return existing
            var current = existing
            val pooled = peekCompatiblePooled(id, usage)
            if (pooled != null) {
                if (!backend.isUploadCompatible(pooled.data, pooled, existingKey.colorSpace, existingKey.allowCompactRgb565)) {
                    purgeIncompatible(id, usage, poolUsage = pooled.data.usage)
                } else if (shouldPromote(current, pooled.data)) {
                    current = promoteFromPreview(existingKey, current, pooled.data, pooled, existingKey.allowCompactRgb565)
                    if (!backend.isPreviewMip(current) && backend.targetMaxDimension(current) >= effectiveTarget) {
                        return current
                    }
                }
            }
            val needsHigherTarget =
                highPriority ||
                    effectiveTarget > backend.targetMaxDimension(current) ||
                    (backend.isPreviewMip(current) && effectiveTarget >= activeCap)
            if (needsHigherTarget) {
                if (effectiveTarget < activeCap && !highPriority) {
                    val _ = fetcher.requestForDistance(id, effectiveTarget, highPriority = false, usage = usage)
                } else {
                    val _ = fetcher.request(id, highPriority = highPriority, usage = usage)
                }
            }
            val candidate = fetcher.peek(id, usage)
            if (candidate != null) {
                if (!backend.supportsFormat(candidate.pixelFormat)) {
                    purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = effectiveTarget, usage = usage)
                    return current
                }
                if (shouldPromote(current, candidate)) {
                    val entry = if (sharedPool?.isBackendSwapPinned == true) sharedPool.putTexture(id, candidate) else null
                    val upgraded = promoteFromPreview(existingKey, current, candidate, entry, existingKey.allowCompactRgb565)
                    if (upgraded !== current) {
                        if (candidate.isPreviewMip) fetcher.releaseMip(id, usage) else fetcher.release(id, usage)
                    }
                    return upgraded
                }
            }
            return current
        }
        val key = requestedKey

        val pooled = getCompatiblePooled(id, usage)
        if (pooled != null) {
            val data = pooled.data
            if (data.targetMaxDimension > activeCap) {
                val _ = sharedPool?.removeTexture(id, data.usage)
            } else if (!backend.isUploadCompatible(data, pooled, resolvedColorSpace, allowCompactRgb565)) {
                purgeIncompatible(id, usage, poolUsage = data.usage)
            } else {
                if (data.isPreviewMip) {
                    val needsHigherTarget =
                        highPriority ||
                            effectiveTarget > data.targetMaxDimension ||
                            effectiveTarget >= activeCap
                    if (needsHigherTarget) {
                        val _ = requestCompatibleDecode(id, highPriority, effectiveTarget, usage)
                    }
                    val fullData = fetcher.peek(id, usage)
                    if (fullData != null) {
                        if (!backend.supportsFormat(fullData.pixelFormat)) {
                            purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = effectiveTarget, usage = usage)
                        } else if (fullData.targetMaxDimension <= activeCap && (!fullData.isPreviewMip || fullData.targetMaxDimension > data.targetMaxDimension)) {
                            val fullBytes = backend.estimateBytes(fullData, resolvedColorSpace, allowCompactRgb565)
                            if (!uploadBudget.canUpload(fullBytes, nowNanos = clockNs())) {
                                uploadBudget.markDeferred()
                                return null
                            }
                            val uploadedFull = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
                                backend.upload(id, fullData, null, resolvedColorSpace, allowCompactRgb565)
                            }
                            if (backend.isValid(uploadedFull)) {
                                uploadBudget.recordUpload(fullBytes)
                                evictFor(fullBytes)
                                if (sharedPool?.isBackendSwapPinned == true) {
                                    val _ = sharedPool.putTexture(id, fullData)
                                }
                                recordResident(
                                    key = key,
                                    uploaded = uploadedFull,
                                    byteSize = fullBytes,
                                    markUsedThisFrame = true,
                                    hasAlpha = fullData.hasAlpha,
                                    width = fullData.width,
                                    height = fullData.height,
                                )
                                if (fullData.isPreviewMip) fetcher.releaseMip(id, usage) else fetcher.release(id, usage)
                                return uploadedFull
                            }
                        }
                    }
                }
                val b = backend.estimateBytes(data, resolvedColorSpace, allowCompactRgb565)
                if (!uploadBudget.canUpload(b, nowNanos = clockNs())) {
                    uploadBudget.markDeferred()
                    return null
                }
                val uploaded = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
                    backend.upload(id, data, pooled, resolvedColorSpace, allowCompactRgb565)
                }
                if (!backend.isValid(uploaded)) return null
                uploadBudget.recordUpload(b)
                evictFor(b)
                recordResident(
                    key = key,
                    uploaded = uploaded,
                    byteSize = b,
                    markUsedThisFrame = true,
                    hasAlpha = data.hasAlpha,
                    width = data.width,
                    height = data.height,
                )
                return uploaded
            }
        }

        val queued = requestCompatibleDecode(id, highPriority, effectiveTarget, usage)
        if (!queued) return null
        val data = fetcher.peek(id, usage) ?: fetcher.peekMip(id, usage) ?: return null
        if (data.targetMaxDimension > activeCap) return null
        if (!backend.supportsFormat(data.pixelFormat)) {
            purgeIncompatibleAndReRequest(id, highPriority = highPriority, targetMaxDimension = effectiveTarget, usage = usage)
            return null
        }
        val b = backend.estimateBytes(data, resolvedColorSpace, allowCompactRgb565)
        if (!uploadBudget.canUpload(b, nowNanos = clockNs())) {
            uploadBudget.markDeferred()
            return null
        }
        val uploaded = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
            backend.upload(id, data, null, resolvedColorSpace, allowCompactRgb565)
        }
        if (!backend.isValid(uploaded)) return null
        uploadBudget.recordUpload(b)
        evictFor(b)
        if (sharedPool?.isBackendSwapPinned == true) {
            val _ = sharedPool.putTexture(id, data)
        }
        recordResident(
            key = key,
            uploaded = uploaded,
            byteSize = b,
            markUsedThisFrame = true,
            hasAlpha = data.hasAlpha,
            width = data.width,
            height = data.height,
        )
        if (data.isPreviewMip) fetcher.releaseMip(id, usage) else fetcher.release(id, usage)
        return uploaded
    }

    internal fun evictResident(key: TextureCacheKey) {
        val removed = textures.remove(key) ?: return
        val _ = assetHasAlpha.remove(key)
        val bytes = assetBytes.remove(key) ?: lru.bytesOf(LruEntryKey.Asset(key))
        adjustResidentBytes(key.id, -bytes)
        lru.remove(LruEntryKey.Asset(key))
        clearFrameEvictionExhausted()
        val _ = residentFullKeys.remove(key)
        if (!hasAnyMediaResident(key.id) && !hasAnyFullNonMediaResident(key.id)) {
            val _ = residentFullIds.remove(key.id)
        }
        if (!hasAnyNonMediaResident(key.id)) {
            val _ = queuedHints.remove(key.id)
        }
        refreshResidentHasAlpha(key.id)
        backend.destroyEvictedTexture(key.id, removed)
        recordGpuEviction(bytes)
    }

    private fun recordResident(
        key: TextureCacheKey,
        uploaded: T,
        byteSize: Long,
        markUsedThisFrame: Boolean,
        hasAlpha: Boolean? = null,
        width: Int = 0,
        height: Int = 0,
    ) {
        val clampedBytes = byteSize.coerceAtLeast(0L)
        val prevBytes = assetBytes.put(key, clampedBytes) ?: 0L
        adjustResidentBytes(key.id, clampedBytes - prevBytes)
        textures[key] = uploaded
        val resolvedAlpha = backend.hasAlpha(uploaded) ?: hasAlpha
        if (resolvedAlpha != null) {
            assetHasAlpha[key] = resolvedAlpha
        } else {
            val _ = assetHasAlpha.remove(key)
        }
        refreshResidentHasAlpha(key.id)
        val previewMip = backend.isPreviewMip(uploaded)
        if (!previewMip) {
            val _ = residentFullKeys.add(key)
            val _ = residentFullIds.add(key.id)
            pruneCompletedHints(key.id)
        }
        updateResidentInfo(
            id = key.id,
            width = width,
            height = height,
            targetMaxDimension = backend.targetMaxDimension(uploaded),
            isPreviewMip = previewMip,
        )
        lru.recordInsert(LruEntryKey.Asset(key), clampedBytes, markUsedThisFrame = markUsedThisFrame)
    }

    private fun promoteFromPreview(
        key: TextureCacheKey,
        existing: T,
        fullData: TextureData,
        entry: SharedTextureEntry?,
        allowCompactRgb565: Boolean,
    ): T {
        if (!backend.isUploadCompatible(fullData, entry, key.colorSpace, allowCompactRgb565)) {
            purgeIncompatibleAndReRequest(
                key.id,
                highPriority = false,
                targetMaxDimension = fullData.targetMaxDimension,
                usage = key.usage,
                poolUsage = fullData.usage,
            )
            return existing
        }
        val newBytes = backend.estimateBytes(fullData, key.colorSpace, allowCompactRgb565)
        if (!uploadBudget.canUpload(newBytes, nowNanos = clockNs())) {
            uploadBudget.markDeferred()
            return existing
        }
        val upgraded = app.linkpoint.core.diagnostics.CoreTrace.section("Linkpoint.GpuTextureUpload") {
            backend.upload(key.id, fullData, entry, key.colorSpace, allowCompactRgb565)
        }
        if (!backend.isValid(upgraded)) return existing
        uploadBudget.recordUpload(newBytes)
        val lruKey = LruEntryKey.Asset(key)
        val oldBytes = lru.bytesOf(lruKey)
        evictFor((newBytes - oldBytes).coerceAtLeast(0L))
        backend.destroyPromotedPreview(key.id, existing, upgraded)
        val clampedNewBytes = newBytes.coerceAtLeast(0L)
        val prevAssetBytes = assetBytes.put(key, clampedNewBytes) ?: 0L
        adjustResidentBytes(key.id, clampedNewBytes - prevAssetBytes)
        textures[key] = upgraded
        assetHasAlpha[key] = backend.hasAlpha(upgraded) ?: fullData.hasAlpha
        refreshResidentHasAlpha(key.id)
        val upgradedPreviewMip = backend.isPreviewMip(upgraded)
        if (!upgradedPreviewMip) {
            val _ = residentFullKeys.add(key)
            val _ = residentFullIds.add(key.id)
            pruneCompletedHints(key.id)
        } else {
            val _ = residentFullKeys.remove(key)
            if (!hasAnyMediaResident(key.id) && !hasAnyFullNonMediaResident(key.id)) {
                val _ = residentFullIds.remove(key.id)
            }
        }
        residentInfoById[key.id] = ResidentTextureInfo(
            width = fullData.width.coerceAtLeast(0),
            height = fullData.height.coerceAtLeast(0),
            targetMaxDimension = backend.targetMaxDimension(upgraded).coerceAtLeast(maxOf(fullData.width, fullData.height)),
            isPreviewMip = upgradedPreviewMip,
        )
        lru.recordResize(lruKey, newBytes)
        upgradedOnGpuCount++
        return upgraded
    }

    fun failed(id: UUID): Boolean = !isNonFetchableTextureId(id) && fetcher.failure(id) != null

    /**
     * Return a resident media texture for [id] and refresh its LRU recency and idle timestamp
     * without ever triggering network asset fetches or priority queueing on a miss.
     */
    fun getResidentMedia(
        id: UUID,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): T? = if (id == FaceAppearance.NULL_ID) {
        null
    } else {
        mediaTextures[MediaTextureKey(id, normalizeMediaColorSpace(colorSpace))]?.let {
            mediaLastUsed[id] = clockMs()
            lru.recordTouch(LruEntryKey.Media(id))
            backend.resolveMediaTextureView(it, colorSpace)
        }
    }

    /**
     * Refresh the LRU position of any resident color-space variant or media texture of [id] to the
     * current frame. Called when a surface unbinds a texture or leaves the scene so newly unbound
     * textures age out in true least-recently-unbound order.
     */
    fun touch(id: UUID) {
        if (id == FaceAppearance.NULL_ID) return
        // BoM sentinel ids never name a fetchable asset: do not refresh stale
        // asset variants in the LRU. Media keyed by a sentinel id still touches.
        if (!AvatarTextureSlots.isBomSentinel(id)) {
            for (variant in ASSET_KEY_VARIANTS) {
                lru.recordTouch(LruEntryKey.Asset(TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565)))
            }
        }
        if (hasAnyMediaResident(id)) {
            lru.recordTouch(LruEntryKey.Media(id))
        }
    }

    fun updateMediaFrame(id: UUID, frameData: MediaFrame, backgroundColorArgb: Int, clearFirst: Boolean): Boolean = updateMediaFrameImpl(id, frameData, backgroundColorArgb, clearFirst)

    fun pruneMediaTextures(
        nowMs: Long,
        forceAll: Boolean = false,
        protectedIds: Set<UUID>? = null,
    ) = pruneMediaTexturesImpl(nowMs, forceAll, protectedIds)

    /**
     * Evict any resident media texture (regardless of active/visible status) whose dimensions
     * exceed the backend's current cap (`backend.mediaTextureExceedsCap`). Called when a runtime
     * device tier downgrade lowers the effective media texture dimension cap.
     */
    fun evictOversizedMediaTextures() = evictOversizedMediaTexturesImpl()

    /** Returns `true` when any color-space variant of media texture [id] is currently resident. */
    fun hasResidentMedia(id: UUID): Boolean = id != FaceAppearance.NULL_ID && hasAnyMediaResident(id)

    /**
     * Evict only the dynamic media texture entry for [id] (preserving any cached static asset
     * texture for [id] so subsequent [get] calls fall back cleanly to the static prim texture).
     *
     * @return `true` when at least one resident media texture variant was evicted.
     */
    fun evictMedia(id: UUID): Boolean {
        if (id == FaceAppearance.NULL_ID || !hasAnyMediaResident(id)) return false
        evictMediaInternal(id, removeFromLru = true)
        return true
    }

    /**
     * Reclaim GPU texture memory according to [tier]:
     * - [MemoryTrimTier.MODERATE]: evict down to 75% of [budgetBytes]
     * - [MemoryTrimTier.NORMAL]: evict down to 50% of [budgetBytes]
     * - [MemoryTrimTier.AGGRESSIVE]: evict down to 0 bytes (preserving active-frame entries and
     *   currently bound media textures in [collectActiveTextureIds] only when [protectActiveFrame]
     *   is true; all unbound media textures are pruned immediately regardless of
     *   [app.linkpoint.core.scene.ObjectMediaPlayback.MAX_INACTIVE_MS])
     *
     * Evaluates combined world + media texture bytes against the trim target, always invokes
     * [TextureCacheBackend.destroyEvictedTexture] for evicted world textures and
     * [TextureCacheBackend.destroyPrunedMedia] for evicted or stale media textures.
     */
    fun trimMemory(
        tier: MemoryTrimTier,
        protectActiveFrame: Boolean = true,
    ) = trimMemoryImpl(tier, protectActiveFrame)

    /**
     * Sweep inactive GPU textures on a region change even when resident bytes are below
     * [budgetBytes]. Prunes unbound media textures and evicts all resident asset textures not used
     * in the current frame and absent from [collectActiveTextureIds], bypassing `usedLastFrame`
     * protection so departed-region textures from the previous frame are reclaimed immediately.
     */
    fun evictInactiveOnRegionChange() = evictInactiveOnRegionChangeImpl()

    internal fun hasAnyFullNonMediaResident(id: UUID): Boolean {
        for (variant in ASSET_KEY_VARIANTS) {
            if (residentFullKeys.contains(TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565))) {
                return true
            }
        }
        return false
    }

    /**
     * Update [budgetBytes] and immediately evict non-active resident GPU textures down to the new
     * budget without waiting for another texture upload. Must run on the owning render or GL thread.
     */
    fun applyBudgetBytes(newBudgetBytes: Long) {
        budgetBytes = newBudgetBytes.coerceAtLeast(0L)
        invalidateFrameActiveTextureIds()
        evictFor(0L)
    }

    /**
     * Enforce the current [budgetBytes] by immediately evicting non-active resident GPU textures.
     * Must run on the owning render or GL thread.
     */
    fun enforceBudget() {
        invalidateFrameActiveTextureIds()
        evictFor(0L)
    }

    internal fun hasAnyNonMediaResident(id: UUID): Boolean {
        for (variant in ASSET_KEY_VARIANTS) {
            if (textures.containsKey(TextureCacheKey(id, variant.colorSpace, variant.usage, variant.allowCompactRgb565))) {
                return true
            }
        }
        return false
    }

    private fun pruneCompletedHints(id: UUID) {
        val hints = queuedHints[id] ?: return
        if (hints.all { hintKey -> isResidentFull(id, hintKey.colorSpace, hintKey.usage, hintKey.allowCompactRgb565) }) {
            val _ = queuedHints.remove(id)
        }
    }

    internal fun evictFor(incomingBytes: Long, protectedMediaId: UUID? = null) = evictForImpl(incomingBytes, protectedMediaId)

    /**
     * Evict all resident GPU variants of [id] (across color spaces, usages, and RGB565 flags)
     * on the owning render or GL thread.
     */
    fun evictTexture(id: UUID): Boolean = evictTextureImpl(id)

    /**
     * Evict all resident GPU allocations belonging to synthetic Local Texture UUIDs
     * (called on disconnect, region change, or explicit local texture reset).
     */
    fun evictLocalTextures(): Int = evictLocalTexturesImpl()

    fun flushCachedTextures() = flushCachedTexturesImpl()

    fun destroy() {
        teardownImpl(destroyBackendResources = true)
    }

    /**
     * Detaches the [TextureFetcher] completion listener and clears CPU-side queues and tracking
     * maps after a graphics context loss, without invoking backend GPU deletion callbacks.
     */
    fun resetAfterContextLoss() {
        teardownImpl(destroyBackendResources = false)
    }

    companion object {
        const val DEFAULT_MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val DEFAULT_MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
        internal const val ACTIVE_TEXTURE_IDS_CACHE_MAX_AGE_MS = 500L

        /**
         * Validate that [frame]'s dirty rectangle fits inside a GPU media texture of dimensions
         * [textureWidth] x [textureHeight] (which may be clamped to hardware or tier limits) and
         * that [frame.rgba] contains at least `dirtyWidth * dirtyHeight * 4` bytes.
         */
        internal fun mediaSubRectFitsTexture(
            textureWidth: Int,
            textureHeight: Int,
            frame: MediaFrame,
        ): Boolean = textureWidth > 0 &&
            textureHeight > 0 &&
            frame.dirtyX >= 0 &&
            frame.dirtyY >= 0 &&
            frame.dirtyWidth > 0 &&
            frame.dirtyHeight > 0 &&
            frame.dirtyX.toLong() + frame.dirtyWidth.toLong() <= textureWidth.toLong() &&
            frame.dirtyY.toLong() + frame.dirtyHeight.toLong() <= textureHeight.toLong() &&
            frame.rgba.size.toLong() >= frame.dirtyWidth.toLong() * frame.dirtyHeight.toLong() * 4L

        private val MEDIA_COLOR_SPACES_SRGB_AND_LINEAR = listOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR)
        private val MEDIA_COLOR_SPACES_SRGB_ONLY = listOf(TextureColorSpace.SRGB)
        private val MEDIA_COLOR_SPACES_LINEAR_ONLY = listOf(TextureColorSpace.LINEAR)

        private data class AssetKeyVariant(
            val colorSpace: TextureColorSpace,
            val usage: TextureUsage,
            val allowCompactRgb565: Boolean,
        )

        private val ASSET_KEY_VARIANTS = listOf(
            AssetKeyVariant(TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR_ALPHA_MASK, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.SRGB, TextureUsage.SRGB_COLOR_ALPHA_MASK, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LINEAR_DATA, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LUMINANCE_BUMP_BRIGHTNESS, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LUMINANCE_BUMP_DARKNESS, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.LUMINANCE_BUMP_DARKNESS, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.SRGB_COLOR, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.SRGB_COLOR, allowCompactRgb565 = true),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.SRGB_COLOR_ALPHA_MASK, allowCompactRgb565 = false),
            AssetKeyVariant(TextureColorSpace.LINEAR, TextureUsage.SRGB_COLOR_ALPHA_MASK, allowCompactRgb565 = true),
        )
    }
}
