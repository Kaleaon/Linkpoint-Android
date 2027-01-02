package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import java.util.UUID

/** Color space in which a GPU texture is uploaded and sampled. */
enum class TextureColorSpace {
    /** Hardware-decoded sRGB color texture (lit/unlit base-color, HUD, fullbright, emissive, particles, sky, spot-projector). */
    SRGB,

    /** Linear non-color data texture (normal, metallic-roughness, occlusion, cloud noise, heightmap). */
    LINEAR,
}

/** Default [TextureUsage] inferred from [TextureColorSpace] when no explicit usage is supplied. */
fun defaultTextureUsage(colorSpace: TextureColorSpace): TextureUsage = if (colorSpace == TextureColorSpace.SRGB) TextureUsage.SRGB_COLOR else TextureUsage.LINEAR_DATA

/**
 * True when a face is known ahead of texture decode to use alpha-test cutout masking (`MASK`)
 * via PBR `AlphaMode.MASK`, legacy `LegacyAlphaMode.MASK`, or an explicit foliage card face.
 */
fun isKnownAlphaMaskedFace(
    pbrAlphaMode: AlphaMode?,
    legacyAlphaMode: LegacyAlphaMode?,
    isFoliageCard: Boolean = false,
): Boolean = when {
    pbrAlphaMode != null -> pbrAlphaMode == AlphaMode.MASK
    legacyAlphaMode != null -> legacyAlphaMode == LegacyAlphaMode.MASK
    else -> isFoliageCard
}

/**
 * Resolve the base-color [TextureUsage] for a face, selecting [TextureUsage.SRGB_COLOR_ALPHA_MASK]
 * when the face is known to be alpha-masked in sRGB space and leaving opaque/blended faces on
 * [TextureUsage.SRGB_COLOR] (avoiding unnecessary GPU texture duplication).
 */
fun baseTextureUsageForFace(
    colorSpace: TextureColorSpace,
    isAlphaMasked: Boolean,
): TextureUsage = when {
    colorSpace != TextureColorSpace.SRGB -> TextureUsage.LINEAR_DATA
    isAlphaMasked -> TextureUsage.SRGB_COLOR_ALPHA_MASK
    else -> TextureUsage.SRGB_COLOR
}

/** Composite residency key allowing the same texture UUID to coexist across color spaces, [TextureUsage] roles, and RGB565 compaction eligibility. */
data class TextureCacheKey(
    val id: UUID,
    val colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    val usage: TextureUsage = defaultTextureUsage(colorSpace),
    val allowCompactRgb565: Boolean = true,
)

/**
 * Backend-specific texture operations required by [SharedTextureCacheCoordinator].
 *
 * Runtime destruction is split into four explicit hooks so backends like Filament can notify
 * material bindings before destroying a live texture handle, while [destroyOnTeardown] handles
 * final cache shutdown after all material instances have already been destroyed.
 */
interface TextureCacheBackend<T : Any> {
    fun isPreviewMip(texture: T): Boolean
    fun targetMaxDimension(texture: T): Int
    fun hasAlpha(texture: T): Boolean? = null
    fun supportsFormat(format: TexturePixelFormat): Boolean
    fun isUploadCompatible(
        data: TextureData,
        entry: SharedTextureEntry?,
        colorSpace: TextureColorSpace,
        allowCompactRgb565: Boolean,
    ): Boolean = supportsFormat(data.pixelFormat)
    fun isValid(texture: T): Boolean = true
    fun estimateBytes(data: TextureData): Long
    fun estimateBytes(
        data: TextureData,
        colorSpace: TextureColorSpace,
        allowCompactRgb565: Boolean,
    ): Long = estimateBytes(data)

    fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): T
    fun upload(
        id: UUID,
        data: TextureData,
        entry: SharedTextureEntry?,
        colorSpace: TextureColorSpace,
        allowCompactRgb565: Boolean,
    ): T = upload(id, data, entry)

    fun maxMediaDimension(): Int = ObjectMediaPlayback.MAX_TEXTURE_SIZE

    fun supportsSrgbMedia(): Boolean = false
    fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): T
    fun createMediaTexture(
        width: Int,
        height: Int,
        backgroundColorArgb: Int,
        colorSpace: TextureColorSpace,
    ): T = createMediaTexture(width, height, backgroundColorArgb)

    fun resolveMediaTextureView(
        texture: T,
        colorSpace: TextureColorSpace,
    ): T = texture

    fun estimateMediaBytes(texture: T, requestedWidth: Int, requestedHeight: Int): Long = requestedWidth.toLong() * requestedHeight.toLong() * 4L
    fun mediaTextureExceedsCap(texture: T): Boolean = false
    fun uploadMediaSubRect(texture: T, frame: MediaFrame)
    fun destroyPromotedPreview(id: UUID, oldTexture: T, replacement: T)
    fun destroyReplacedMedia(id: UUID, oldTexture: T, replacement: T)
    fun destroyPrunedMedia(id: UUID, oldTexture: T)
    fun destroyEvictedTexture(id: UUID, oldTexture: T)
    fun destroyOnTeardown(texture: T)
}

/** Lock-free snapshot of a resident GPU texture entry in [SharedTextureCacheCoordinator]. */
data class ResidentTextureSnapshot(
    val id: UUID,
    val width: Int,
    val height: Int,
    val targetMaxDimension: Int,
    val isPreviewMip: Boolean,
    val residentGpuBytes: Long,
)
