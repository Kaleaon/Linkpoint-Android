package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Bounded per-renderer cache of Filament tangent-space normal maps for legacy Second Life
 * `FaceAppearance.bumpiness` presets (`1..17`):
 * - Presets `3..17` (Woodgrain..Weave) are generated lazily once per renderer lifecycle as small
 *   tileable 64x64 RGBA8 textures (<= 240 KB total across all 15 presets).
 * - Presets `1` (`BRIGHTNESS`) and `2` (`DARKNESS`) derive tangent-space normal relief from the
 *   face's decoded diffuse RGBA8 texture in [sharedPool], cached in a bounded LRU (max 32 entries).
 *
 * All textures live in linear space (`RGBA8`) and are destroyed deterministically on [clear] or
 * renderer teardown.
 */
internal class FilamentLegacyBumpCache(
    private val engine: Engine,
    private val sharedPool: SharedRenderResourcePool,
    private val onTextureDestroyed: (Texture) -> Unit = {},
) {
    private data class LuminanceKey(val diffuseId: UUID, val bumpiness: Int)

    private val procedural = HashMap<Int, Texture>()
    private val luminanceLru = LinkedHashMap<LuminanceKey, Texture>(MAX_LUMINANCE_ENTRIES + 1, 0.75f, true)

    fun getOrCreate(bumpiness: Int, diffuseTextureId: UUID?): Texture? {
        val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
        if (LegacySurfaceMaterial.isProceduralBump(masked)) {
            procedural[masked]?.let { return it }
            val data = LegacySurfaceMaterial.generateProceduralBumpNormalMap(masked) ?: return null
            val uploaded = uploadRgba8Normal(data)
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
            val uploaded = uploadRgba8Normal(normalData)
            luminanceLru[key] = uploaded
            evictOverflow()
            return uploaded
        }
        return null
    }

    /** Clears diffuse-derived luminance normal maps (e.g. on texture cache flush), keeping shared presets. */
    fun clearLuminanceCache() {
        for (tex in luminanceLru.values) {
            destroyTextureSafely(tex)
        }
        luminanceLru.clear()
    }

    /** Destroys all procedural and luminance-derived bump textures (renderer teardown). */
    fun destroy() {
        clearLuminanceCache()
        for (tex in procedural.values) {
            destroyTextureSafely(tex)
        }
        procedural.clear()
    }

    private fun evictOverflow() {
        while (luminanceLru.size > MAX_LUMINANCE_ENTRIES) {
            val eldest = luminanceLru.entries.iterator().next()
            val _ = luminanceLru.remove(eldest.key)
            destroyTextureSafely(eldest.value)
        }
    }

    private fun uploadRgba8Normal(data: TextureData): Texture {
        val w = data.width
        val h = data.height
        val src = data.levels[0]
        // Filament samples textures top-down; flip bottom-up rows when data.isTopDown == false.
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        if (data.isTopDown) {
            val _ = buf.put(src, 0, w * h * 4)
        } else {
            val rowBytes = w * 4
            for (y in h - 1 downTo 0) {
                val _ = buf.put(src, y * rowBytes, rowBytes)
            }
        }
        val _ = buf.flip()
        val tex = Texture.Builder()
            .width(w)
            .height(h)
            .levels(1)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.RGBA8)
            .build(engine)
        tex.uploadImage(engine, 0, buf, Texture.Format.RGBA, Texture.Type.UBYTE)
        return tex
    }

    private fun destroyTextureSafely(tex: Texture) {
        onTextureDestroyed(tex)
        val _ = runCatching { engine.destroyTexture(tex) }
    }

    companion object {
        internal const val MAX_LUMINANCE_ENTRIES: Int = 32
    }
}
