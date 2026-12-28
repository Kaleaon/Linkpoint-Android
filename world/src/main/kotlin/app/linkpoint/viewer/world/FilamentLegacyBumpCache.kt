package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Per-renderer cache of Filament tangent-space normal maps for legacy Second Life
 * `FaceAppearance.bumpiness` presets (`1..17`):
 * - Presets `3..17` (Woodgrain..Weave) are generated lazily once per renderer lifecycle as small
 *   tileable 64x64 RGBA8 textures (<= 240 KB total across all 15 presets).
 * - Presets `1` (`BRIGHTNESS`) and `2` (`DARKNESS`) are derived asynchronously on background
 *   decode workers via [GpuTextures] / `TextureFetcher` at `<= 128 px` and uploaded as `RG8`
 *   top-down normal mip chains managed by `SharedTextureCacheCoordinator`.
 *
 * Procedural textures live in linear space (`RGBA8`) and are destroyed immediately via
 * [textureDestroyer] on [destroy] without invoking live material callbacks. Luminance-derived
 * textures are owned, LRU-evicted, and deferred-destroyed by [gpuTextures].
 */
internal class FilamentLegacyBumpCache(
    private val engine: Engine,
    private val gpuTextures: GpuTextures,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
) {
    internal data class Entry(
        val texture: Texture,
        val isRg8: Boolean,
    )

    private val procedural = HashMap<Int, Entry>()

    /** Estimated GPU bytes for procedural RGBA8 legacy bump normal maps currently resident. */
    var estimatedGpuBytes: Long = 0L
        private set

    fun getOrCreate(
        bumpiness: Int,
        diffuseTextureId: UUID?,
        priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
        distanceSq: Float = 0f,
    ): Entry? {
        val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
        if (LegacySurfaceMaterial.isProceduralBump(masked)) {
            procedural[masked]?.let { return it }
            val data = LegacySurfaceMaterial.generateProceduralBumpNormalMap(masked) ?: return null
            val uploaded = Entry(texture = uploadRgba8Normal(data), isRg8 = false)
            procedural[masked] = uploaded
            estimatedGpuBytes += data.width.toLong().coerceAtLeast(0L) * data.height.toLong().coerceAtLeast(0L) * 4L
            return uploaded
        }
        val gpuTex = resolveLuminanceBump(
            bumpiness = masked,
            diffuseTextureId = diffuseTextureId,
            getResident = { id, usage ->
                gpuTextures.get(
                    id = id,
                    highPriority = false,
                    targetMaxDimension = LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = usage,
                )
            },
            enqueue = { id, usage ->
                gpuTextures.enqueuePriority(
                    id = id,
                    priorityTier = priorityTier,
                    distanceSq = distanceSq,
                    targetMaxDimension = LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM,
                    highPriority = false,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = usage,
                )
            },
        ) ?: return null
        return Entry(
            texture = gpuTex.texture,
            isRg8 = gpuTex.pixelFormat == TexturePixelFormat.RG8,
        )
    }

    /** Destroys all procedural bump textures immediately (renderer teardown). */
    fun destroy() {
        for (entry in procedural.values) {
            destroyImmediately(entry.texture)
        }
        procedural.clear()
        estimatedGpuBytes = 0L
    }

    private fun uploadRgba8Normal(data: TextureData): Texture {
        val w = data.width
        val h = data.height
        val src = data.levels[0]
        // Filament samples textures top-down; flip bottom-up rows when data.isTopDown == false.
        val raw = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        val buf =
            if (data.isTopDown) {
                raw.put(src, 0, w * h * 4)
            } else {
                val rowBytes = w * 4
                var cursor = raw
                for (y in h - 1 downTo 0) {
                    cursor = cursor.put(src, y * rowBytes, rowBytes)
                }
                cursor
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

    private fun destroyImmediately(tex: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.destroyImmediately(tex)
        } else {
            try {
                engine.destroyTexture(tex)
            } catch (_: Throwable) {
                // Ignore teardown errors when destroying textures directly.
            }
        }
    }

    companion object {
        internal fun isDisallowedLuminanceBumpDiffuseId(diffuseTextureId: UUID): Boolean = (diffuseTextureId.mostSignificantBits == 0L && diffuseTextureId.leastSignificantBits == 0L) ||
            AvatarTextureSlots.isBomSentinel(diffuseTextureId) ||
            AvatarTextureSlots.isInvisibleTexture(diffuseTextureId)

        internal inline fun <T> resolveLuminanceBump(
            bumpiness: Int,
            diffuseTextureId: UUID?,
            getResident: (UUID, TextureUsage) -> T?,
            enqueue: (UUID, TextureUsage) -> Unit,
        ): T? {
            val masked = LegacySurfaceMaterial.normalizedBumpiness(bumpiness)
            val usage = LegacySurfaceMaterial.luminanceBumpUsage(masked) ?: return null
            if (diffuseTextureId == null || isDisallowedLuminanceBumpDiffuseId(diffuseTextureId)) {
                return null
            }
            val existing = getResident(diffuseTextureId, usage)
            if (existing == null) {
                enqueue(diffuseTextureId, usage)
                return null
            }
            return existing
        }
    }
}
