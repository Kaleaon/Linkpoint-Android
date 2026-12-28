package app.linkpoint.core.diagnostics

import java.util.UUID

/** Lifecycle state of a texture entry shown in the live Texture Console. */
enum class TextureConsoleStreamState {
    QUEUED,
    STREAMING,
    POOLED_PREVIEW,
    POOLED_FULL,
    FAILED,
}

/** Sort criteria for rows in the live Texture Console. */
enum class TextureConsoleSortOrder {
    VRAM,
    STATE,
    DIMENSION,
    PRIORITY,
    DISTANCE,
}

/** State filter chips in the live Texture Console. */
enum class TextureConsoleFilter {
    ALL,
    STREAMING,
    PREVIEW,
    FULL,
    FAILED,
}

/**
 * Immutable per-texture diagnostic entry surfaced by the live Texture Console.
 *
 * Captures resident GPU bytes, current decoded dimensions, target max dimension,
 * streaming lifecycle state, priority tier, camera distance, and preview-mip status.
 */
data class TextureConsoleEntry(
    val id: UUID,
    val width: Int = 0,
    val height: Int = 0,
    val targetMaxDimension: Int = 0,
    val streamState: TextureConsoleStreamState = TextureConsoleStreamState.POOLED_FULL,
    val priorityTier: Int = UNKNOWN_PRIORITY_TIER,
    val distanceMeters: Float? = null,
    val isPreviewMip: Boolean = false,
    val residentGpuBytes: Long = 0L,
) {
    /** Largest current resident/decoded dimension (px), or `0` when not yet uploaded. */
    val currentMaxDimension: Int get() = maxOf(width, height)

    /** Truncated 8-character hex prefix of [id] for compact table display. */
    val shortUuid: String get() = id.toString().substring(0, 8)

    companion object {
        const val TIER_SELF_AVATAR: Int = 0
        const val TIER_OTHER_AVATAR_OR_HUD: Int = 1
        const val TIER_WORLD_NEAR: Int = 2
        const val TIER_WORLD_DISTANT: Int = 3
        const val TIER_PREVIEW_MIP: Int = 4
        const val UNKNOWN_PRIORITY_TIER: Int = Int.MAX_VALUE
    }
}

/**
 * Bounded, immutable snapshot of resident and streaming textures for the live Texture Console.
 */
data class TextureConsoleSnapshot(
    val entries: List<TextureConsoleEntry> = emptyList(),
    val totalResidentCount: Int = 0,
    val totalTrackedCount: Int = 0,
    val totalResidentGpuBytes: Long = 0L,
    val truncated: Boolean = false,
) {
    companion object {
        /** Maximum entries returned per snapshot so collection never stalls rendering. */
        const val DEFAULT_MAX_ENTRIES: Int = 256

        val EMPTY: TextureConsoleSnapshot = TextureConsoleSnapshot()
    }
}

/**
 * Deterministic state-sort rank placing actionable states (failed, streaming, preview) ahead of
 * settled full textures when sorting by [TextureConsoleSortOrder.STATE].
 */
fun TextureConsoleStreamState.consoleSortRank(): Int = when (this) {
    TextureConsoleStreamState.FAILED -> 0
    TextureConsoleStreamState.STREAMING -> 1
    TextureConsoleStreamState.QUEUED -> 2
    TextureConsoleStreamState.POOLED_PREVIEW -> 3
    TextureConsoleStreamState.POOLED_FULL -> 4
}

/** Returns `true` when [entry] matches the selected [filter] chip. */
fun matchesTextureConsoleFilter(
    entry: TextureConsoleEntry,
    filter: TextureConsoleFilter,
): Boolean = when (filter) {
    TextureConsoleFilter.ALL -> true

    TextureConsoleFilter.STREAMING ->
        entry.streamState == TextureConsoleStreamState.STREAMING ||
            entry.streamState == TextureConsoleStreamState.QUEUED

    TextureConsoleFilter.PREVIEW ->
        entry.streamState == TextureConsoleStreamState.POOLED_PREVIEW || entry.isPreviewMip

    TextureConsoleFilter.FULL ->
        entry.streamState == TextureConsoleStreamState.POOLED_FULL && !entry.isPreviewMip

    TextureConsoleFilter.FAILED ->
        entry.streamState == TextureConsoleStreamState.FAILED
}

/**
 * Filter [entries] by [filter] and case-insensitive UUID prefix [uuidQuery], then sort
 * deterministically according to [sortOrder].
 */
fun filterAndSortTextureConsoleEntries(
    entries: List<TextureConsoleEntry>,
    filter: TextureConsoleFilter = TextureConsoleFilter.ALL,
    uuidQuery: String = "",
    sortOrder: TextureConsoleSortOrder = TextureConsoleSortOrder.VRAM,
): List<TextureConsoleEntry> {
    if (entries.isEmpty()) return emptyList()
    val trimmedQuery = uuidQuery.trim()
    val normalizedNoHyphens = trimmedQuery.replace("-", "")
    val filtered = entries.filter { entry ->
        if (!matchesTextureConsoleFilter(entry, filter)) return@filter false
        if (trimmedQuery.isEmpty()) return@filter true
        val fullUuid = entry.id.toString()
        fullUuid.startsWith(trimmedQuery, ignoreCase = true) ||
            (normalizedNoHyphens.isNotEmpty() && fullUuid.replace("-", "").startsWith(normalizedNoHyphens, ignoreCase = true))
    }
    val comparator: Comparator<TextureConsoleEntry> = when (sortOrder) {
        TextureConsoleSortOrder.VRAM ->
            compareByDescending<TextureConsoleEntry> { it.residentGpuBytes }
                .thenBy { it.streamState.consoleSortRank() }
                .thenBy { it.id.toString() }

        TextureConsoleSortOrder.STATE ->
            compareBy<TextureConsoleEntry> { it.streamState.consoleSortRank() }
                .thenByDescending { it.residentGpuBytes }
                .thenBy { it.id.toString() }

        TextureConsoleSortOrder.DIMENSION ->
            compareByDescending<TextureConsoleEntry> { maxOf(it.currentMaxDimension, it.targetMaxDimension) }
                .thenByDescending { it.currentMaxDimension }
                .thenByDescending { it.residentGpuBytes }
                .thenBy { it.id.toString() }

        TextureConsoleSortOrder.PRIORITY ->
            compareBy<TextureConsoleEntry> { it.priorityTier }
                .thenBy { it.distanceMeters ?: Float.POSITIVE_INFINITY }
                .thenByDescending { it.residentGpuBytes }
                .thenBy { it.id.toString() }

        TextureConsoleSortOrder.DISTANCE ->
            compareBy<TextureConsoleEntry> { it.distanceMeters ?: Float.POSITIVE_INFINITY }
                .thenBy { it.priorityTier }
                .thenByDescending { it.residentGpuBytes }
                .thenBy { it.id.toString() }
    }
    return filtered.sortedWith(comparator)
}
