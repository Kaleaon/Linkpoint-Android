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
 * Pure-Kotlin cache coordinator for legacy Second Life `FaceAppearance.bumpiness` normal maps.
 *
 * Separates live retirement (LRU eviction and cache flushes, which notify [onBeforeLiveDestroy]
 * before routing through [retireLive] for deferred GPU destruction) from renderer teardown
 * ([destroy], which skips live material callbacks and invokes [destroyImmediately] directly).
 */
internal class LegacyBumpCacheCore<T : Any>(
    private val maxLuminanceEntries: Int = FilamentLegacyBumpCache.MAX_LUMINANCE_ENTRIES,
    private val lookupDiffuse: (UUID) -> TextureData?,
    private val uploadNormal: (TextureData) -> T,
    private val onBeforeLiveDestroy: (T) -> Unit = {},
    private val retireLive: (T) -> Unit,
    private val destroyImmediately: (T) -> Unit,
) {
    private data class LuminanceKey(val diffuseId: UUID, val bumpiness: Int)

    private val procedural = HashMap<Int, T>()
    private val luminanceLru = LinkedHashMap<LuminanceKey, T>(maxLuminanceEntries + 1, 0.75f, true)

    val proceduralCount: Int get() = procedural.size
    val luminanceCount: Int get() = luminanceLru.size

    fun getOrCreate(bumpiness: Int, diffuseTextureId: UUID?): T? {
        val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
        if (LegacySurfaceMaterial.isProceduralBump(masked)) {
            procedural[masked]?.let { return it }
            val data = LegacySurfaceMaterial.generateProceduralBumpNormalMap(masked) ?: return null
            val uploaded = uploadNormal(data)
            procedural[masked] = uploaded
            return uploaded
        }
        if (LegacySurfaceMaterial.isLuminanceBump(masked) && diffuseTextureId != null) {
            val key = LuminanceKey(diffuseTextureId, masked)
            luminanceLru[key]?.let { return it }
            val diffuseData = lookupDiffuse(diffuseTextureId) ?: return null
            val normalData = LegacySurfaceMaterial.generateLuminanceBumpNormalMap(
                diffuse = diffuseData,
                invert = masked == LegacySurfaceMaterial.BUMP_DARKNESS,
            ) ?: return null
            val uploaded = uploadNormal(normalData)
            luminanceLru[key] = uploaded
            evictOverflow()
            return uploaded
        }
        return null
    }

    /** Clears diffuse-derived luminance normal maps (e.g. on texture cache flush), keeping shared presets. */
    fun clearLuminanceCache() {
        for (tex in luminanceLru.values) {
            retireLiveTexture(tex)
        }
        luminanceLru.clear()
    }

    /** Destroys all procedural and luminance-derived bump textures (renderer teardown). */
    fun destroy() {
        for (tex in luminanceLru.values) {
            destroyImmediately(tex)
        }
        luminanceLru.clear()
        for (tex in procedural.values) {
            destroyImmediately(tex)
        }
        procedural.clear()
    }

    private fun evictOverflow() {
        while (luminanceLru.size > maxLuminanceEntries) {
            val eldest = luminanceLru.entries.iterator().next()
            val _ = luminanceLru.remove(eldest.key)
            retireLiveTexture(eldest.value)
        }
    }

    private fun retireLiveTexture(tex: T) {
        onBeforeLiveDestroy(tex)
        retireLive(tex)
    }
}

/**
 * Bounded per-renderer cache of Filament tangent-space normal maps for legacy Second Life
 * `FaceAppearance.bumpiness` presets (`1..17`):
 * - Presets `3..17` (Woodgrain..Weave) are generated lazily once per renderer lifecycle as small
 *   tileable 64x64 RGBA8 textures (<= 240 KB total across all 15 presets).
 * - Presets `1` (`BRIGHTNESS`) and `2` (`DARKNESS`) derive tangent-space normal relief from the
 *   face's decoded diffuse RGBA8 texture in [sharedPool], cached in a bounded LRU (max 32 entries).
 *
 * All textures live in linear space (`RGBA8`). Live evictions and flushes retire textures through
 * [textureDestroyer] after invoking [onTextureDestroyed]; renderer teardown destroys remaining
 * textures immediately without invoking destroyed material callbacks.
 */
internal class FilamentLegacyBumpCache(
    private val engine: Engine,
    private val sharedPool: SharedRenderResourcePool,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    private val onTextureDestroyed: (Texture) -> Unit = {},
) {
    private val core = LegacyBumpCacheCore<Texture>(
        maxLuminanceEntries = MAX_LUMINANCE_ENTRIES,
        lookupDiffuse = { id -> sharedPool.getTexture(id)?.data },
        uploadNormal = ::uploadRgba8Normal,
        onBeforeLiveDestroy = onTextureDestroyed,
        retireLive = { tex ->
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(tex)
            } else {
                val _ = runCatching { engine.destroyTexture(tex) }
            }
        },
        destroyImmediately = { tex ->
            if (textureDestroyer != null) {
                textureDestroyer.destroyImmediately(tex)
            } else {
                val _ = runCatching { engine.destroyTexture(tex) }
            }
        },
    )

    fun getOrCreate(bumpiness: Int, diffuseTextureId: UUID?): Texture? = core.getOrCreate(bumpiness, diffuseTextureId)

    /** Clears diffuse-derived luminance normal maps (e.g. on texture cache flush), keeping shared presets. */
    fun clearLuminanceCache() = core.clearLuminanceCache()

    /** Destroys all procedural and luminance-derived bump textures (renderer teardown). */
    fun destroy() = core.destroy()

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

    companion object {
        internal const val MAX_LUMINANCE_ENTRIES: Int = 32
    }
}
