package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.TextureUploadBudget
import java.util.UUID

/** Uploaded OpenGL ES 2D texture handle and metadata. */
internal class GlesTexture(
    val glId: Int,
    val hasAlpha: Boolean,
    val width: Int,
    val height: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
)

/**
 * VRAM-bounded LRU OpenGL ES texture cache mirroring [app.linkpoint.viewer.world.GpuTextures].
 *
 * Supports predictive preview mipmaps (with in-place full-resolution promotion), dynamic
 * media textures (dirty-rect sub-uploads via `glTexSubImage2D`), and ES 2.0 NPOT texture
 * parameter safety (`GL_CLAMP_TO_EDGE` + non-mipmapped filtering when required).
 */
internal class GlesTextureCache(
    private val fetcher: TextureFetcher,
    private val isEs3: Boolean,
) {
    private val textures = HashMap<UUID, GlesTexture>()
    private val lastUsed = HashMap<UUID, Long>()
    private val bytes = HashMap<UUID, Long>()
    private val usedThisFrame = HashSet<UUID>()
    private var frame = 0L
    private var bytesUsed = 0L
    private val uploadPool = NativeBufferPool(maxTotalRetainedBytes = 8L * 1024L * 1024L)
    private val uploadBudget = TextureUploadBudget(
        maxUploadsPerFrame = MAX_UPLOADS_PER_FRAME,
        maxPreloadUploadsPerFrame = MAX_PRELOAD_UPLOADS_PER_FRAME,
        maxBytesPerFrame = MAX_UPLOAD_BYTES_PER_FRAME,
    )

    val uploadsDeferredThisFrame: Boolean
        get() = uploadBudget.deferredThisFrame

    @Volatile var budgetBytes: Long = TextureEviction.DEFAULT_BUDGET_BYTES

    private val mediaTextures = HashMap<UUID, GlesTexture>()
    private val mediaSizes = HashMap<UUID, Pair<Int, Int>>()
    private val mediaBytes = HashMap<UUID, Long>()
    private val mediaLastUsed = HashMap<UUID, Long>()
    private var mediaBytesUsed = 0L

    var whiteTextureId: Int = 0
        private set
    var transparentTextureId: Int = 0
        private set

    val textureCount: Int get() = textures.size
    val textureBytesUsed: Long get() = bytesUsed
    val mediaTextureCount: Int get() = mediaTextures.size
    val mediaTextureBytesUsed: Long get() = mediaBytesUsed
    val previewMipCount: Int get() = textures.values.count { it.isPreviewMip }
    var upgradedOnGpuCount: Int = 0
        private set

    fun initFallbacks() {
        if (whiteTextureId == 0) {
            whiteTextureId = createSolidTexture(255, 255, 255, 255)
        }
        if (transparentTextureId == 0) {
            transparentTextureId = createSolidTexture(0, 0, 0, 0)
        }
    }

    fun beginFrame() {
        uploadBudget.beginFrame()
        usedThisFrame.clear()
        frame++
    }

    fun peekResident(id: UUID): GlesTexture? = mediaTextures[id] ?: textures[id]

    fun isResidentFull(id: UUID): Boolean =
        mediaTextures.containsKey(id) || textures[id]?.isPreviewMip == false

    fun warmPreviewMip(id: UUID): Boolean {
        if (mediaTextures.containsKey(id) || textures.containsKey(id)) return false
        val mip = fetcher.peekMip(id) ?: return false
        val b = TextureEviction.gpuBytes(mip)
        if (!uploadBudget.canPreload(b)) return false
        uploadBudget.recordUpload(b)
        evictFor(b)
        val uploaded = upload(mip)
        if (uploaded.glId == 0) return false
        textures[id] = uploaded
        lastUsed[id] = frame
        bytes[id] = b
        bytesUsed += b
        if (mip.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        return true
    }

    fun get(id: UUID): GlesTexture? {
        mediaTextures[id]?.let {
            mediaLastUsed[id] = System.currentTimeMillis()
            return it
        }
        val existing = textures[id]
        if (existing != null) {
            lastUsed[id] = frame
            usedThisFrame += id
            if (!existing.isPreviewMip) return existing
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
                if (upgraded.glId != 0) {
                    deleteGlTexture(existing.glId)
                    textures[id] = upgraded
                    bytes[id] = newBytes
                    bytesUsed = (bytesUsed - oldBytes + newBytes).coerceAtLeast(0L)
                    fetcher.release(id)
                    upgradedOnGpuCount++
                    return upgraded
                }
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
        val uploaded = upload(data)
        if (uploaded.glId == 0) return null
        textures[id] = uploaded
        lastUsed[id] = frame
        usedThisFrame += id
        bytes[id] = b
        bytesUsed += b
        if (data.isPreviewMip) fetcher.releaseMip(id) else fetcher.release(id)
        return uploaded
    }

    fun failed(id: UUID): Boolean = fetcher.failure(id) != null

    fun updateMediaFrame(id: UUID, frameData: MediaFrame, backgroundColorArgb: Int, clearFirst: Boolean): Boolean {
        if (!frameData.isValid) return false
        val size = mediaSizes[id]
        val existing = mediaTextures[id]
        if (existing == null || size == null || size.first != frameData.textureWidth || size.second != frameData.textureHeight || clearFirst) {
            val replacement = createMediaTexture(frameData.textureWidth, frameData.textureHeight, backgroundColorArgb)
            if (replacement.glId == 0) return false
            existing?.let { deleteGlTexture(it.glId) }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaTextures[id] = replacement
            mediaSizes[id] = frameData.textureWidth to frameData.textureHeight
            val mem = frameData.textureWidth.toLong() * frameData.textureHeight * 4L
            mediaBytes[id] = mem
            mediaBytesUsed += mem
        }
        val tex = mediaTextures[id] ?: return false
        uploadPool.withScratch(frameData.rgba.size) { buf ->
            buf.put(frameData.rgba).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex.glId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexSubImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                frameData.dirtyX,
                frameData.dirtyY,
                frameData.dirtyWidth,
                frameData.dirtyHeight,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
        }
        mediaLastUsed[id] = System.currentTimeMillis()
        return true
    }

    fun pruneMediaTextures(nowMs: Long) {
        val stale = mediaLastUsed.filter { nowMs - it.value > ObjectMediaPlayback.MAX_INACTIVE_MS }.keys
        for (id in stale) {
            mediaTextures.remove(id)?.let { deleteGlTexture(it.glId) }
            mediaBytesUsed -= mediaBytes.remove(id) ?: 0L
            mediaSizes.remove(id)
            mediaLastUsed.remove(id)
        }
    }

    private fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): GlesTexture {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return GlesTexture(0, true, width, height)
        val r = ((backgroundColorArgb shr 16) and 0xFF).toByte()
        val g = ((backgroundColorArgb shr 8) and 0xFF).toByte()
        val b = (backgroundColorArgb and 0xFF).toByte()
        val a = ((backgroundColorArgb ushr 24) and 0xFF).toByte()
        val pixels = ByteArray(width * height * 4)
        var i = 0
        while (i < pixels.size) {
            pixels[i] = r; pixels[i + 1] = g; pixels[i + 2] = b; pixels[i + 3] = a
            i += 4
        }
        uploadPool.withScratch(pixels.size) { buf ->
            buf.put(pixels).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        }
        return GlesTexture(texId, hasAlpha = true, width = width, height = height)
    }

    private fun upload(d: TextureData): GlesTexture {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

        // TextureOps stores rows bottom-up for legacy GL, matching OpenGL ES's bottom-left (0,0) UV origin.
        val base = d.levels[0]
        val pot = isPowerOfTwo(d.width) && isPowerOfTwo(d.height)
        val canMipmap = (isEs3 || pot) && d.width > 1 && d.height > 1
        val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE

        uploadPool.withScratch(base.size) { buf ->
            buf.put(base).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                d.width,
                d.height,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            if (canMipmap) {
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            } else {
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            }
        }
        return GlesTexture(
            glId = texId,
            hasAlpha = d.hasAlpha,
            width = d.width,
            height = d.height,
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
        )
    }

    private fun createSolidTexture(r: Int, g: Int, b: Int, a: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        uploadPool.withScratch(4) { buf ->
            buf.put(r.toByte()).put(g.toByte()).put(b.toByte()).put(a.toByte()).flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        }
        return texId
    }

    private fun evictFor(incomingBytes: Long) {
        val entries = textures.keys.map { TextureEviction.Entry(it, bytes[it] ?: 0L, lastUsed[it] ?: 0L) }
        for (victim in TextureEviction.selectVictims(entries, incomingBytes, budgetBytes, usedThisFrame)) {
            textures.remove(victim)?.let { deleteGlTexture(it.glId) }
            bytesUsed -= bytes.remove(victim) ?: 0L
            lastUsed.remove(victim)
        }
    }

    private fun deleteGlTexture(glId: Int) {
        if (glId != 0) GLES20.glDeleteTextures(1, intArrayOf(glId), 0)
    }

    fun destroy() {
        for (t in textures.values) deleteGlTexture(t.glId)
        textures.clear(); lastUsed.clear(); bytes.clear(); usedThisFrame.clear(); bytesUsed = 0L
        for (t in mediaTextures.values) deleteGlTexture(t.glId)
        mediaTextures.clear(); mediaSizes.clear(); mediaBytes.clear(); mediaLastUsed.clear(); mediaBytesUsed = 0L
        deleteGlTexture(whiteTextureId); whiteTextureId = 0
        deleteGlTexture(transparentTextureId); transparentTextureId = 0
        uploadPool.clear()
    }

    private companion object {
        const val MAX_UPLOADS_PER_FRAME = 6
        const val MAX_PRELOAD_UPLOADS_PER_FRAME = 4
        const val MAX_UPLOAD_BYTES_PER_FRAME = 4L * 1024L * 1024L
        fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0
    }
}
