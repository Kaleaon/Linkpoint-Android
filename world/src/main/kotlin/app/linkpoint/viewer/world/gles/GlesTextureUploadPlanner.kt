package app.linkpoint.viewer.world.gles

import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.shared.PreparedFilamentPixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import java.util.UUID

/**
 * Pure-JVM upload planners backing [GlesTextureCache.Companion] for prepared uncompressed,
 * tangent-space normal mip-chain, and block-compressed texture uploads.
 */
internal object GlesTextureUploadPlanner {
    fun isPowerOfTwo(v: Int): Boolean = v > 0 && (v and (v - 1)) == 0

    fun supportsFormat(
        profile: TextureCompressionProfile,
        format: TexturePixelFormat,
        isEs3: Boolean = false,
    ): Boolean = format == TexturePixelFormat.RGBA8 ||
        (isEs3 && format == TexturePixelFormat.RG8) ||
        format == profile.opaqueFormat ||
        format == profile.alphaFormat

    fun extractLosslessPreparedRgbaLevel0(
        data: TextureData,
        prepared: PreparedFilamentTexture?,
    ): ByteArray? {
        if (prepared == null || data.width <= 0 || data.height <= 0) return null
        if (prepared.isCompactedRgb565 || prepared.format != PreparedFilamentPixelFormat.RGBA8) return null
        val level0 = prepared.levels.firstOrNull() ?: return null
        val expectedBytes = data.width.toLong() * data.height.toLong() * 4L
        return if (level0.size.toLong() == expectedBytes) level0 else null
    }

    fun canFallbackToLosslessPreparedRgbaLevel0(
        data: TextureData,
        prepared: PreparedFilamentTexture?,
        useRgb565: Boolean,
    ): Boolean = useRgb565 &&
        prepared != null &&
        !prepared.isCompactedRgb565 &&
        extractLosslessPreparedRgbaLevel0(data, prepared) != null

    fun planPreparedUncompressedUpload(
        data: TextureData,
        prepared: PreparedFilamentTexture?,
        useRgb565: Boolean,
        maxTextureSize: Int,
        isEs3: Boolean,
        allowGpuMipmapGeneration: Boolean = true,
        colorSpace: TextureColorSpace = TextureColorSpace.SRGB,
    ): GlesPreparedUploadPlan? {
        if (prepared == null) return null
        if (data.width <= 0 || data.height <= 0 || prepared.levels.isEmpty()) return null
        if (prepared.isCompactedRgb565 != useRgb565) return null
        val expectedFormat = if (useRgb565) PreparedFilamentPixelFormat.RGB565 else PreparedFilamentPixelFormat.RGBA8
        if (prepared.format != expectedFormat) return null
        val bytesPerPixel = if (useRgb565) 2 else 4
        val safeLimit = maxTextureSize.coerceAtLeast(1)

        var startLevel = 0
        var uploadW = data.width
        var uploadH = data.height
        while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < prepared.levels.size) {
            uploadW = (uploadW / 2).coerceAtLeast(1)
            uploadH = (uploadH / 2).coerceAtLeast(1)
            startLevel++
        }
        if (uploadW > safeLimit || uploadH > safeLimit) return null

        val availableLevels = prepared.levels.size - startLevel
        if (availableLevels <= 0) return null
        val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
        val expectedFull = fullMipLevelCount(uploadW, uploadH)
        val wrapMode = if (isEs3 || pot) GlesTextureCache.GL_REPEAT_ENUM else GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM
        val usePrebuiltMipChain = prepared.hasFullMipChain && availableLevels > 1

