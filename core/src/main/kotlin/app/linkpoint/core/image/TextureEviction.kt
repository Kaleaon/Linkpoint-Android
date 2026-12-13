package app.linkpoint.core.image

import java.util.UUID

/**
 * GPU texture memory eviction (design §6, session 231 — Phase 4, roadmap §10).
 *
 * The official viewer does NOT evict whole textures under pressure: it raises discard levels
 * (mip shedding via `LLImageGL::scaleDown()`, driven by virtual size / on-screen state /
 * `sDesiredDiscardBias`; `llviewertexture.cpp:3035`, `llviewertexturelist.cpp:901` at cf58687).
 * The trunk uploads each texture as one immutable Filament texture with its full RGBA8 mip
 * chain, so it has no re-upload-at-lower-discard path — whole-texture eviction under a byte
 * budget is the trunk's translation, an explicit deviation from the viewer mechanism.
 * Byte accounting is exact: a texture's GPU bytes are the sum of its mip-level byte sizes
 * (the trunk's `TextureData.levels` are RGBA8, so this IS the viewer's `getMipBytes` sum).
 *
 * Policy: on upload, if the projected total exceeds the budget, evict least-recently-used
 * textures first, oldest `lastUsedFrame` first, until under budget. A texture used this frame
 * is never evicted (it is on screen now). A single texture larger than the whole budget is
 * still admitted — the viewer likewise never refuses a texture, it only sheds mips — after
 * evicting everything else eligible. The viewer keeps last-used timestamps
 * (`LLImageGL::mLastBindTime`, `LLViewerTexture::mLastReferencedTimer`) but does NOT sort by
 * them for eviction; the trunk DOES use last-used order, because whole-texture eviction has
 * no virtual-size signal to sort by instead.
 */
object TextureEviction {
    /**
     * Trunk default budget, 256 MiB. NOT a viewer value: the viewer's autodetect formula is
     * `budget = max(1024, VRAM / 2)` MB with a 768 MB floor (`llviewertexture.cpp:483`), and
     * the trunk has no GPU VRAM detection to feed it. Recorded as tunable (a `Prefs` key),
     * not hard-wired as parity.
     */
    const val DEFAULT_BUDGET_BYTES: Long = 256L * 1024 * 1024

    /** One uploaded texture as the policy sees it. */
    class Entry(val id: UUID, val bytes: Long, val lastUsedFrame: Long)

    /** One uploaded texture keyed by an arbitrary cache key (e.g. UUID + color space). */
    class KeyedEntry<K : Any>(val key: K, val bytes: Long, val lastUsedFrame: Long)

    /**
     * Victims to evict, oldest-used first, so that admitting [incomingBytes] keeps the total
     * at or under [budgetBytes]. Entries in [usedThisFrame] are never returned. Returns an
     * empty list when the projected total is already within budget. When the incoming texture
     * alone exceeds the budget, every eligible entry is returned and the texture is still
     * admitted (see the object doc).
     */
    fun selectVictims(
        entries: List<Entry>,
        incomingBytes: Long,
        budgetBytes: Long,
        usedThisFrame: Set<UUID>,
    ): List<UUID> = selectVictimsKeyed(
        entries = entries.map { KeyedEntry(it.id, it.bytes, it.lastUsedFrame) },
        incomingBytes = incomingBytes,
        budgetBytes = budgetBytes,
        usedThisFrame = usedThisFrame,
    )

    /**
     * Generic keyed variant of [selectVictims] so caches keyed by `(UUID, colorSpace)` can
     * evict individual color-space variants independently without disturbing live sibling handles.
     */
    fun <K : Any> selectVictimsKeyed(
        entries: List<KeyedEntry<K>>,
        incomingBytes: Long,
        budgetBytes: Long,
        usedThisFrame: Set<K>,
    ): List<K> {
        var over = entries.sumOf { it.bytes } + incomingBytes - budgetBytes
        if (over <= 0) return emptyList()
        val victims = ArrayList<K>()
        // sortedBy is stable: equal lastUsedFrame keeps insertion order, so the choice is deterministic.
        for (e in entries.sortedBy { it.lastUsedFrame }) {
            if (over <= 0) break
            if (e.key in usedThisFrame) continue
            victims += e.key
            over -= e.bytes
        }
        return victims
    }

    /**
     * Exact GPU bytes of an uploaded texture: sum of its mip levels when provided on CPU
     * (including pre-generated compressed ASTC/ETC2 mip chains), or the computed full mipmap
     * pyramid down to 1x1 in [TextureData.pixelFormat] when generated on GPU.
     */
    fun gpuBytes(data: TextureData): Long {
        if (data.levels.size > 1 || (data.width <= 1 && data.height <= 1)) {
            var sum = 0L
            for (level in data.levels) sum += level.size.toLong()
            return sum
        }
        return gpuBytes(data.width, data.height, data.pixelFormat)
    }

    /**
     * Exact GPU bytes of an opaque texture uploaded in `RGB565` (2 bytes per pixel) across its
     * mipmap pyramid — half the GPU memory of `RGBA8`.
     */
    fun gpuBytesRgb565(data: TextureData): Long {
        if (data.levels.size > 1 || (data.width <= 1 && data.height <= 1)) {
            var sum = 0L
            for (level in data.levels) sum += (level.size.toLong() / 2L).coerceAtLeast(2L)
            return sum
        }
        return gpuBytesRgb565(data.width, data.height)
    }

    /** Exact GPU bytes of a full `RGB565` mipmap pyramid from [width] x [height] down to 1x1 (2 B/px). */
    fun gpuBytesRgb565(width: Int, height: Int): Long {
        var sum = 0L
        var w = width.coerceAtLeast(1)
        var h = height.coerceAtLeast(1)
        while (true) {
            sum += w.toLong() * h.toLong() * 2L
            if (w <= 1 && h <= 1) break
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return sum
    }

    /**
     * Exact GPU bytes of a full mipmap pyramid from [width] x [height] down to 1x1 in [format]:
     * - [TexturePixelFormat.RGBA8]: 4.0 B/px
     * - [TexturePixelFormat.ASTC_4X4]: 1.0 B/px (16 bytes per 4x4 block)
     * - [TexturePixelFormat.ETC2_EAC_RGBA8]: 1.0 B/px (16 bytes per 4x4 block)
     * - [TexturePixelFormat.ETC2_RGB8]: 0.5 B/px (8 bytes per 4x4 block)
     */
    fun gpuBytes(
        width: Int,
        height: Int,
        format: TexturePixelFormat = TexturePixelFormat.RGBA8,
    ): Long {
        var sum = 0L
        var w = width.coerceAtLeast(1)
        var h = height.coerceAtLeast(1)
        while (true) {
            sum += format.mipLevelBytes(w, h)
            if (w <= 1 && h <= 1) break
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        return sum
    }
}
