package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/**
 * Per-face media (MoaP), producer side (design §6, Phase 5): after an
 * object batch lands, fetch the ObjectMedia cap for every object whose
 * media version is newer than the last one fetched. The viewer pulls the
 * cap — the simulator never pushes media data — and the version string in
 * the ObjectUpdate is the only trigger. Bounded per batch so a region
 * full of media prims cannot spike the cap; the next batch picks up the
 * rest. A failed fetch cools down for [MEDIA_FETCH_COOLDOWN_MS].
 */
internal fun ViewerSession.checkObjectMedia(killed: Set<UUID> = emptySet()) {
    if (killed.isNotEmpty()) {
        pruneKilledMediaImpls(killed)
    }
    val cap = _capabilities.value["ObjectMedia"] ?: return
    val dirty = scene.drainDirtyMediaObjects()
    if (dirty.isEmpty()) return
    var launched = 0
    for (obj in dirty) {
        if (launched >= MAX_MEDIA_FETCHES_PER_SYNC) {
            scene.requeueDirtyMedia(obj.localId)
            continue
        }
        val fullId = obj.fullId ?: continue
        val version = ObjectMedia.parseMediaVersion(obj.mediaVersion) ?: continue
        if (!ObjectMedia.isNewerVersion(version, lastFetchedMediaVersion[fullId])) continue
        if (monotonicClock() < (mediaFetchCooldownUntil[fullId] ?: 0L)) {
            scene.requeueDirtyMedia(obj.localId)
            continue
        }
        var insertedJob: Job? = null
        mediaFetchJobs.compute(fullId) { _, existing ->
            if (existing != null && !existing.isCompleted) {
                existing
            } else {
                scope.launch(start = CoroutineStart.LAZY) { fetchObjectMedia(cap, obj) }.also { insertedJob = it }
            }
        }
        val job = insertedJob
        if (job == null) {
            scene.requeueDirtyMedia(obj.localId)
            continue
        }
        launched++
        val _ = job.start()
    }
}

/** One ObjectMedia cap fetch: POST `{verb: "GET", object_id, media_version}`, apply the per-face entries. */
private suspend fun ViewerSession.fetchObjectMedia(capUrl: String, obj: SimObject) {
    val versionRaw = obj.mediaVersion ?: return
    val fullId = obj.fullId ?: return
    val currentJob = currentCoroutineContext()[Job]
    try {
        val r = http.post(
            capUrl,
            Llsd.toXml(ObjectMedia.requestPayload(fullId, versionRaw)).toByteArray(),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!r.ok) throw java.io.IOException("ObjectMedia cap answered HTTP ${r.status}")
        val root = Llsd.parseXml(r.body).asLlsdMap() ?: return
        val (entries, version) = ObjectMedia.parseResponse(root)
        val fetched = version ?: ObjectMedia.parseMediaVersion(versionRaw) ?: return
        var accepted = false
        lastFetchedMediaVersion.compute(fullId) { _, last ->
            if (ObjectMedia.isNewerVersion(fetched, last)) {
                accepted = true
                fetched
            } else {
                last
            }
        }
        if (!accepted) return
        scene.applyObjectMedia(fullId, entries, versionRaw)
        startObjectMedia(fullId, entries)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        mediaFetchCooldownUntil[fullId] = monotonicClock() + MEDIA_FETCH_COOLDOWN_MS
    } finally {
        if (currentJob != null) {
            mediaFetchJobs.remove(fullId, currentJob)
        }
    }
}