        // Filament color-space parity: never upload a CPU-built sRGB mip chain into a linear
        // slot, and require a CPU-built sRGB mip chain when an sRGB upload cannot use hardware
        // GL_SRGB8_ALPHA8 (ES 2.0 or RGB565) and needs mipmaps.
        if (colorSpace == TextureColorSpace.LINEAR && usePrebuiltMipChain && prepared.isSrgbMipped) {
            return null
        }
        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !useRgb565
        val needsCpuSrgbMipChain = colorSpace == TextureColorSpace.SRGB &&
            !useHardwareSrgb &&
            (isEs3 || pot) &&
            expectedFull > 1
        if (needsCpuSrgbMipChain && !(usePrebuiltMipChain && prepared.isSrgbMipped)) {
            return null
        }
        val levelsToUpload: Int
        val useMipmapFilter: Boolean
        val generateGpuMipmaps: Boolean
        val maxLevelToSet: Int?
        if (usePrebuiltMipChain) {
            if (!isEs3) {
                val canMipmap = pot && availableLevels >= expectedFull
                levelsToUpload = if (canMipmap) availableLevels else 1
                useMipmapFilter = canMipmap
                maxLevelToSet = null
            } else {
                levelsToUpload = availableLevels
                useMipmapFilter = levelsToUpload > 1
                maxLevelToSet = if (levelsToUpload < expectedFull) levelsToUpload - 1 else null
            }
            generateGpuMipmaps = false
        } else {
            levelsToUpload = 1
            generateGpuMipmaps = allowGpuMipmapGeneration && (isEs3 || pot) && uploadW > 1 && uploadH > 1
            useMipmapFilter = generateGpuMipmaps
            maxLevelToSet = null
        }

        var mipW = uploadW
        var mipH = uploadH
        for (dstLevel in 0 until levelsToUpload) {
            val expectedBytes = mipW.toLong() * mipH.toLong() * bytesPerPixel.toLong()
            if (prepared.levels[startLevel + dstLevel].size.toLong() != expectedBytes) return null
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
        return GlesPreparedUploadPlan(
            startLevel = startLevel,
            levelsToUpload = levelsToUpload,
            uploadWidth = uploadW,
            uploadHeight = uploadH,
            useRgb565 = useRgb565,
            usePrebuiltMipChain = usePrebuiltMipChain,
            generateGpuMipmaps = generateGpuMipmaps,
            wrapMode = wrapMode,
            useMipmapFilter = useMipmapFilter,
            maxLevelToSet = maxLevelToSet,
        )
    }

    fun planRawUncompressedUpload(
        uploadWidth: Int,
        uploadHeight: Int,
        useRgb565: Boolean,
        isEs3: Boolean,
        allowGpuMipmapGeneration: Boolean = true,
        colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    ): GlesRawUploadPlan? {
        if (uploadWidth <= 0 || uploadHeight <= 0) return null
        val pot = isPowerOfTwo(uploadWidth) && isPowerOfTwo(uploadHeight)
        val expectedFull = fullMipLevelCount(uploadWidth, uploadHeight)
        val wrapMode = if (isEs3 || pot) GlesTextureCache.GL_REPEAT_ENUM else GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM
        val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !useRgb565
        val needsCpuSrgbMipChain = colorSpace == TextureColorSpace.SRGB &&
            !useHardwareSrgb &&
            (isEs3 || pot) &&
            expectedFull > 1
        val generateGpuMipmaps = !needsCpuSrgbMipChain &&
            allowGpuMipmapGeneration &&
            (isEs3 || pot) &&
            uploadWidth > 1 &&
            uploadHeight > 1
        val useMipmapFilter = needsCpuSrgbMipChain || generateGpuMipmaps
        return GlesRawUploadPlan(
            uploadWidth = uploadWidth,
            uploadHeight = uploadHeight,
            useRgb565 = useRgb565,
            useHardwareSrgb = useHardwareSrgb,
            needsCpuSrgbMipChain = needsCpuSrgbMipChain,
            generateGpuMipmaps = generateGpuMipmaps,
            wrapMode = wrapMode,
            useMipmapFilter = useMipmapFilter,
        )
    }

