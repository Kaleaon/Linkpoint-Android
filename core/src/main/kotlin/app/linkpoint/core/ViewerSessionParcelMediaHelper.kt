package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Media settings from ParcelProperties: the basics live in ParcelData, description/size/type/loop in MediaData (or alongside, on some grids). */
internal fun ViewerSession.parcelMediaOf(d: Map<*, *>, extra: Map<*, *>?): ParcelMedia? {
    fun str(k: String) = (extra?.get(k) ?: d[k])?.toString().orEmpty()
    fun int(k: String) = ((extra?.get(k) ?: d[k]) as? Number)?.toInt() ?: 0
    fun boolOrNull(k: String): Boolean? = when (val v = extra?.get(k) ?: d[k]) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        else -> null
    }
    fun bool(k: String) = boolOrNull(k) ?: false
    val url = d["MediaURL"]?.toString().orEmpty()
    val id = (d["MediaID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
    val autoScale = boolOrNull("MediaAutoScale")
    val type = mediaType(str("MediaType"))
    val desc = str("MediaDesc")
    val width = int("MediaWidth")
    val height = int("MediaHeight")
    val loop = bool("MediaLoop")
    if (url.isBlank() && id == null && autoScale != false && type.isBlank() && desc.isBlank() && width == 0 && height == 0 && !loop) return null
    return ParcelMedia(url, id, autoScale ?: false, type, desc, width, height, loop)
}

internal fun ViewerSession.applyMediaCommand(c: Incoming.ParcelMediaCommand) {
    _mediaPlayback.update { cur ->
        when (c.command) {
            0L -> MediaPlayback(MediaState.STOPPED, 0f, cur.loop)

            // STOP
            1L -> cur.copy(state = MediaState.PAUSED)

            // PAUSE
            2L -> cur.copy(state = MediaState.PLAYING)

            // PLAY
            3L -> MediaPlayback(MediaState.PLAYING, cur.timeSeconds, true)

            // LOOP
            6L -> cur.copy(timeSeconds = c.time.coerceAtLeast(0f))

            // TIME: seek
            8L -> MediaPlayback()

            // UNLOAD
            13L -> cur.copy(loop = c.time != 0f)

            // LOOP_SET
            else -> cur // texture/url/agent/align/type/size/desc arrive as a ParcelMediaUpdate
        }
    }
    val activeMediaId = _parcelMedia.value?.mediaId
    if ((c.command == 0L || c.command == 8L) && activeMediaId != null) {
        requestParcelVideoEvictionImpl(activeMediaId)
    }
    if (c.command == 8L) _parcelMedia.value = null
}

/**
 * Queue a decoded parcel video frame keyed by [mediaId] (`ParcelMedia.mediaId`) for the render
 * thread to upload via `SharedTextureCacheCoordinator.updateMediaFrame`. Coalesces any older
 * queued frame for the same [mediaId] so slow render frames always upload the latest video frame
 * while preserving `clearFirst` across coalesced frames.
 */
internal fun ViewerSession.submitParcelVideoFrameImpl(
    mediaId: UUID,
    frame: MediaFrame,
    clearFirst: Boolean = false,
    backgroundColorArgb: Int = 0xFF000000.toInt(),
): Boolean {
    if (mediaId.mostSignificantBits == 0L && mediaId.leastSignificantBits == 0L) {
        frame.release()
        return false
    }
    if (!frame.isValid) {
        frame.release()
        return false
    }
    val frameBytes = frame.rgba.size.toLong()
    var droppedFrames: MutableList<ObjectMediaPlayback.ParcelVideoFrameEvent>? = null
    var rejectedForBudget = false
    synchronized(parcelVideoFrameQueueLock) {
        val currentBudget = effectiveMaxMediaFrameQueueBytes
        if (frameBytes > currentBudget) {
            rejectedForBudget = true
        } else {
            val _ = pendingParcelVideoEvictions.remove(mediaId)
            var effectiveClearFirst = clearFirst
            val iterator = parcelVideoFrameQueue.iterator()
            while (iterator.hasNext()) {
                val existing = iterator.next()
                if (existing.mediaId == mediaId) {
                    effectiveClearFirst = effectiveClearFirst || existing.clearFirst
                    parcelVideoFrameQueueBytes =
                        (parcelVideoFrameQueueBytes - existing.frame.rgba.size.toLong()).coerceAtLeast(0L)
                    iterator.remove()
                    val _ = (
                        droppedFrames ?: ArrayList<ObjectMediaPlayback.ParcelVideoFrameEvent>().also {
                            droppedFrames = it
                        }
                        ).add(existing)
                }
            }
            while (parcelVideoFrameQueue.size >= MAX_MEDIA_FRAMES_QUEUED ||
                (parcelVideoFrameQueue.isNotEmpty() && parcelVideoFrameQueueBytes + frameBytes > currentBudget)
            ) {
                val dropped = parcelVideoFrameQueue.removeFirst()
                parcelVideoFrameQueueBytes =
                    (parcelVideoFrameQueueBytes - dropped.frame.rgba.size.toLong()).coerceAtLeast(0L)
                val _ = (
                    droppedFrames ?: ArrayList<ObjectMediaPlayback.ParcelVideoFrameEvent>().also {
                        droppedFrames = it
                    }
                    ).add(dropped)
            }
            parcelVideoFrameQueue.addLast(
                ObjectMediaPlayback.ParcelVideoFrameEvent(
                    mediaId = mediaId,
                    frame = frame,
                    clearFirst = effectiveClearFirst,
                    backgroundColorArgb = backgroundColorArgb,
                ),
            )
            parcelVideoFrameQueueBytes += frameBytes
        }
    }
    if (rejectedForBudget) {
        frame.release()
        return false
    }
    droppedFrames?.forEach { it.frame.release() }
    return true
}

/** Drain queued parcel video frames on the render thread once per frame. */
internal fun ViewerSession.drainParcelVideoFramesImpl(): List<ObjectMediaPlayback.ParcelVideoFrameEvent> = run {
    synchronized(parcelVideoFrameQueueLock) {
        if (parcelVideoFrameQueue.isEmpty()) return emptyList()
        val out = ArrayList<ObjectMediaPlayback.ParcelVideoFrameEvent>(parcelVideoFrameQueue.size)
        while (parcelVideoFrameQueue.isNotEmpty()) {
            val _ = out.add(parcelVideoFrameQueue.removeFirst())
        }
        parcelVideoFrameQueueBytes = 0L
        out
    }
}

/**
 * Request eviction of the dynamic parcel video texture keyed by [mediaId] on the render thread
 * so matching prim faces fall back cleanly to their static asset texture.
 */
internal fun ViewerSession.requestParcelVideoEvictionImpl(mediaId: UUID) {
    if (mediaId.mostSignificantBits == 0L && mediaId.leastSignificantBits == 0L) return
    var droppedFrames: MutableList<ObjectMediaPlayback.ParcelVideoFrameEvent>? = null
    synchronized(parcelVideoFrameQueueLock) {
        val iterator = parcelVideoFrameQueue.iterator()
        while (iterator.hasNext()) {
            val existing = iterator.next()
            if (existing.mediaId == mediaId) {
                parcelVideoFrameQueueBytes =
                    (parcelVideoFrameQueueBytes - existing.frame.rgba.size.toLong()).coerceAtLeast(0L)
                iterator.remove()
                val _ = (
                    droppedFrames ?: ArrayList<ObjectMediaPlayback.ParcelVideoFrameEvent>().also {
                        droppedFrames = it
                    }
                    ).add(existing)
            }
        }
        val _ = pendingParcelVideoEvictions.add(mediaId)
    }
    droppedFrames?.forEach { it.frame.release() }
}

/** Drain pending parcel video texture evictions on the render thread once per frame. */
internal fun ViewerSession.drainParcelVideoEvictionsImpl(): Set<UUID> = run {
    synchronized(parcelVideoFrameQueueLock) {
        if (pendingParcelVideoEvictions.isEmpty()) return emptySet()
        val out = LinkedHashSet(pendingParcelVideoEvictions)
        pendingParcelVideoEvictions.clear()
        out
    }
}