internal fun ViewerSession.clearMediaFrameQueue() {
    val cleared = synchronized(mediaFrameQueueLock) {
        if (mediaFrameQueue.isEmpty()) {
            mediaFrameQueueBytes = 0L
            emptyList()
        } else {
            val out = ArrayList<MediaFrameEvent>(mediaFrameQueue.size)
            while (mediaFrameQueue.isNotEmpty()) {
                val _ = out.add(mediaFrameQueue.removeFirst())
            }
            mediaFrameQueueBytes = 0L
            out
        }
    }
    for (event in cleared) {
        event.frame.release()
    }
    val clearedParcelVideo = synchronized(parcelVideoFrameQueueLock) {
        if (parcelVideoFrameQueue.isEmpty()) {
            parcelVideoFrameQueueBytes = 0L
            emptyList()
        } else {
            val out = ArrayList<ObjectMediaPlayback.ParcelVideoFrameEvent>(parcelVideoFrameQueue.size)
            while (parcelVideoFrameQueue.isNotEmpty()) {
                val queued = parcelVideoFrameQueue.removeFirst()
                val _ = pendingParcelVideoEvictions.add(queued.mediaId)
                val _ = out.add(queued)
            }
            parcelVideoFrameQueueBytes = 0L
            out
        }
    }
    for (event in clearedParcelVideo) {
        event.frame.release()
    }
}

/**
 * Hand a decoded frame to the render thread (design §6, Phase 5): the
 * decoder calls this on any thread; the world drains the queue once per
 * frame and uploads the dirty rect into the media texture. Returns false
 * (frame dropped) when there is no impl for the face, the frame is
 * invalid, the frame alone exceeds the tier RGBA byte budget, or the impl
 * is not loading or playing.
 */
internal fun ViewerSession.submitMediaFrameImpl(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean {
    if (!frame.isValid) {
        frame.release()
        return false
    }
    val frameBytes = frame.rgba.size.toLong()
    if (frameBytes > effectiveMaxMediaFrameQueueBytes) {
        frame.release()
        return false
    }
    val key = objectId to faceIndex
    var accepted = false
    var changed = false
    val _ = mediaImpls.computeIfPresent(key) { _, impl ->
        if (impl.state == ObjectMediaPlayback.MediaPlaybackState.LOADING ||
            impl.state == ObjectMediaPlayback.MediaPlaybackState.PLAYING
        ) {
            accepted = true
            val next = ObjectMediaPlayback.onFrameArrived(impl)
            if (next != impl) changed = true
            next
        } else {
            impl
        }
    }
    if (changed) bumpMediaImplRevision()
    if (!accepted) {
        frame.release()
        return false
    }
    var droppedFrames: MutableList<MediaFrameEvent>? = null
    var rejectedForBudget = false
    synchronized(mediaFrameQueueLock) {
        val currentBudget = effectiveMaxMediaFrameQueueBytes
        if (frameBytes > currentBudget) {
            rejectedForBudget = true
        } else {
            while (mediaFrameQueue.size >= MAX_MEDIA_FRAMES_QUEUED ||
                (mediaFrameQueue.isNotEmpty() && mediaFrameQueueBytes + frameBytes > currentBudget)
            ) {
                val dropped = mediaFrameQueue.removeFirst()
                mediaFrameQueueBytes = (mediaFrameQueueBytes - dropped.frame.rgba.size.toLong()).coerceAtLeast(0L)
                val _ = (droppedFrames ?: ArrayList<MediaFrameEvent>().also { droppedFrames = it }).add(dropped)
            }
            mediaFrameQueue.addLast(MediaFrameEvent(objectId, faceIndex, frame))
            mediaFrameQueueBytes += frameBytes
        }
    }
    if (rejectedForBudget) {
        frame.release()
        return false
    }
    droppedFrames?.forEach { it.frame.release() }
    return true
}

/** Drain the queued media frames (render thread, once per frame). */
internal fun ViewerSession.drainMediaFramesImpl(): List<MediaFrameEvent> = run {
    synchronized(mediaFrameQueueLock) {
        if (mediaFrameQueue.isEmpty()) return emptyList()
        val out = ArrayList<MediaFrameEvent>(mediaFrameQueue.size)
        while (mediaFrameQueue.isNotEmpty()) {
            val _ = out.add(mediaFrameQueue.removeFirst())
        }
        mediaFrameQueueBytes = 0L
        out
    }
}

/** The world reports a media texture (re)created, so the impl stops asking for one. */
internal fun ViewerSession.markMediaTextureCreatedImpl(objectId: UUID, faceIndex: Int) {
    val key = objectId to faceIndex
    if (mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.onTextureCreated(impl) } != null) {
        bumpMediaImplRevision()
    }
}