    fun planNormalMipChainUpload(
        data: TextureData,
        maxTextureSize: Int,
        isEs3: Boolean,
    ): GlesNormalMipUploadPlan? {
        if (data.width <= 0 || data.height <= 0 || data.levels.isEmpty()) return null
        val isRg8 = data.pixelFormat == TexturePixelFormat.RG8
        if (isRg8 && !isEs3) return null
        if (!isRg8 && data.pixelFormat != TexturePixelFormat.RGBA8) return null
        val bytesPerPixel = if (isRg8) 2 else 4
        val safeLimit = maxTextureSize.coerceAtLeast(1)

        var startLevel = 0
        var uploadW = data.width
        var uploadH = data.height
        while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < data.levels.size) {
            uploadW = (uploadW / 2).coerceAtLeast(1)
            uploadH = (uploadH / 2).coerceAtLeast(1)
            startLevel++
        }
        if (uploadW > safeLimit || uploadH > safeLimit) return null

        val availableLevels = data.levels.size - startLevel
        if (availableLevels <= 0) return null
        val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
        val expectedFull = fullMipLevelCount(uploadW, uploadH)
        val wrapMode = if (isEs3 || pot) GlesTextureCache.GL_REPEAT_ENUM else GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM
        val levelsToUpload: Int
        val useMipmapFilter: Boolean
        val maxLevelToSet: Int?
        if (!isEs3) {
            val canMipmap = pot && availableLevels >= expectedFull && availableLevels > 1
            levelsToUpload = if (canMipmap) availableLevels else 1
            useMipmapFilter = canMipmap
            maxLevelToSet = null
        } else {
            levelsToUpload = availableLevels
            useMipmapFilter = levelsToUpload > 1
            maxLevelToSet = if (levelsToUpload < expectedFull) levelsToUpload - 1 else null
        }

        var mipW = uploadW
        var mipH = uploadH
        for (dstLevel in 0 until levelsToUpload) {
            val expectedBytes = mipW.toLong() * mipH.toLong() * bytesPerPixel.toLong()
            if (data.levels[startLevel + dstLevel].size.toLong() != expectedBytes) return null
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
        return GlesNormalMipUploadPlan(
            startLevel = startLevel,
            levelsToUpload = levelsToUpload,
            uploadWidth = uploadW,
            uploadHeight = uploadH,
            isRg8 = isRg8,
            bytesPerPixel = bytesPerPixel,
            wrapMode = wrapMode,
            useMipmapFilter = useMipmapFilter,
            maxLevelToSet = maxLevelToSet,
        )
    }

    fun fullMipLevelCount(width: Int, height: Int): Int {
        var levels = 1
        var w = width.coerceAtLeast(1)
        var h = height.coerceAtLeast(1)
        while (w > 1 || h > 1) {
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
            levels++
        }
        return levels
    }

    fun planCompressedUpload(
        width: Int,
        height: Int,
        availableLevels: Int,
        isEs3: Boolean,
        maxTextureSize: Int = GlesTextureCache.DEFAULT_MAX_TEXTURE_SIZE,
    ): GlesCompressedUploadPlan? {
        if (width <= 0 || height <= 0 || availableLevels <= 0) return null
        val safeLimit = maxTextureSize.coerceAtLeast(1)
        var startLevel = 0
        var uploadW = width
        var uploadH = height
        while ((uploadW > safeLimit || uploadH > safeLimit) && startLevel + 1 < availableLevels) {
            uploadW = (uploadW / 2).coerceAtLeast(1)
            uploadH = (uploadH / 2).coerceAtLeast(1)
            startLevel++
        }
        if (uploadW > safeLimit || uploadH > safeLimit) return null

        val remainingLevels = availableLevels - startLevel
        val pot = isPowerOfTwo(uploadW) && isPowerOfTwo(uploadH)
        val expectedFull = fullMipLevelCount(uploadW, uploadH)
        val wrapMode = if (isEs3 || pot) GlesTextureCache.GL_REPEAT_ENUM else GlesTextureCache.GL_CLAMP_TO_EDGE_ENUM
        if (!isEs3) {
            val canMipmap = pot && remainingLevels >= expectedFull && remainingLevels > 1
            val levelsToUpload = if (canMipmap) remainingLevels else 1
            return GlesCompressedUploadPlan(
                startLevel = startLevel,
                levelsToUpload = levelsToUpload,
                uploadWidth = uploadW,
                uploadHeight = uploadH,
                wrapMode = wrapMode,
                useMipmapFilter = canMipmap,
                maxLevelToSet = null,
            )
        }
        val useMipmap = remainingLevels > 1
        val maxLevel = if (remainingLevels < expectedFull) remainingLevels - 1 else null
        return GlesCompressedUploadPlan(
            startLevel = startLevel,
            levelsToUpload = remainingLevels,
            uploadWidth = uploadW,
            uploadHeight = uploadH,
            wrapMode = wrapMode,
            useMipmapFilter = useMipmap,
            maxLevelToSet = maxLevel,
        )
    }
}

