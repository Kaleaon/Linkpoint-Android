package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.TextureConsoleEntry
import app.linkpoint.core.diagnostics.TextureConsoleSnapshot
import app.linkpoint.core.diagnostics.TextureConsoleStreamState
import app.linkpoint.core.diagnostics.consoleSortRank
import java.util.UUID
import kotlin.math.sqrt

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

    val allIds = LinkedHashSet<UUID>(residentSnapshots.size + tracksById.size)
    for (id in residentSnapshots.keys) {
        val _ = allIds.add(id)
    }
    for (id in tracksById.keys) {
        val _ = allIds.add(id)
    }

    var totalResidentGpuBytes = 0L
    val merged = ArrayList<TextureConsoleEntry>(allIds.size)
    for (id in allIds) {
        val resident = residentSnapshots[id]
        val track = tracksById[id]
        val residentBytes = resident?.residentGpuBytes ?: 0L
        totalResidentGpuBytes += residentBytes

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

        merged.add(
            TextureConsoleEntry(
                id = id,
                width = width,
                height = height,
                targetMaxDimension = targetMaxDimension,
                streamState = streamState,
                priorityTier = priorityTier,
                distanceMeters = distanceMeters,
                isPreviewMip = isPreviewMip,
                residentGpuBytes = residentBytes,
            ),
        )
    }

    val truncated = merged.size > safeLimit
    val bounded = if (truncated) {
        merged
            .sortedWith(
                compareByDescending<TextureConsoleEntry> { it.residentGpuBytes }
                    .thenBy { it.streamState.consoleSortRank() }
                    .thenBy { it.priorityTier }
                    .thenBy { it.id.toString() },
            )
            .take(safeLimit)
    } else {
        merged
    }

    return TextureConsoleSnapshot(
        entries = bounded,
        totalResidentCount = residentSnapshots.size,
        totalTrackedCount = merged.size,
        totalResidentGpuBytes = totalResidentGpuBytes,
        truncated = truncated,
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