internal fun ViewerSession.seekObjectMediaImpl(objectId: UUID, faceIndex: Int, time: Float) {
    val key = objectId to faceIndex
    if (mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.seek(impl, time) } != null) {
        bumpMediaImplRevision()
    }
}

/**
 * Focus a single object media face (`(objectId, faceIndex)`), clearing focus on any other
 * previously focused impl in [mediaImpls]. If a [MediaEntry] exists on the object without a
 * [MediaImplState] yet, creates and focuses the impl. When the focused impl is `IDLE` or
 * `STOPPED` and has a non-blank effective URL, starts loading it locally without posting to
 * `ObjectMediaNavigate`.
 */
internal fun ViewerSession.focusObjectMediaImpl(objectId: UUID, faceIndex: Int) {
    val targetKey = objectId to faceIndex
    for (key in mediaImpls.keys) {
        if (key != targetKey) {
            val _ = mediaImpls.computeIfPresent(key) { _, impl ->
                if (impl.focused) ObjectMediaPlayback.unfocus(impl) else impl
            }
        }
    }
    val _ = mediaImpls.compute(targetKey) { _, previous ->
        val obj = scene.findByFullId(objectId)
        val entry = obj?.mediaEntries?.getOrNull(faceIndex)
        if (previous != null) {
            ObjectMediaPlayback.focusAndLoad(previous, entry)
        } else {
            if (obj == null || entry == null) return@compute null
            val mediaTextureId = obj.mediaTextureIds.getOrNull(faceIndex)
                ?.takeIf { it != FaceAppearance.NULL_ID }
                ?: UUID.randomUUID()
            val maxMediaDim = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
            ObjectMediaPlayback.focusAndLoad(
                ObjectMediaPlayback.newImpl(
                    objectId = objectId,
                    faceIndex = faceIndex,
                    mediaTextureId = mediaTextureId,
                    entry = entry,
                    maxTextureDimension = maxMediaDim,
                ),
                entry,
            )
        }
    }
    bumpMediaImplRevision()
}

internal fun ViewerSession.observeObjectMediaStateImpl(
    objectId: UUID,
    faceIndex: Int,
    fallbackObj: SimObject? = null,
    assumeWornHudOwner: Boolean = false,
): Flow<ObservedObjectMediaState> = combine(
    scene.observeObjectMedia(objectId),
    mediaState.mediaImplRevision.map { mediaImpls[objectId to faceIndex] }.distinctUntilChanged(),
    objectProperties.map { it[objectId] }.distinctUntilChanged(),
    groups,
) { liveObj, impl, propsByFullId, _ ->
    val effectiveObj = liveObj ?: fallbackObj
    val props = propsByFullId ?: effectiveObj?.let { objectPropertiesFor(it.localId, objectId) }
    val (isOwner, isGroupMember) = if (effectiveObj != null) {
        mediaActorRelationForImpl(
            obj = effectiveObj,
            fullId = objectId,
            assumeWornHudOwner = assumeWornHudOwner,
        )
    } else {
        assumeWornHudOwner to false
    }
    ObservedObjectMediaState(
        obj = liveObj,
        impl = impl,
        properties = props,
        isOwner = isOwner,
        isGroupMember = isGroupMember,
    )
}.distinctUntilChanged()

