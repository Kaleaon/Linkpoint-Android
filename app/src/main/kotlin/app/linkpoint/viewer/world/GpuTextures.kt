package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** The uploaded texture plus its decoded width (the spot-projector pass needs the width for `PROJECTOR_LOD` = log2(width) — design §6, E-3 material pass, session 246; the fetcher releases decoded pixels after upload, so the width is remembered here). */
class GpuTexture(
    val texture: Texture,
    val hasAlpha: Boolean,
    val width: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
)

/**
 * Turns fetched, decoded textures into Filament textures (with their mip chains) on first use.
 *
 * GPU memory is bounded (design §6, session 231): every uploaded texture is accounted by its
 * exact mip-chain bytes ([TextureEviction.gpuBytes]) and, on upload, least-recently-used
 * textures not used this frame are evicted until the projected total is within
 * [TextureEviction.DEFAULT_BUDGET_BYTES]. Without this the map below grew without bound —
 * the android-kotlin stress run's unbounded GPU texture memory. A texture used this frame is
 * never evicted; a single texture larger than the whole budget is still admitted.
 *
 * Media textures (design §6, Phase 5 playback) live apart: their ids are viewer-local
 * (`LLMediaEntry::getMediaID`), never asset ids, so the fetcher can never resolve them —
 * before this registry a media face sat in "still downloading" forever. A media texture is
 * registered on the first frame, filled with the background colour (the viewer's
 * `updateMediaImage` clear), and updated dirty-rect by dirty-rect; it is pruned after
 * 30 s idle (the viewer's `MAX_INACTIVE_TIME`). Media textures are not LRU-evicted with
 * the asset textures — the impl registry bounds them instead — and they carry no mip
 * chain (levels = 1, like the viewer's per-update recreated texture).
 */
