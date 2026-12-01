package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** The uploaded texture plus its decoded width (the spot-projector pass needs the width for `PROJECTOR_LOD` = log2(width) — design §6, E-3 material pass, session 246; the fetcher releases decoded pixels after upload, so the width is remembered here). */
class GpuTexture(val texture: Texture, val hasAlpha: Boolean, val width: Int)

/**
 * Turns fetched, decoded textures into Filament textures (with their mip chains) on first use.
 *
 * GPU memory is bounded (design §6, session 231): every uploaded texture is accounted by its
 * exact mip-chain bytes ([TextureEviction.gpuBytes]) and, on upload, least-recently-used
 * textures not used this frame are evicted until the projected total is within
 * [TextureEviction.DEFAULT_BUDGET_BYTES]. Without this the map below grew without bound —
 * the android-kotlin stress run's unbounded GPU texture memory. A texture used this frame is
 * never evicted; a single texture larger than the whole budget is still admitted.
 */
class GpuTextures(private val engine: Engine, private val fetcher: TextureFetcher) {
    private val textures = HashMap<UUID, GpuTexture>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private var uploadsThisFrame = 0

    /** Uploaded textures currently held, for diagnostics ([WorldStats] does not carry this yet). */
    val textureCount: Int get() = textures.size
    /** Exact GPU bytes currently held (sum of the uploaded mip chains). */
    val textureBytesUsed: Long get() = bytesUsed

    /** Called once per frame so a burst of arrivals does not stall one frame. */
    fun beginFrame() { uploadsThisFrame = 0; usedThisFrame.clear(); frame++ }

    /** The uploaded texture, or null while it is still downloading or decoding, or if it failed. */
    fun get(id: UUID): GpuTexture? {
        textures[id]?.let { lastUsed[id] = frame; usedThisFrame += id; return it }
        if (!fetcher.request(id)) return null
        val data = fetcher.peek(id) ?: return null
        if (uploadsThisFrame >= MAX_UPLOADS_PER_FRAME) return null
        uploadsThisFrame++
        val b = TextureEviction.gpuBytes(data)
        evictFor(b)
        return upload(data).also { textures[id] = it; lastUsed[id] = frame; usedThisFrame += id; bytes[id] = b; bytesUsed += b; fetcher.release(id) }
    }

    fun failed(id: UUID): Boolean = fetcher.failure(id) != null

    /** Evict least-recently-used textures not used this frame until admitting [incomingBytes] fits. */
    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, TextureEviction.DEFAULT_BUDGET_BYTES, usedThisFrame)) {
            textures.remove(victim)?.let { engine.destroyTexture(it.texture) }
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    private fun upload(d: TextureData): GpuTexture {
        val levels = d.levels.size.coerceAtLeast(1)
        val t = Texture.Builder().width(d.width).height(d.height).levels(levels)
            .sampler(Texture.Sampler.SAMPLER_2D).format(Texture.InternalFormat.RGBA8).build(engine)
        // Upload level 0 only and generate the mip chain on the GPU: Filament 1.53.4's JNI
        // nSetImage3D right-shifts the passed height by `level` again, causing a native buffer
        // overflow abort for any level >= 1 with height >= 2.
        val base = d.levels[0]
        val buf = ByteBuffer.allocateDirect(base.size).order(ByteOrder.nativeOrder()).put(base).also { it.flip() }
        t.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE))
        if (levels > 1) t.generateMipmaps(engine)
        return GpuTexture(t, d.hasAlpha, d.width)
    }

    fun destroy() {
        for (t in textures.values) engine.destroyTexture(t.texture)
        textures.clear(); lastUsed.clear(); bytes.clear(); usedThisFrame.clear(); bytesUsed = 0L
    }

    private companion object { const val MAX_UPLOADS_PER_FRAME = 2 }
}
