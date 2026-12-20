package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Bounded per-renderer OpenGL ES cache of tangent-space normal maps for legacy Second Life
 * `FaceAppearance.bumpiness` presets (`1..17`):
 * - Presets `3..17` (Woodgrain..Weave) are generated lazily once per GL context lifecycle as small
 *   tileable 64x64 `GL_RGBA` textures (<= 240 KB total across all 15 presets).
 * - Presets `1` (`BRIGHTNESS`) and `2` (`DARKNESS`) derive tangent-space normal relief from the
 *   face's decoded diffuse RGBA8 texture in [sharedPool], cached in a bounded LRU (max 32 entries).
 */
internal class GlesLegacyBumpCache(
    private val sharedPool: SharedRenderResourcePool,
    private val uploadNormalTexture: (TextureData) -> Entry? = ::uploadRgba8NormalGl,
    private val deleteGlTextures: (IntArray) -> Unit = ::deleteGlTexturesDefault,
) {
    internal data class Entry(
        val glId: Int,
        val isTopDown: Boolean,
    )

    private data class LuminanceKey(val diffuseId: UUID, val bumpiness: Int)

    private val procedural = HashMap<Int, Entry>()
    private val luminanceLru = LinkedHashMap<LuminanceKey, Entry>(MAX_LUMINANCE_ENTRIES + 1, 0.75f, true)

    /**
     * Invoked immediately before a cached GL texture handle is deleted (LRU overflow eviction,
     * [clearLuminanceCache], or [destroy]) so callers holding cached GL texture IDs can clear
     * stale normal-map bindings before deletion.
     */
    var onBeforeDestroyTexture: ((oldGlId: Int) -> Unit)? = null

    fun getOrCreate(bumpiness: Int, diffuseTextureId: UUID?): Entry? {
        val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
        if (LegacySurfaceMaterial.isProceduralBump(masked)) {
            procedural[masked]?.let { return it }
            val data = LegacySurfaceMaterial.generateProceduralBumpNormalMap(masked) ?: return null
            val uploaded = uploadNormalTexture(data) ?: return null
            procedural[masked] = uploaded
            return uploaded
        }
        if (LegacySurfaceMaterial.isLuminanceBump(masked) && diffuseTextureId != null) {
            val key = LuminanceKey(diffuseTextureId, masked)
            luminanceLru[key]?.let { return it }
            val diffuseData = sharedPool.getTexture(diffuseTextureId)?.data ?: return null
            val normalData = LegacySurfaceMaterial.generateLuminanceBumpNormalMap(
                diffuse = diffuseData,
                invert = masked == LegacySurfaceMaterial.BUMP_DARKNESS,
            ) ?: return null
            val uploaded = uploadNormalTexture(normalData) ?: return null
            luminanceLru[key] = uploaded
            evictOverflow()
            return uploaded
        }
        return null
    }

    /**
     * Deletes diffuse-derived luminance normal textures (e.g. on texture cache flush, memory
     * trim, tier downgrade, or region change).
     *
     * @return `true` if one or more GL textures were deleted.
     */
    fun clearLuminanceCache(): Boolean {
        if (luminanceLru.isEmpty()) return false
        val ids = IntArray(luminanceLru.size)
        var idx = 0
        for (entry in luminanceLru.values) {
            ids[idx++] = entry.glId
        }
        luminanceLru.clear()
        for (oldGlId in ids) {
            if (oldGlId != 0) {
                onBeforeDestroyTexture?.invoke(oldGlId)
            }
        }
        deleteGlTextures(ids)
        return true
    }

    /** Deletes all procedural and luminance-derived GL textures on renderer teardown / context loss. */
    fun destroy() {
        val _ = clearLuminanceCache()
        if (procedural.isEmpty()) return
        val ids = IntArray(procedural.size)
        var idx = 0
        for (entry in procedural.values) {
            ids[idx++] = entry.glId
        }
        procedural.clear()
        for (oldGlId in ids) {
            if (oldGlId != 0) {
                onBeforeDestroyTexture?.invoke(oldGlId)
            }
        }
        deleteGlTextures(ids)
    }

    /** Clears maps without GL calls after an EGL context loss. */
    fun resetAfterContextLoss() {
        luminanceLru.clear()
        procedural.clear()
    }

    private fun evictOverflow() {
        while (luminanceLru.size > MAX_LUMINANCE_ENTRIES) {
            val eldest = luminanceLru.entries.iterator().next()
            val _ = luminanceLru.remove(eldest.key)
            val oldGlId = eldest.value.glId
            if (oldGlId != 0) {
                onBeforeDestroyTexture?.invoke(oldGlId)
            }
            deleteGlTextures(intArrayOf(oldGlId))
        }
    }

    companion object {
        internal const val MAX_LUMINANCE_ENTRIES: Int = 32

        private fun deleteGlTexturesDefault(ids: IntArray) {
            if (ids.isNotEmpty()) {
                GLES20.glDeleteTextures(ids.size, ids, 0)
            }
        }

        private fun uploadRgba8NormalGl(data: TextureData): Entry? {
            val w = data.width
            val h = data.height
            val src = data.levels.firstOrNull() ?: return null
            if (src.size < w * h * 4) return null
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            val id = ids[0]
            if (id == 0) return null
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            val _ = buf.put(src, 0, w * h * 4)
            val _ = buf.flip()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                w,
                h,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                buf,
            )
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            return Entry(glId = id, isTopDown = data.isTopDown)
        }
    }
}
