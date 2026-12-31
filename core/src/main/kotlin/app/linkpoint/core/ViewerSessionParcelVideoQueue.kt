package app.linkpoint.core

import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import java.util.UUID

/**
 * Queue a parcel video RGBA8 frame keyed by the parcel's `mediaId` texture UUID for the render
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