class GpuTextures(private val engine: Engine, private val fetcher: TextureFetcher) {
    private val textures = HashMap<UUID, GpuTexture>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
    )
    /** True when at least one already-decoded texture was deferred by the per-frame count/byte budget. */
    val uploadsDeferredThisFrame: Boolean
        get() = uploadBudget.deferredThisFrame
    /** Total decoded texture bytes uploaded on the current frame. */
    val bytesUploadedThisFrame: Long
        get() = uploadBudget.bytesUploadedThisFrame
    /** Configurable GPU texture VRAM cap in bytes (updated live from Settings -> VRAM Budget). */
    @Volatile var budgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES

    /**
     * Invoked immediately before [engine.destroyTexture] is called for a live texture (preview-mip
     * promotion, LRU eviction, or media texture replacement/pruning). Consumers MUST rebind any
     * `MaterialInstance` sampler currently referencing `oldTexture` to `replacement` (or a safe
     * placeholder texture) before this callback returns so Filament's `FMaterialInstance::commit()`
     * never encounters a destroyed texture handle.
     */
    var onBeforeDestroyTexture: ((textureId: UUID, oldTexture: Texture, replacement: Texture?) -> Unit)? = null

    /** Media textures, by viewer-local media id (design §6, Phase 5 playback). */
    private val mediaTextures = HashMap<UUID, GpuTexture>()
    private val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    private val mediaBytes = HashMap<UUID, Long>()
    private val mediaLastUsed = HashMap<UUID, Long>()
    private var mediaBytesUsed = 0L

    /** Uploaded textures currently held, for diagnostics ([WorldStats] does not carry this yet). */
    val textureCount: Int get() = textures.size
    /** Exact GPU bytes currently held (sum of the uploaded mip chains). */
    val textureBytesUsed: Long get() = bytesUsed
    /** Media textures currently held, for diagnostics. */
    val mediaTextureCount: Int get() = mediaTextures.size
    /** Exact GPU bytes currently held by media textures (no mip chains). */
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed

    /** Number of predictive low-res preview mipmaps currently resident in VRAM awaiting full-res promotion. */
    val previewMipCount: Int get() = textures.values.count { it.isPreviewMip }
    /** Total textures promoted in-place from a predictive preview mipmap to full resolution on the GPU. */
    var upgradedOnGpuCount: Int = 0
        private set

    /** Called once per frame so a burst of arrivals does not stall one frame. */
    fun beginFrame() { uploadBudget.beginFrame(); usedThisFrame.clear(); frame++ }

    /** Inspect an already-uploaded GPU texture without triggering a fetch or upload. */
    fun peekResident(id: UUID): GpuTexture? = mediaTextures[id] ?: textures[id]

    /** True when this texture is already resident on the GPU at full resolution (not a preview mip). */
    fun isResidentFull(id: UUID): Boolean =
        mediaTextures.containsKey(id) || textures[id]?.isPreviewMip == false

    /**
     * Proactively upload an already-decoded predictive preview mipmap onto the GPU when spare
     * per-frame count & byte upload budget remains, so the texture is ready before viewport entry.
     */
    fun warmPreviewMip(id: UUID): Boolean {
        if (mediaTextures.containsKey(id) || textures.containsKey(id)) return false
        val mip = fetcher.peekMip(id) ?: return false
        val b = TextureEviction.gpuBytes(mip)
        if (!uploadBudget.canPreload(b)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        textures[id] = upload(mip)
        lastUsed[id] = frame
        bytes[id] = b
        bytesUsed += b
        if (mip.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        return true
    }

    /**
     * The uploaded texture, or null while downloading/decoding or failed.
     *
     * When a predictive low-res preview mipmap is available (either pre-uploaded or decoded in
     * [TextureFetcher]), returns it immediately while triggering/completing full-resolution
     * promotion in place so avatars and world objects never flash gray before sharpening.
     */
    fun get(id: UUID): GpuTexture? {
        mediaTextures[id]?.let { mediaLastUsed[id] = System.currentTimeMillis(); return it }
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!existing.isPreviewMip) return existing
            // Preview mip is resident: ensure full-resolution decode is running and promote in place once ready.
            fetcher.request(id)
            val fullData = fetcher.peek(id)
            if (fullData != null) {
                val newBytes = TextureEviction.gpuBytes(fullData)
                if (!uploadBudget.canUpload(newBytes)) {
                    uploadBudget.markDeferred()
                    return existing
                }
                uploadBudget.recordUpload(newBytes)
                val oldBytes = bytes[id] ?: 0L
                evictFor((newBytes - oldBytes).coerceAtLeast(0L))
                val upgraded = upload(fullData)
                onBeforeDestroyTexture?.invoke(id, existing.texture, upgraded.texture)
                engine.destroyTexture(existing.texture)
                textures[id] = upgraded
                bytes[id] = newBytes
                bytesUsed = (bytesUsed - oldBytes + newBytes).coerceAtLeast(0L)
                fetcher.release(id)
                upgradedOnGpuCount++
                return upgraded
            }
            return existing
        }
        if (!fetcher.request(id)) return null
        val data = fetcher.peek(id) ?: fetcher.peekMip(id) ?: return null
        val b = TextureEviction.gpuBytes(data)
        if (!uploadBudget.canUpload(b)) {
            uploadBudget.markDeferred()
            return null
        }
        uploadBudget.recordUpload(b)
        evictFor(b)
        return upload(data).also {
            textures[id] = it
            lastUsed[id] = frame
            usedThisFrame += id
            bytes[id] = b
            bytesUsed += b
            if (data.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        }
    }

    fun failed(id: UUID): Boolean = fetcher.failure(id) != null

    /**
     * Upload one decoded media frame into its texture (design §6, Phase 5
     * playback; the viewer's `doMediaTexUpdate`, `llviewermedia.cpp:3107`).
     * The texture is (re)created — filled with [backgroundColorArgb], the
     * viewer's `updateMediaImage` clear — when there is none yet, when the
     * frame's size changed, or when [clearFirst] is set (plugin change);
     * otherwise only the frame's dirty rect is uploaded, via Filament's
     * sub-rect `setImage`. Returns false when the frame is invalid. Unlike
     * the viewer, the trunk does NOT recreate the GL texture on every update
     * (the viewer does so only to dodge a Windows/Nvidia GL blocking quirk).
     * The dirty rect's V orientation is passed through unchanged — whether
     * dirtyY counts from the top is not pinned at cf58687 and a device run
     * must confirm which edge is up.
     */
    fun updateMediaFrame(id: UUID, frame: MediaFrame, backgroundColorArgb: Int, clearFirst: Boolean): Boolean {
        if (!frame.isValid) return false
        val size = mediaSizes[id]
        val existing = mediaTextures[id]
        if (existing == null || size == null || size.first != frame.textureWidth || size.second != frame.textureHeight || clearFirst) {
            val replacement = createMediaTexture(frame.textureWidth, frame.textureHeight, backgroundColorArgb)
            existing?.let {
                onBeforeDestroyTexture?.invoke(id, it.texture, replacement.texture)
                engine.destroyTexture(it.texture)
            }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaTextures[id] = replacement
            mediaSizes[id] = frame.textureWidth to frame.textureHeight
            mediaBytes[id] = frame.textureWidth.toLong() * frame.textureHeight * 4
            mediaBytesUsed += mediaBytes[id] ?: 0L
        }
        val tex = mediaTextures[id] ?: return false
        val buf = ByteBuffer.allocateDirect(frame.rgba.size).order(ByteOrder.nativeOrder()).put(frame.rgba).also { it.flip() }
        tex.texture.setImage(
            engine, 0, frame.dirtyX, frame.dirtyY, frame.dirtyWidth, frame.dirtyHeight,
            Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE),
        )
        mediaLastUsed[id] = System.currentTimeMillis()
        return true
    }

    private fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GpuTexture {
        val t = Texture.Builder().width(width).height(height).levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
        val r = (backgroundColorArgb shr 16) and 0xFF
        val g = (backgroundColorArgb shr 8) and 0xFF
        val b = backgroundColorArgb and 0xFF
        val a = (backgroundColorArgb ushr 24) and 0xFF
        val pixels = ByteArray(width * height * 4)
        var i = 0
        while (i < pixels.size) {
            pixels[i] = r.toByte(); pixels[i + 1] = g.toByte(); pixels[i + 2] = b.toByte(); pixels[i + 3] = a.toByte()
            i += 4
        }
        val buf = ByteBuffer.allocateDirect(pixels.size).order(ByteOrder.nativeOrder()).put(pixels).also { it.flip() }
        t.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE))
        return GpuTexture(t, true, width)
    }

    /** Drop media textures idle longer than [ObjectMediaPlayback.MAX_INACTIVE_MS] (the viewer's 30 s rule). */
    fun pruneMediaTextures(nowMs: Long) {
        val stale = mediaLastUsed.filter { nowMs - it.value > ObjectMediaPlayback.MAX_INACTIVE_MS }.keys
        for (id in stale) {
            mediaTextures.remove(id)?.let {
                onBeforeDestroyTexture?.invoke(id, it.texture, null)
                engine.destroyTexture(it.texture)
            }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaSizes.remove(id)
            mediaLastUsed.remove(id)
        }
    }

    /** Evict least-recently-used textures not used this frame until admitting [incomingBytes] fits. */
    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, budgetBytes, usedThisFrame)) {
            textures.remove(victim)?.let {
                onBeforeDestroyTexture?.invoke(victim, it.texture, null)
                engine.destroyTexture(it.texture)
            }
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    private fun upload(d: TextureData): GpuTexture {
        val levels = d.levels.size.coerceAtLeast(1)
        val usage = if (levels > 1) {
            Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE
        } else {
            Texture.Usage.DEFAULT
        }
        val t = Texture.Builder().width(d.width).height(d.height).levels(levels)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8)
            .usage(usage)
            .build(engine)
        // Upload level 0 top-row-first (TextureOps stores rows bottom-up for legacy GL, while
        // Filament shaders compile with flipUV:true and expect top-row-first Texture.setImage data).
        // Generate mipmaps on the GPU (Filament 1.53.4 JNI native buffer overflow avoidance).
        val base = d.levels[0]
        val rowBytes = d.width * 4
        val buf = ByteBuffer.allocateDirect(base.size).order(ByteOrder.nativeOrder())
        if (d.height > 1 && base.size == rowBytes * d.height) {
            for (y in d.height - 1 downTo 0) {
                buf.put(base, y * rowBytes, rowBytes)
            }
        } else {
            buf.put(base)
        }
        buf.flip()
        t.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE))
        if (levels > 1) t.generateMipmaps(engine)
        return GpuTexture(t, d.hasAlpha, d.width, d.isFullyTransparent, isPreviewMip = d.isPreviewMip)
    }

    fun destroy() {
        for (t in textures.values) engine.destroyTexture(t.texture)
        textures.clear(); lastUsed.clear(); bytes.clear(); usedThisFrame.clear(); bytesUsed = 0L
        for (t in mediaTextures.values) engine.destroyTexture(t.texture)
        mediaTextures.clear(); mediaSizes.clear(); mediaBytes.clear(); mediaLastUsed.clear(); mediaBytesUsed = 0L
    }

    private companion object {
        const val MAX_UPLOADS_PER_FRAME = 8
        const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
    }
}