/**
 * Resolve `(isOwner, isGroupMember)` for [obj] relative to the local resident.
 *
 * When [assumeWornHudOwner] is true (worn HUD attachments), treats the local wearer as owner
 * unless cached [ObjectPropertiesInfo] or [SimObject.ownerId] explicitly reports another owner.
 */
internal fun ViewerSession.mediaActorRelationForImpl(
    obj: SimObject,
    fullId: UUID? = obj.fullId,
    assumeWornHudOwner: Boolean = false,
): Pair<Boolean, Boolean> {
    val props = objectPropertiesFor(obj.localId, fullId) ?: fullId?.let { _objectProperties.value[it] }
    val selfId = this.selfId
    val ownerId = (props?.ownerId ?: obj.ownerId)?.takeIf { it != ObjectMedia.NULL_ID }
    val isOwner = when {
        ownerId != null -> selfId != null && selfId == ownerId
        assumeWornHudOwner -> true
        else -> false
    }
    val groupId = props?.groupId?.takeIf { it != ObjectMedia.NULL_ID }
    val isGroupMember = groupId != null && _groups.value.any { it.id == groupId }
    return isOwner to isGroupMember
}

/** Clear first-click focus on all active object media impls. */
internal fun ViewerSession.clearObjectMediaFocusImpl() {
    var changed = false
    for (key in mediaImpls.keys) {
        val _ = mediaImpls.computeIfPresent(key) { _, impl ->
            if (impl.focused) {
                changed = true
                ObjectMediaPlayback.unfocus(impl)
            } else {
                impl
            }
        }
    }
    if (changed) bumpMediaImplRevision()
}

internal fun ViewerSession.updateMediaImpl(objectId: UUID, faceIndex: Int, f: (MediaImplState) -> MediaImplState) {
    val key = objectId to faceIndex
    if (mediaImpls.computeIfPresent(key) { _, impl -> f(impl) } != null) {
        bumpMediaImplRevision()
    }
}

/**
 * Navigate one media face to [url] (design §6, Phase 5): the impl loads
 * the URL; the plugin is resolved from [contentType] when the HEAD probe
 * has already run (null while undiscovered). The ObjectMediaNavigate cap
 * is NOT posted here — it is posted when the plugin reports a location
 * change ([onMediaLocationChanged]), which is when the viewer posts it.
 */
internal fun ViewerSession.navigateObjectMediaImpl(objectId: UUID, faceIndex: Int, url: String, contentType: String? = null) {
    val key = objectId to faceIndex
    val plugin = ObjectMediaPlayback.resolvePlugin(url, contentType)
    if (mediaImpls.computeIfPresent(key) { _, impl -> ObjectMediaPlayback.navigateTo(impl, url, plugin) } != null) {
        bumpMediaImplRevision()
    }
}

/**
 * The plugin reports the media navigated to [newUrl] (design §6, Phase 5;
 * the viewer's `mediaNavigated`, llvovolume.cpp:2835): a blocked navigation
 * (whitelist or perms) bounces back — the result carries the URL to
 * navigate back to, or Failed when there is nothing to bounce to. An
 * allowed navigation posts to the ObjectMediaNavigate cap; the server is
 * expected to reply with the (possibly changed) entry, applied via the
 * normal ObjectMedia path. [isOwner]/[isGroupMember] describe the viewer
 * user's relation to the object; the picking UI supplies them (SimObject
 * carries no owner id yet).
 */
