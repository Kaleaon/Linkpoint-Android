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
            val prepared = prepareProceduralBumpMipChain(data)
            val uploaded = Entry(texture = uploadProceduralBumpNormal(prepared), isRg8 = prepared.isRg8)
            procedural[masked] = uploaded
            estimatedGpuBytes += prepared.estimatedGpuBytes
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

    private fun uploadProceduralBumpNormal(prepared: PreparedProceduralBump): Texture {
        val internalFormat = if (prepared.isRg8) Texture.InternalFormat.RG8 else Texture.InternalFormat.RGBA8
        val uploadFormat = if (prepared.isRg8) Texture.Format.RG else Texture.Format.RGBA
        val tex = Texture.Builder()
            .width(prepared.width)
            .height(prepared.height)
            .levels(prepared.levels.size)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(internalFormat)
            .usage(Texture.Usage.DEFAULT)
            .build(engine)
        return uploadProceduralBumpMipChain(
            texture = tex,
            prepared = prepared,
            uploadLevel = { target, level, levelBytes ->
                val buf = ByteBuffer.allocateDirect(levelBytes.size).order(ByteOrder.nativeOrder())
                val _ = buf.put(levelBytes)
                val _ = buf.flip()
                target.uploadImage(engine, level, buf, uploadFormat, Texture.Type.UBYTE)
            },
            destroyTexture = { failedTex -> destroyImmediately(failedTex) },
        )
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

    internal data class PreparedProceduralBump(
        val width: Int,
        val height: Int,
        val isRg8: Boolean,
        val levels: List<ByteArray>,
        val estimatedGpuBytes: Long,
    )

    companion object {
        /**
         * Converts all pre-renormalized mip levels produced by
         * [LegacySurfaceMaterial.generateProceduralBumpNormalMap] into top-down `RG8` (opaque)
         * or `RGBA8` (alpha-bearing) mip levels ready for direct Filament upload without
         * calling `Texture.generateMipmaps`.
         */
        internal fun prepareProceduralBumpMipChain(
            data: TextureData,
            packRg8: Boolean = !data.hasAlpha,
        ): PreparedProceduralBump {
            val w = data.width.coerceAtLeast(1)
            val h = data.height.coerceAtLeast(1)
            val useRg8 = packRg8 && !data.hasAlpha
            val preparedLevels = ArrayList<ByteArray>(data.levels.size.coerceAtLeast(1))
            var totalBytes = 0L
            for (level in data.levels.indices) {
                val lw = data.levelWidth(level)
                val lh = data.levelHeight(level)
                val src = data.levels[level]
                val expectedRgba = lw * lh * 4
                if (src.size < expectedRgba) break
                val packed = if (useRg8) {
                    val out = ByteArray(lw * lh * 2)
                    var d = 0
                    if (data.isTopDown) {
                        var s = 0
                        val pixels = lw * lh
                        for (i in 0 until pixels) {
                            out[d++] = src[s]
                            out[d++] = src[s + 1]
                            s += 4
                        }
                    } else {
                        val rowBytes = lw * 4
                        for (y in lh - 1 downTo 0) {
                            var s = y * rowBytes
                            for (x in 0 until lw) {
                                out[d++] = src[s]
                                out[d++] = src[s + 1]
                                s += 4
                            }
                        }
                    }
                    out
                } else if (data.isTopDown) {
                    src.copyOf(expectedRgba)
                } else {
                    val out = ByteArray(expectedRgba)
                    val rowBytes = lw * 4
                    for (y in 0 until lh) {
                        val srcOff = (lh - 1 - y) * rowBytes
                        val dstOff = y * rowBytes
                        System.arraycopy(src, srcOff, out, dstOff, rowBytes)
                    }
                    out
                }
                val _ = preparedLevels.add(packed)
                totalBytes += packed.size.toLong()
            }
            return PreparedProceduralBump(
                width = w,
                height = h,
                isRg8 = useRg8,
                levels = preparedLevels,
                estimatedGpuBytes = totalBytes,
            )
        }

        internal inline fun <T : Any> uploadProceduralBumpMipChain(
            texture: T,
            prepared: PreparedProceduralBump,
            uploadLevel: (T, Int, ByteArray) -> Unit,
            destroyTexture: (T) -> Unit,
        ): T {
            try {
                for (level in prepared.levels.indices) {
                    uploadLevel(texture, level, prepared.levels[level])
                }
                return texture
            } catch (e: Throwable) {
                destroyTexture(texture)
                throw e
            }
        }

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