/**
 * Resolve the base-color [GlesTexture] for a world prim face.
 *
 * Synthetic media UUIDs from [SimObject.mediaTextureIds] are looked up via
 * [GlesTextureCache.getResidentMedia] and never call [GlesTextureCache.enqueuePriority] or trigger
 * network texture fetches when a media frame has not arrived yet.
 */
internal fun resolveGlesFaceBaseTexture(
    textures: GlesTextureCache,
    effectiveTexId: UUID?,
    mediaId: UUID?,
    isJelly: Boolean,
    isInvisibleTex: Boolean,
    priorityTier: Int,
    distanceSq: Float,
    targetMaxDimension: Int,
    highPriority: Boolean,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    allowCompactRgb565: Boolean = true,
    usage: TextureUsage = defaultTextureUsage(colorSpace),
    onPendingTexture: () -> Unit,
): GlesTexture? {
    if (isJelly || isInvisibleTex || effectiveTexId == null) return null
    val sanitizedMediaId = mediaId?.takeUnless { it == FaceAppearance.NULL_ID }
    if (sanitizedMediaId != null && effectiveTexId == sanitizedMediaId) {
        return textures.getResidentMedia(effectiveTexId, colorSpace)
    }
    val res =
        textures.get(
            id = effectiveTexId,
            highPriority = highPriority,
            targetMaxDimension = targetMaxDimension,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
    if (res == null || res.isPreviewMip) {
        textures.enqueuePriority(
            id = effectiveTexId,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
        )
        onPendingTexture()
    }
    return res
}

/**
 * Resolve a non-base-color material slot [GlesTexture] (normal, metallic-roughness, or PBR
 * emissive) for a world prim face.
 *
 * When [slotTexId] matches the face's non-null, non-[FaceAppearance.NULL_ID] [mediaId] (for
 * example a PBR emissive slot overridden by `effectiveSlotTexture(..., TextureSlot.EMISSIVE,
 * mediaId)`), this resolves via [GlesTextureCache.getResidentMedia] and never enqueues a priority
 * asset fetch or marks pending textures.
 */
internal fun resolveGlesFaceSlotTexture(
    textures: GlesTextureCache,
    slotTexId: UUID?,
    mediaId: UUID?,
    isJelly: Boolean,
    priorityTier: Int,
    distanceSq: Float,
    targetMaxDimension: Int,
    highPriority: Boolean,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    allowCompactRgb565: Boolean = true,
    usage: TextureUsage = defaultTextureUsage(colorSpace),
    onPendingTexture: () -> Unit,
): GlesTexture? = resolveGlesFaceBaseTexture(
    textures = textures,
    effectiveTexId = slotTexId,
    mediaId = mediaId,
    isJelly = isJelly,
    isInvisibleTex = false,
    priorityTier = priorityTier,
    distanceSq = distanceSq,
    targetMaxDimension = targetMaxDimension,
    highPriority = highPriority,
    colorSpace = colorSpace,
    allowCompactRgb565 = allowCompactRgb565,
    usage = usage,
    onPendingTexture = onPendingTexture,
)