internal fun ViewerSession.onMediaLocationChangedImpl(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult {
    val key = objectId to faceIndex
    val entry = scene.findByFullId(objectId)?.mediaEntries?.getOrNull(faceIndex) ?: return MediaNavigateResult.Failed
    val allowed = ObjectMediaPlayback.isNavigationAllowed(entry, newUrl, isOwner, isGroupMember)
    var result: MediaNavigateResult = MediaNavigateResult.Failed
    if (mediaImpls.computeIfPresent(key) { _, impl ->
            if (!allowed) {
                val (next, back) = ObjectMediaPlayback.bounceBack(impl)
                result = if (back == null) MediaNavigateResult.Failed else MediaNavigateResult.BounceBack(back)
                next
            } else {
                result = MediaNavigateResult.Allowed
                impl.copy(currentUrl = newUrl)
            }
        } != null
    ) {
        bumpMediaImplRevision()
    }
    if (result == MediaNavigateResult.Allowed) {
        val cap = _capabilities.value["ObjectMediaNavigate"]
        if (cap != null) {
            var jobToStart: Job? = null
            val _ = mediaNavigateJobs.compute(objectId) { _, previous ->
                scope.launch(start = CoroutineStart.LAZY) {
                    val currentJob = currentCoroutineContext()[Job]
                    try {
                        previous?.join()
                        postMediaNavigate(cap, objectId, faceIndex, newUrl)
                    } finally {
                        if (currentJob != null) {
                            val _ = mediaNavigateJobs.remove(objectId, currentJob)
                        }
                    }
                }.also { jobToStart = it }
            }
            val _ = jobToStart?.start()
        }
    }
    return result
}

/** One ObjectMediaNavigate cap POST, applying the returned entry like a fetch. */
private suspend fun ViewerSession.postMediaNavigate(capUrl: String, objectId: UUID, faceIndex: Int, newUrl: String) {
    try {
        val r = http.post(
            capUrl,
            Llsd.toXml(ObjectMediaPlayback.navigatePayload(objectId, faceIndex, newUrl)).toByteArray(),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!r.ok) return
        val root = Llsd.parseXml(r.body).asLlsdMap() ?: return
        val (entries, version) = ObjectMedia.parseResponse(root)
        val obj = scene.findByFullId(objectId) ?: return
        val versionRaw = (root["media_version"] as? String)?.takeIf { it.isNotBlank() } ?: obj.mediaVersion ?: return
        val fetched = version ?: ObjectMedia.parseMediaVersion(versionRaw) ?: return
        var accepted = false
        lastFetchedMediaVersion.compute(objectId) { _, last ->
            if (ObjectMedia.isNewerVersion(fetched, last)) {
                accepted = true
                fetched
            } else {
                last
            }
        }
        if (!accepted) return
        if (entries.isNotEmpty()) {
            scene.applyObjectMedia(objectId, entries, versionRaw)
            startObjectMedia(objectId, entries)
        } else {
            val preservedEntries = obj.mediaEntries.mapIndexed { idx, entry ->
                if (idx == faceIndex && entry != null) entry.copy(currentUrl = newUrl) else entry
            }
            scene.applyObjectMedia(objectId, preservedEntries, versionRaw)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) { /* a failed navigate keeps the current entry */ }
}

/**
 * Start the impls for one object's freshly applied entries (design §6,
 * Phase 5; the viewer's `updateMediaImpl` sync): faces with media get or
 * keep an impl and navigate when the arrival rule says so; faces whose
 * entry went empty lose their impl. Impls for objects that left the
 * region are pruned.
 */
internal fun ViewerSession.startObjectMedia(fullId: UUID, entries: List<MediaEntry?>) {
    val obj = scene.findByFullId(fullId) ?: return
    val autoPlay = parcelMediaAutoPlayEnabled()
    val tentative = tentativeAutoPlay()
    val maxMediaDim = RenderTierPolicy.forTier(deviceTier).maxMediaTextureDimension
    entries.forEachIndexed { faceIndex, entry ->
        val key = fullId to faceIndex
        if (entry == null) {
            mediaImpls.remove(key)
            return@forEachIndexed
        }
        val mediaTextureId = obj.mediaTextureIds.getOrNull(faceIndex) ?: return@forEachIndexed
        val _ = mediaImpls.compute(key) { _, previous ->
            val base = previous ?: ObjectMediaPlayback.newImpl(
                objectId = fullId,
                faceIndex = faceIndex,
                mediaTextureId = mediaTextureId,
                entry = entry,
                maxTextureDimension = maxMediaDim,
            )
            ObjectMediaPlayback.onEntryArrived(
                state = base,
                entry = entry,
                wasLoaded = previous != null,
                updateFromSelf = false,
                parcelMediaAutoPlayEnabled = autoPlay,
                tentativeAutoPlay = tentative,
                maxTextureDimension = maxMediaDim,
            )
        }
    }
    pruneMediaImpls()
    bumpMediaImplRevision()
}

/**
 * Author or remove Shared Media (MoaP) on [faceIndices] of [localId] via the
 * `ObjectMedia` `UPDATE` capability.
 *
 * Preserves untouched faces on the same object, updates `FaceAppearance.hasMedia`
 * (`TEM_MEDIA_MASK`) via [updateObjectTextureEntry] (rolling back on HTTP failure),
 * POSTs `{verb: "UPDATE", object_id, object_media_data}` as LLSD XML, and applies the
 * simulator response to [SceneStore.applyObjectMedia] and [startObjectMedia].
 */
internal suspend fun ViewerSession.updateObjectMediaImpl(
    localId: Long,
    faceIndices: List<Int>,
    entry: MediaEntry?,
): Result<List<MediaEntry?>> {
    if (faceIndices.isEmpty() || faceIndices.any { it < 0 }) {
        return Result.failure(IllegalArgumentException("Invalid target face indices"))
    }
    return updateObjectMediaImpl(
        localId = localId,
        faceEntries = faceIndices.associateWith { entry },
    )
}

/**
 * Author and/or remove Shared Media (MoaP) across multiple faces of [localId] in a single
 * `TextureEntry` update and a single `ObjectMedia` `UPDATE` POST.
 *
 * Each key in [faceEntries] is a non-negative face index; a non-null value sets/updates that
 * face's [MediaEntry] and `hasMedia = true`, while a `null` value clears that face's media and
 * sets `hasMedia = false`. Untouched faces on the same object are preserved. If the HTTP POST
 * fails or the coroutine is cancelled, the previous [TextureEntry] is rolled back atomically.
 */
internal suspend fun ViewerSession.updateObjectMediaImpl(
    localId: Long,
    faceEntries: Map<Int, MediaEntry?>,
): Result<List<MediaEntry?>> {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        return Result.failure(IllegalStateException("Not connected"))
    }
    val capUrl = _capabilities.value["ObjectMedia"]?.takeIf { it.isNotBlank() }
        ?: return Result.failure(IllegalStateException("ObjectMedia capability unavailable"))
    val obj = scene.get(localId)
        ?: return Result.failure(IllegalArgumentException("Object $localId not found in scene"))
    val fullId = obj.fullId
        ?: return Result.failure(IllegalStateException("Object UUID unavailable"))
    if (faceEntries.isEmpty() || faceEntries.keys.any { it < 0 }) {
        return Result.failure(IllegalArgumentException("Invalid target face indices"))
    }
    for (entry in faceEntries.values) {
        if (entry != null && !ObjectMediaPlayback.isValidEntrySize(entry.widthPx, entry.heightPx)) {
            return Result.failure(
                IllegalArgumentException(
                    "Media size ${entry.widthPx}x${entry.heightPx} exceeds 0..${ObjectMediaPlayback.MAX_TEXTURE_SIZE}",
                ),
            )
        }
    }
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId, objectId = fullId)) {
        return Result.failure(IllegalStateException("Editing objects is blocked by RLVa restrictions."))
    }

    val resolvedFaces = obj.resolvedFaceCount().coerceAtLeast(1)
    val totalFaces = maxOf(resolvedFaces, obj.mediaEntries.size, faceEntries.keys.max() + 1)
    val updatedEntries = List(totalFaces) { idx ->
        if (idx in faceEntries) faceEntries[idx] else obj.mediaEntries.getOrNull(idx)
    }

    val previousTe = obj.textures ?: TextureEntry(
        FaceAppearance(Llsd.NIL_UUID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
        emptyMap(),
    )
    val targetingAllFaces = faceEntries.size >= resolvedFaces && (0 until resolvedFaces).all { it in faceEntries }
    val allSameHasMedia = targetingAllFaces && faceEntries.values.map { it != null }.distinct().size == 1
    var updatedTe = if (allSameHasMedia) {
        val uniformHasMedia = faceEntries.values.first() != null
        previousTe.copyWithDefault(previousTe.default.copy(hasMedia = uniformHasMedia))
    } else {
        previousTe
    }
    for ((idx, entry) in faceEntries) {
        val currentFace = updatedTe.face(idx)
        updatedTe = updatedTe.withFace(idx, currentFace.copy(hasMedia = entry != null))
    }

    try {
        updateObjectTextureEntry(localId, updatedTe)
        val response = http.post(
            capUrl,
            Llsd.toXml(ObjectMedia.updatePayload(fullId, updatedEntries)).toByteArray(),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!response.ok) {
            throw java.io.IOException("ObjectMedia UPDATE answered HTTP ${response.status}")
        }
        val parsedBody = runCatching { Llsd.parseXml(response.body) }.getOrNull()
        val responseMap = parsedBody.asLlsdMap()
        val finalEntries: List<MediaEntry?>
        val finalVersionRaw: String
        val parsedVersion: app.linkpoint.core.scene.MediaVersion?
        if (responseMap != null) {
            val (respEntries, respVersion) = ObjectMedia.parseResponse(responseMap)
            finalEntries = if (respEntries.isNotEmpty()) respEntries else updatedEntries
            finalVersionRaw = (responseMap["media_version"] as? String) ?: obj.mediaVersion.orEmpty()
            parsedVersion = respVersion ?: ObjectMedia.parseMediaVersion(finalVersionRaw)
        } else if (parsedBody is String) {
            finalEntries = updatedEntries
            finalVersionRaw = parsedBody
            parsedVersion = ObjectMedia.parseMediaVersion(parsedBody)
        } else {
            finalEntries = updatedEntries
            finalVersionRaw = obj.mediaVersion.orEmpty()
            parsedVersion = ObjectMedia.parseMediaVersion(finalVersionRaw)
        }
        if (parsedVersion != null) {
            val _ = lastFetchedMediaVersion.compute(fullId) { _, last ->
                if (ObjectMedia.isNewerVersion(parsedVersion, last)) parsedVersion else last
            }
        }
        scene.applyObjectMedia(fullId, finalEntries, finalVersionRaw)
        startObjectMedia(fullId, finalEntries)
        return Result.success(finalEntries)
    } catch (e: CancellationException) {
        if (_state.value == ConnectionState.CONNECTED && circuit != null) {
            val _ = runCatching { updateObjectTextureEntry(localId, previousTe) }
        }
        throw e
    } catch (e: Exception) {
        if (_state.value == ConnectionState.CONNECTED && circuit != null) {
            val _ = runCatching { updateObjectTextureEntry(localId, previousTe) }
        }
        return Result.failure(e)
    }
}

/** Drop impls for objects that left the region (the viewer's cleanUpMediaImpls). */
private fun ViewerSession.pruneMediaImpls() {
    if (mediaImpls.isEmpty()) return
    if (mediaImpls.keys.removeAll { (id, _) -> scene.findByFullId(id) == null }) {
        bumpMediaImplRevision()
    }
}

/** Drop impls for specific killed objects in O(k) without scanning the scene. */
private fun ViewerSession.pruneKilledMediaImpls(killed: Set<UUID>) {
    if (mediaImpls.isEmpty() || killed.isEmpty()) return
    if (mediaImpls.keys.removeAll { (id, _) -> id in killed }) {
        bumpMediaImplRevision()
    }
}
