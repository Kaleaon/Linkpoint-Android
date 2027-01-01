package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.consoleSortRank
import java.util.PriorityQueue
import java.util.UUID
import kotlin.math.sqrt

/**
 * Ranks entries by resident GPU bytes descending, actionable stream state ascending,
 * priority tier ascending, and canonical lowercase hex UUID ascending without allocating
 * [UUID.toString] strings.
 */
private val CONSOLE_ENTRY_COMPARATOR = Comparator<TextureConsoleEntry> { a, b ->
    val bytesCmp = b.residentGpuBytes.compareTo(a.residentGpuBytes)
    if (bytesCmp != 0) return@Comparator bytesCmp

    val stateCmp = a.streamState.consoleSortRank().compareTo(b.streamState.consoleSortRank())
    if (stateCmp != 0) return@Comparator stateCmp

    val tierCmp = a.priorityTier.compareTo(b.priorityTier)
    if (tierCmp != 0) return@Comparator tierCmp

    val msbCmp = java.lang.Long.compareUnsigned(a.id.mostSignificantBits, b.id.mostSignificantBits)
    if (msbCmp != 0) return@Comparator msbCmp

    java.lang.Long.compareUnsigned(a.id.leastSignificantBits, b.id.leastSignificantBits)
}

/**
 * Merges lock-free snapshots from [SharedTextureCacheCoordinator] and [SharedTextureStreamer]
 * into a bounded [TextureConsoleSnapshot] without acquiring render-thread locks.
 *
 * When total textures exceed [maxEntries], entries are ranked by resident GPU bytes descending
 * and actionable stream state so the bounded snapshot always preserves the highest-impact
 * entries for VRAM and streaming diagnostics.
 */
fun buildTextureConsoleSnapshot(
    residentSnapshots: Map<UUID, ResidentTextureSnapshot>,
    streamTracks: List<TextureStreamTrackSnapshot>,
    maxEntries: Int = TextureConsoleSnapshot.DEFAULT_MAX_ENTRIES,
): TextureConsoleSnapshot {
    val safeLimit = maxEntries.coerceAtLeast(1)
    if (residentSnapshots.isEmpty() && streamTracks.isEmpty()) {
        return TextureConsoleSnapshot.EMPTY
    }

    val tracksById = HashMap<UUID, TextureStreamTrackSnapshot>(streamTracks.size)
    for (track in streamTracks) {
        tracksById[track.id] = track
    }

    val maxPossibleEntries = residentSnapshots.size.toLong() + tracksById.size.toLong()
    val mayTruncate = maxPossibleEntries > safeLimit.toLong()
    val collected = if (mayTruncate) null else ArrayList<TextureConsoleEntry>(maxPossibleEntries.toInt())
    val topK = if (mayTruncate) {
        PriorityQueue<TextureConsoleEntry>(
            minOf(safeLimit.toLong() + 1L, maxPossibleEntries).toInt(),
            CONSOLE_ENTRY_COMPARATOR.reversed(),
        )
    } else {
        null
    }

    var totalResidentGpuBytes = 0L
    var totalTrackedCount = 0

    fun recordEntry(entry: TextureConsoleEntry) {
        totalTrackedCount++
        if (topK != null) {
            if (topK.size < safeLimit) {
                val _ = topK.add(entry)
            } else {
                val worst = topK.peek()
                if (worst != null && CONSOLE_ENTRY_COMPARATOR.compare(entry, worst) < 0) {
                    val _ = topK.poll()
                    val _ = topK.add(entry)
                }
            }
        } else {
            val _ = collected!!.add(entry)
        }
    }

    for ((id, resident) in residentSnapshots) {
        totalResidentGpuBytes += resident.residentGpuBytes
        recordEntry(buildConsoleEntry(id = id, resident = resident, track = tracksById[id]))
    }
    for ((id, track) in tracksById) {
        if (id in residentSnapshots) continue
        recordEntry(buildConsoleEntry(id = id, resident = null, track = track))
    }

    val truncated = totalTrackedCount > safeLimit
    val bounded = if (topK != null) {
        ArrayList<TextureConsoleEntry>(topK.size).apply {
            val _ = addAll(topK)
            if (truncated) {
                sortWith(CONSOLE_ENTRY_COMPARATOR)
            }
        }
    } else {
        collected!!
    }

    return TextureConsoleSnapshot(
        entries = bounded,
        totalResidentCount = residentSnapshots.size,
        totalTrackedCount = totalTrackedCount,
        totalResidentGpuBytes = totalResidentGpuBytes,
        truncated = truncated,
    )
}

private fun buildConsoleEntry(
    id: UUID,
    resident: ResidentTextureSnapshot?,
    track: TextureStreamTrackSnapshot?,
): TextureConsoleEntry {
    val residentBytes = resident?.residentGpuBytes ?: 0L
    val isPreviewMip = resident?.isPreviewMip ?: (track?.isPreviewMip == true)
    val streamState = resolveConsoleStreamState(resident, track)
    val width = resident?.width ?: 0
    val height = resident?.height ?: 0
    val targetMaxDimension = maxOf(
        resident?.targetMaxDimension ?: 0,
        track?.targetMaxDimension ?: 0,
        maxOf(width, height),
    )
    val distanceMeters = track?.distanceSq?.takeIf { it.isFinite() && it >= 0f }?.let { sqrt(it) }
    val priorityTier = track?.priorityTier ?: TextureConsoleEntry.UNKNOWN_PRIORITY_TIER

    return TextureConsoleEntry(
        id = id,
        width = width,
        height = height,
        targetMaxDimension = targetMaxDimension,
        streamState = streamState,
        priorityTier = priorityTier,
        distanceMeters = distanceMeters,
        isPreviewMip = isPreviewMip,
        residentGpuBytes = residentBytes,
    )
}

private fun resolveConsoleStreamState(
    resident: ResidentTextureSnapshot?,
    track: TextureStreamTrackSnapshot?,
): TextureConsoleStreamState {
    if (track != null) {
        val mapped = track.status.toConsoleStreamState()
        if (resident != null && !resident.isPreviewMip && mapped == TextureConsoleStreamState.POOLED_PREVIEW) {
            return TextureConsoleStreamState.POOLED_FULL
        }
        return mapped
    }
    return if (resident?.isPreviewMip == true) {
        TextureConsoleStreamState.POOLED_PREVIEW
    } else {
        TextureConsoleStreamState.POOLED_FULL
    }
}

internal fun TextureStreamState.toConsoleStreamState(): TextureConsoleStreamState = when (this) {
    TextureStreamState.QUEUED -> TextureConsoleStreamState.QUEUED
    TextureStreamState.STREAMING -> TextureConsoleStreamState.STREAMING
    TextureStreamState.POOLED_PREVIEW -> TextureConsoleStreamState.POOLED_PREVIEW
    TextureStreamState.POOLED_FULL -> TextureConsoleStreamState.POOLED_FULL
    TextureStreamState.FAILED -> TextureConsoleStreamState.FAILED
}
