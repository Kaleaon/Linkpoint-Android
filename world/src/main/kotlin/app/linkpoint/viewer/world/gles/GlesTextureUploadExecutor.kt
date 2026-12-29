package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.viewer.world.shared.PreparedFilamentTexture
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.nio.ByteBuffer
import java.util.UUID

internal fun GlesTextureCache.drainGlErrors() {
    var drained = 0
    while (drained < GlesTextureCache.MAX_GL_ERROR_DRAIN_COUNT && glOps.glGetError() != GLES20.GL_NO_ERROR) {
        drained++
    }
}

// Always drain stale GL errors before uploading, query glGetError after the upload, and drain
// any remaining queued errors on failure so broken handles are never published and errors do
// not leak across passes.
internal inline fun GlesTextureCache.runCheckedTextureUpload(
    texId: Int,
    restoreUnpackAlignment: Boolean = false,
    block: () -> Unit,
): Int {
    glOps.glActiveTexture(GLES20.GL_TEXTURE0)
    glOps.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
    return try {
        drainGlErrors()
        block()
        val err = glOps.glGetError()
        if (err != GLES20.GL_NO_ERROR) {
            drainGlErrors()
        }
        err
    } finally {
        if (restoreUnpackAlignment) {
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        }
        glOps.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
}

internal inline fun GlesTextureCache.stageToPboAndUpload(
    sizeBytes: Int,
    writePixels: (ByteBuffer) -> Unit,
    uploadFromBoundPbo: () -> Unit,
    uploadDirectCpu: () -> Unit,
) {
    if (!useEs3StorageAndPbo || sizeBytes <= 0) {
        uploadDirectCpu()
        return
    }
    val slot = pboRingCursor
    pboRingCursor = (pboRingCursor + 1) % pboIds.size
    var pboId = pboIds[slot]
    if (pboId == 0) {
        pboId = glOps.glGenBuffer()
        if (pboId == 0) {
            drainGlErrors()
            pboCpuFallbackCount++
            uploadDirectCpu()
            return
        }
        pboIds[slot] = pboId
    }
    glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, pboId)
    var pboBound = true
    try {
        glOps.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER, sizeBytes, null, GLES20.GL_STREAM_DRAW)
        pboCapacities[slot] = sizeBytes
        val mapped = glOps.glMapBufferRange(
            GLES30.GL_PIXEL_UNPACK_BUFFER,
            0,
            sizeBytes,
            GLES30.GL_MAP_WRITE_BIT or GLES30.GL_MAP_INVALIDATE_BUFFER_BIT,
        )
        if (mapped != null && mapped.capacity() >= sizeBytes) {
            val _ = mapped.clear()
            writePixels(mapped)
            val unmapped = glOps.glUnmapBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER)
            if (unmapped) {
                pboUploadCount++
                uploadFromBoundPbo()
                return
            }
        } else if (mapped != null) {
            val _ = glOps.glUnmapBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER)
        }
        glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        pboBound = false
        drainGlErrors()
        pboCpuFallbackCount++
        uploadDirectCpu()
    } finally {
        if (pboBound) {
            glOps.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER, 0)
        }
    }
}

internal inline fun GlesTextureCache.uploadSubImage2D(
    level: Int,
    xoffset: Int,
    yoffset: Int,
    width: Int,
    height: Int,
    format: Int,
    type: Int,
    sizeBytes: Int,
    writePixels: (ByteBuffer) -> Unit,
) {
    stageToPboAndUpload(
        sizeBytes = sizeBytes,
        writePixels = writePixels,
        uploadFromBoundPbo = {
            glOps.glTexSubImage2DOffset(
                GLES20.GL_TEXTURE_2D,
                level,
                xoffset,
                yoffset,
                width,
                height,
                format,
                type,
                0,
            )
        },
        uploadDirectCpu = {
            uploadPool.withScratch(sizeBytes) { buf ->
                writePixels(buf)
                glOps.glTexSubImage2D(
                    GLES20.GL_TEXTURE_2D,
                    level,
                    xoffset,
                    yoffset,
                    width,
                    height,
                    format,
                    type,
                    buf,
                )
            }
        },
    )
}

internal fun GlesTextureCache.uploadCompressedSubImage2D(
    level: Int,
    width: Int,
    height: Int,
    glFormat: Int,
    levelBytes: ByteArray,
) {
    stageToPboAndUpload(
        sizeBytes = levelBytes.size,
        writePixels = { buf ->
            val _ = buf.put(levelBytes).flip()
        },
        uploadFromBoundPbo = {
            glOps.glCompressedTexSubImage2DOffset(
                GLES20.GL_TEXTURE_2D,
                level,
                0,
                0,
                width,
                height,
                glFormat,
                levelBytes.size,
                0,
            )
        },
        uploadDirectCpu = {
            uploadPool.withScratch(levelBytes.size) { buf ->
                val _ = buf.put(levelBytes).flip()
                glOps.glCompressedTexSubImage2D(
                    GLES20.GL_TEXTURE_2D,
                    level,
                    0,
                    0,
                    width,
                    height,
                    glFormat,
                    levelBytes.size,
                    buf,
                )
            }
        },
    )
}

internal fun GlesTextureCache.releaseOversizedPbos() {
    for (i in pboIds.indices) {
        val id = pboIds[i]
        if (id != 0 && pboCapacities[i] > GlesTextureCache.PBO_RETAIN_THRESHOLD_BYTES) {
            glOps.glDeleteBuffer(id)
            pboIds[i] = 0
            pboCapacities[i] = 0
        }
    }
}

internal fun GlesTextureCache.destroyPbos() {
    for (i in pboIds.indices) {
        val id = pboIds[i]
        if (id != 0) {
            glOps.glDeleteBuffer(id)
            pboIds[i] = 0
            pboCapacities[i] = 0
        }
    }
    pboRingCursor = 0
}

internal fun GlesTextureCache.createGlMediaTexture(
    width: Int,
    height: Int,
    backgroundColorArgb: Int,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
): GlesTexture {
    val cap = effectiveMediaMaxDimension
    val safeW = width.coerceIn(1, cap)
    val safeH = height.coerceIn(1, cap)
    val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
    val internalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES20.GL_RGBA
    val sizedInternalFormat = if (useHardwareSrgb) GLES30.GL_SRGB8_ALPHA8 else GLES30.GL_RGBA8
    val override = createMediaTextureIdOverride
    val texId = if (override != null) {
        override(safeW, safeH, backgroundColorArgb)
    } else {
        val generated = glOps.glGenTexture()
        if (generated != 0) {
            val totalBytes = safeW * safeH * 4
            val uploadError = if (useEs3StorageAndPbo) {
                runCheckedTextureUpload(generated) {
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                    glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                    glOps.glTexStorage2D(GLES20.GL_TEXTURE_2D, 1, sizedInternalFormat, safeW, safeH)
                    uploadSubImage2D(
                        level = 0,
                        xoffset = 0,
                        yoffset = 0,
                        width = safeW,
                        height = safeH,
                        format = GLES20.GL_RGBA,
                        type = GLES20.GL_UNSIGNED_BYTE,
                        sizeBytes = totalBytes,
                        writePixels = { buf -> fillRgbaClearBuffer(buf, safeW, safeH, backgroundColorArgb) },
                    )
                }
            } else {
                uploadPool.withScratch(totalBytes) { buf ->
                    fillRgbaClearBuffer(buf, safeW, safeH, backgroundColorArgb)
                    runCheckedTextureUpload(generated) {
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                        glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                        glOps.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, internalFormat, safeW, safeH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    }
                }
            }
            if (uploadError != GLES20.GL_NO_ERROR) {
                deleteGlTexture(generated)
                0
            } else {
                generated
            }
        } else {
            0
        }
    }
    if (texId == 0) return GlesTexture(0, true, safeW, safeH)
    val created = GlesTexture(texId, hasAlpha = true, width = safeW, height = safeH, isTopDown = true, isSrgb = useHardwareSrgb)
    trackUploadedTextureMetadata(created)
    return created
}

internal fun GlesTextureCache.uploadTexture(
    id: UUID,
    d: TextureData,
    entry: SharedTextureEntry? = null,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
    allowCompactRgb565: Boolean = true,
): GlesTexture {
    if (d.width <= 0 || d.height <= 0) {
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    if (d.pixelFormat.isCompressed) {
        if (d.levels.isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        return uploadCompressedTexture(id, d, colorSpace)
    }
    if (d.pixelFormat == TexturePixelFormat.RG8 || (d.usage.isTangentNormalMap && d.isTopDown)) {
        if (d.levels.isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        return uploadNormalMipChainTexture(id, d)
    }

    val prepared = entry?.currentFilamentPrepared()
    val preparedUseRgb565 = shouldUseCompactRgb565(d, allowCompactRgb565, prepared)
    val effectiveColorSpace = effectivePreparedColorSpace(d, colorSpace)
    val preparedPlan = GlesTextureCache.planPreparedUncompressedUpload(
        data = d,
        prepared = prepared,
        useRgb565 = preparedUseRgb565,
        maxTextureSize = maxTextureSize,
        isEs3 = isEs3,
        allowGpuMipmapGeneration = allowGpuMipmapGeneration,
        colorSpace = effectiveColorSpace,
    )
    if (prepared != null && preparedPlan != null) {
        return uploadPreparedUncompressedTexture(
            id = id,
            d = d,
            prepared = prepared,
            plan = preparedPlan,
            colorSpace = effectiveColorSpace,
        )
    }
    if (d.levels.isEmpty() && GlesTextureCache.canFallbackToLosslessPreparedRgbaLevel0(d, prepared, preparedUseRgb565)) {
        val fallbackRgba = GlesTextureCache.extractLosslessPreparedRgbaLevel0(d, prepared)
        if (fallbackRgba != null) {
            return uploadFallbackRgb565FromTopDownRgba(
                id = id,
                d = d,
                topDownRgbaLevel0 = fallbackRgba,
                colorSpace = effectiveColorSpace,
            )
        }
    }

    if (d.levels.isEmpty()) {
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    val texId = glOps.glGenTexture()
    if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

    // TextureOps stores rows bottom-up for legacy GL, matching OpenGL ES's bottom-left (0,0) UV origin.
    val clamped = clampTextureForUpload(d, maxTextureSize)
    val uploadW = clamped.width
    val uploadH = clamped.height
    val base = clamped.rgba
    val pot = GlesTextureCache.isPowerOfTwo(uploadW) && GlesTextureCache.isPowerOfTwo(uploadH)
    val canMipmap = allowGpuMipmapGeneration && (isEs3 || pot) && uploadW > 1 && uploadH > 1
    val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
    val useRgb565 = shouldUseCompactRgb565(d, allowCompactRgb565) && base.size == uploadW * uploadH * 4
    val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !useRgb565
    val internalFormat = when {
        useRgb565 -> GLES20.GL_RGB
        useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
        else -> GLES20.GL_RGBA
    }
    val sizedInternalFormat = when {
        useRgb565 -> GLES20.GL_RGB565
        useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
        else -> GLES30.GL_RGBA8
    }
    val pixelFormat = if (useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA
    val pixelType = if (useRgb565) GLES20.GL_UNSIGNED_SHORT_5_6_5 else GLES20.GL_UNSIGNED_BYTE
    val anisotropicEligible = canMipmap && wrapMode == GLES20.GL_REPEAT
    val payload = if (useRgb565) TextureOps.packRgb565(base, uploadW * uploadH) else base

    val uploadError = if (useEs3StorageAndPbo) {
        val storageLevels = if (canMipmap) GlesTextureCache.fullMipLevelCount(uploadW, uploadH) else 1
        runCheckedTextureUpload(texId, restoreUnpackAlignment = useRgb565) {
            glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (useRgb565) 2 else 1)
            glOps.glTexStorage2D(GLES20.GL_TEXTURE_2D, storageLevels, sizedInternalFormat, uploadW, uploadH)
            uploadSubImage2D(
                level = 0,
                xoffset = 0,
                yoffset = 0,
                width = uploadW,
                height = uploadH,
                format = pixelFormat,
                type = pixelType,
                sizeBytes = payload.size,
                writePixels = { buf ->
                    val _ = buf.put(payload).flip()
                },
            )
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            if (canMipmap) {
                glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            } else {
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            }
            if (anisotropicEligible && supportsAnisotropy) {
                glOps.glTexParameterf(
                    GLES20.GL_TEXTURE_2D,
                    GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                    currentAnisotropy,
                )
            }
        }
    } else {
        uploadPool.withScratch(payload.size) { buf ->
            val _ = buf.put(payload).flip()
            runCheckedTextureUpload(texId, restoreUnpackAlignment = useRgb565) {
                glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (useRgb565) 2 else 1)
                glOps.glTexImage2D(
                    GLES20.GL_TEXTURE_2D,
                    0,
                    internalFormat,
                    uploadW,
                    uploadH,
                    0,
                    pixelFormat,
                    pixelType,
                    buf,
                )
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
                glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                if (canMipmap) {
                    glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                } else {
                    glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                }
                if (anisotropicEligible && supportsAnisotropy) {
                    glOps.glTexParameterf(
                        GLES20.GL_TEXTURE_2D,
                        GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                        currentAnisotropy,
                    )
                }
            }
        }
    }
    if (uploadError != GLES20.GL_NO_ERROR) {
        deleteGlTexture(texId)
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    if (!d.isPreviewMip) {
        sharedPool?.consumeAfterGpuUpload(id)
    }
    return GlesTexture(
        glId = texId,
        hasAlpha = d.hasAlpha,
        width = uploadW,
        height = uploadH,
        isFullyTransparent = d.isFullyTransparent,
        isPreviewMip = d.isPreviewMip,
        targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
        isTopDown = false,
        isSrgb = useHardwareSrgb,
        isAnisotropicEligible = anisotropicEligible,
    )
}

internal fun GlesTextureCache.uploadPreparedUncompressedTexture(
    id: UUID,
    d: TextureData,
    prepared: PreparedFilamentTexture,
    plan: GlesPreparedUploadPlan,
    colorSpace: TextureColorSpace,
): GlesTexture {
    val texId = glOps.glGenTexture()
    if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

    val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB && !plan.useRgb565
    val internalFormat = when {
        plan.useRgb565 -> GLES20.GL_RGB
        useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
        else -> GLES20.GL_RGBA
    }
    val sizedInternalFormat = when {
        plan.useRgb565 -> GLES20.GL_RGB565
        useHardwareSrgb -> GLES30.GL_SRGB8_ALPHA8
        else -> GLES30.GL_RGBA8
    }
    val pixelFormat = if (plan.useRgb565) GLES20.GL_RGB else GLES20.GL_RGBA
    val pixelType = if (plan.useRgb565) GLES20.GL_UNSIGNED_SHORT_5_6_5 else GLES20.GL_UNSIGNED_BYTE
    val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GlesTextureCache.GL_REPEAT_ENUM

    val uploadError = runCheckedTextureUpload(texId, restoreUnpackAlignment = plan.useRgb565) {
        glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, if (plan.useRgb565) 2 else 1)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        if (isEs3 && plan.maxLevelToSet != null) {
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
        }
        if (useEs3StorageAndPbo) {
            val storageLevels = if (plan.generateGpuMipmaps) {
                GlesTextureCache.fullMipLevelCount(plan.uploadWidth, plan.uploadHeight)
            } else {
                plan.levelsToUpload
            }
            glOps.glTexStorage2D(
                GLES20.GL_TEXTURE_2D,
                storageLevels,
                sizedInternalFormat,
                plan.uploadWidth,
                plan.uploadHeight,
            )
        }
        var mipW = plan.uploadWidth
        var mipH = plan.uploadHeight
        for (dstLevel in 0 until plan.levelsToUpload) {
            val levelBytes = prepared.levels[plan.startLevel + dstLevel]
            if (useEs3StorageAndPbo) {
                uploadSubImage2D(
                    level = dstLevel,
                    xoffset = 0,
                    yoffset = 0,
                    width = mipW,
                    height = mipH,
                    format = pixelFormat,
                    type = pixelType,
                    sizeBytes = levelBytes.size,
                    writePixels = { buf ->
                        val _ = buf.put(levelBytes).flip()
                    },
                )
            } else {
                uploadPool.withScratch(levelBytes.size) { buf ->
                    val _ = buf.put(levelBytes).flip()
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        internalFormat,
                        mipW,
                        mipH,
                        0,
                        pixelFormat,
                        pixelType,
                        buf,
                    )
                }
            }
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
        if (plan.generateGpuMipmaps) {
            glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        }
        glOps.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        if (anisotropicEligible && supportsAnisotropy) {
            glOps.glTexParameterf(
                GLES20.GL_TEXTURE_2D,
                GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                currentAnisotropy,
            )
        }
    }
    if (uploadError != GLES20.GL_NO_ERROR) {
        deleteGlTexture(texId)
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    if (!d.isPreviewMip) {
        sharedPool?.consumeAfterGpuUpload(id)
    }
    return GlesTexture(
        glId = texId,
        hasAlpha = d.hasAlpha,
        width = plan.uploadWidth,
        height = plan.uploadHeight,
        isFullyTransparent = d.isFullyTransparent,
        isPreviewMip = d.isPreviewMip,
        targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
        isTopDown = true,
        isSrgb = useHardwareSrgb,
        isAnisotropicEligible = anisotropicEligible,
    )
}

/**
 * Fallback upload when `preferCompactOpaqueRgb565` toggled from `false` to `true` on a
 * stripped pool entry that still holds lossless top-down `RGBA8` level-0 pixels. Packs to
 * `RGB565` (building a CPU sRGB mip chain when an sRGB slot requires mipmaps) without
 * triggering a JPEG2000 re-decode.
 */
internal fun GlesTextureCache.uploadFallbackRgb565FromTopDownRgba(
    id: UUID,
    d: TextureData,
    topDownRgbaLevel0: ByteArray,
    colorSpace: TextureColorSpace,
): GlesTexture {
    val clamped = clampTextureForUpload(
        TextureData(
            width = d.width,
            height = d.height,
            hasAlpha = d.hasAlpha,
            levels = listOf(topDownRgbaLevel0),
            isFullyTransparent = d.isFullyTransparent,
            isPreviewMip = d.isPreviewMip,
            targetMaxDimension = d.targetMaxDimension,
            pixelFormat = d.pixelFormat,
            usage = d.usage,
            isTopDown = true,
        ),
        maxTextureSize,
    )
    val uploadW = clamped.width
    val uploadH = clamped.height
    val base = clamped.rgba
    val pot = GlesTextureCache.isPowerOfTwo(uploadW) && GlesTextureCache.isPowerOfTwo(uploadH)
    val expectedFull = GlesTextureCache.fullMipLevelCount(uploadW, uploadH)
    val wrapMode = if (isEs3 || pot) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
    val canMipmap = (isEs3 || pot) && expectedFull > 1
    val useCpuSrgbMipChain = colorSpace == TextureColorSpace.SRGB && canMipmap
    val levelsToUpload: List<ByteArray>
    val generateGpuMipmaps: Boolean
    val useMipmapFilter: Boolean
    if (useCpuSrgbMipChain) {
        levelsToUpload = TextureOps.buildSrgbMipChain(
            rgba = base,
            w = uploadW,
            h = uploadH,
            flipSourceVertically = false,
            packRgb565 = true,
        )
        if (levelsToUpload.isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        generateGpuMipmaps = false
        useMipmapFilter = levelsToUpload.size > 1
    } else {
        val packed = TextureOps.packRgb565NativeOrder(base, uploadW * uploadH)
        if (packed.size != uploadW * uploadH * 2) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
        levelsToUpload = listOf(packed)
        generateGpuMipmaps = allowGpuMipmapGeneration && canMipmap
        useMipmapFilter = generateGpuMipmaps
    }

    val texId = glOps.glGenTexture()
    if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    val anisotropicEligible = useMipmapFilter && wrapMode == GLES20.GL_REPEAT

    val uploadError = runCheckedTextureUpload(texId, restoreUnpackAlignment = true) {
        glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 2)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        if (useEs3StorageAndPbo) {
            val storageLevels = if (generateGpuMipmaps) {
                GlesTextureCache.fullMipLevelCount(uploadW, uploadH)
            } else {
                levelsToUpload.size
            }
            glOps.glTexStorage2D(
                GLES20.GL_TEXTURE_2D,
                storageLevels,
                GLES20.GL_RGB565,
                uploadW,
                uploadH,
            )
        }
        var mipW = uploadW
        var mipH = uploadH
        for (dstLevel in levelsToUpload.indices) {
            val levelBytes = levelsToUpload[dstLevel]
            if (useEs3StorageAndPbo) {
                uploadSubImage2D(
                    level = dstLevel,
                    xoffset = 0,
                    yoffset = 0,
                    width = mipW,
                    height = mipH,
                    format = GLES20.GL_RGB,
                    type = GLES20.GL_UNSIGNED_SHORT_5_6_5,
                    sizeBytes = levelBytes.size,
                    writePixels = { buf ->
                        val _ = buf.put(levelBytes).flip()
                    },
                )
            } else {
                uploadPool.withScratch(levelBytes.size) { buf ->
                    val _ = buf.put(levelBytes).flip()
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        GLES20.GL_RGB,
                        mipW,
                        mipH,
                        0,
                        GLES20.GL_RGB,
                        GLES20.GL_UNSIGNED_SHORT_5_6_5,
                        buf,
                    )
                }
            }
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
        if (generateGpuMipmaps) {
            glOps.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        }
        glOps.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        if (anisotropicEligible && supportsAnisotropy) {
            glOps.glTexParameterf(
                GLES20.GL_TEXTURE_2D,
                GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                currentAnisotropy,
            )
        }
    }
    if (uploadError != GLES20.GL_NO_ERROR) {
        deleteGlTexture(texId)
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    if (!d.isPreviewMip) {
        sharedPool?.consumeAfterGpuUpload(id)
    }
    return GlesTexture(
        glId = texId,
        hasAlpha = d.hasAlpha,
        width = uploadW,
        height = uploadH,
        isFullyTransparent = d.isFullyTransparent,
        isPreviewMip = d.isPreviewMip,
        targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
        isTopDown = true,
        isSrgb = false,
        isAnisotropicEligible = anisotropicEligible,
    )
}

internal fun GlesTextureCache.uploadNormalMipChainTexture(
    id: UUID,
    d: TextureData,
): GlesTexture {
    val plan = GlesTextureCache.planNormalMipChainUpload(
        data = d,
        maxTextureSize = maxTextureSize,
        isEs3 = isEs3,
    ) ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    val texId = glOps.glGenTexture()
    if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

    val internalFormat = when {
        plan.isRg8 -> GLES30.GL_RG8
        isEs3 -> GLES30.GL_RGBA8
        else -> GLES20.GL_RGBA
    }
    val pixelFormat = if (plan.isRg8) GLES30.GL_RG else GLES20.GL_RGBA
    val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GlesTextureCache.GL_REPEAT_ENUM

    val uploadError = runCheckedTextureUpload(texId) {
        // Pre-renormalized top-down normal mip chain (RG8 for opaque normals, RGBA8 for
        // alpha-bearing legacy specular glossiness normals). Upload every mip level directly
        // without glGenerateMipmap so hardware box filtering never corrupts unit-length normals.
        glOps.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glOps.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        if (anisotropicEligible && supportsAnisotropy) {
            glOps.glTexParameterf(
                GLES20.GL_TEXTURE_2D,
                GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                currentAnisotropy,
            )
        }
        if (isEs3 && plan.maxLevelToSet != null) {
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
        }
        if (useEs3StorageAndPbo) {
            glOps.glTexStorage2D(
                GLES20.GL_TEXTURE_2D,
                plan.levelsToUpload,
                internalFormat,
                plan.uploadWidth,
                plan.uploadHeight,
            )
        }
        var mipW = plan.uploadWidth
        var mipH = plan.uploadHeight
        for (dstLevel in 0 until plan.levelsToUpload) {
            val levelBytes = d.levels[plan.startLevel + dstLevel]
            if (useEs3StorageAndPbo) {
                uploadSubImage2D(
                    level = dstLevel,
                    xoffset = 0,
                    yoffset = 0,
                    width = mipW,
                    height = mipH,
                    format = pixelFormat,
                    type = GLES20.GL_UNSIGNED_BYTE,
                    sizeBytes = levelBytes.size,
                    writePixels = { buf ->
                        val _ = buf.put(levelBytes).flip()
                    },
                )
            } else {
                uploadPool.withScratch(levelBytes.size) { buf ->
                    val _ = buf.put(levelBytes).flip()
                    glOps.glTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        internalFormat,
                        mipW,
                        mipH,
                        0,
                        pixelFormat,
                        GLES20.GL_UNSIGNED_BYTE,
                        buf,
                    )
                }
            }
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
    }
    if (uploadError != GLES20.GL_NO_ERROR) {
        deleteGlTexture(texId)
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    if (d.isTopDown) {
        val _ = topDownGlIds.add(texId)
    }
    if (!d.isPreviewMip) {
        sharedPool?.consumeAfterGpuUpload(id)
    }
    return GlesTexture(
        glId = texId,
        hasAlpha = d.hasAlpha,
        width = plan.uploadWidth,
        height = plan.uploadHeight,
        isFullyTransparent = d.isFullyTransparent,
        isPreviewMip = d.isPreviewMip,
        targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
        isTopDown = d.isTopDown,
        isSrgb = false,
        isAnisotropicEligible = anisotropicEligible,
    )
}

internal fun GlesTextureCache.uploadCompressedTexture(
    id: UUID,
    d: TextureData,
    colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
): GlesTexture {
    if (!GlesTextureCache.supportsFormat(compressionProfile, d.pixelFormat, isEs3 = isEs3)) {
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    val useHardwareSrgb = isEs3 && colorSpace == TextureColorSpace.SRGB
    val glFormat = GlesTextureCompressionPolicy.glCompressedInternalFormat(
        format = d.pixelFormat,
        colorSpace = colorSpace,
        isEs3 = isEs3,
    )
        ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    val plan = GlesTextureCache.planCompressedUpload(d.width, d.height, d.levels.size, isEs3, maxTextureSize)
        ?: return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    for (dstLevel in 0 until plan.levelsToUpload) {
        if (d.levels[plan.startLevel + dstLevel].isEmpty()) {
            return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
        }
    }
    val texId = glOps.glGenTexture()
    if (texId == 0) return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)

    val anisotropicEligible = plan.useMipmapFilter && plan.wrapMode == GlesTextureCache.GL_REPEAT_ENUM
    val uploadError = runCheckedTextureUpload(texId) {
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, plan.wrapMode)
        glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        glOps.glTexParameteri(
            GLES20.GL_TEXTURE_2D,
            GLES20.GL_TEXTURE_MIN_FILTER,
            if (plan.useMipmapFilter) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
        )
        if (anisotropicEligible && supportsAnisotropy) {
            glOps.glTexParameterf(
                GLES20.GL_TEXTURE_2D,
                GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                currentAnisotropy,
            )
        }
        if (isEs3 && plan.maxLevelToSet != null) {
            glOps.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, plan.maxLevelToSet)
        }
        if (useEs3StorageAndPbo) {
            glOps.glTexStorage2D(
                GLES20.GL_TEXTURE_2D,
                plan.levelsToUpload,
                glFormat,
                plan.uploadWidth,
                plan.uploadHeight,
            )
        }
        var mipW = plan.uploadWidth
        var mipH = plan.uploadHeight
        for (dstLevel in 0 until plan.levelsToUpload) {
            val levelBytes = d.levels[plan.startLevel + dstLevel]
            if (useEs3StorageAndPbo) {
                uploadCompressedSubImage2D(
                    level = dstLevel,
                    width = mipW,
                    height = mipH,
                    glFormat = glFormat,
                    levelBytes = levelBytes,
                )
            } else {
                uploadPool.withScratch(levelBytes.size) { buf ->
                    val _ = buf.put(levelBytes).flip()
                    glOps.glCompressedTexImage2D(
                        GLES20.GL_TEXTURE_2D,
                        dstLevel,
                        glFormat,
                        mipW,
                        mipH,
                        0,
                        levelBytes.size,
                        buf,
                    )
                }
            }
            mipW = (mipW / 2).coerceAtLeast(1)
            mipH = (mipH / 2).coerceAtLeast(1)
        }
    }
    if (uploadError != GLES20.GL_NO_ERROR) {
        deleteGlTexture(texId)
        return GlesTexture(0, d.hasAlpha, d.width, d.height, d.isFullyTransparent, d.isPreviewMip)
    }
    val _ = topDownGlIds.add(texId)
    if (!d.isPreviewMip) {
        sharedPool?.consumeAfterGpuUpload(id)
    }
    return GlesTexture(
        glId = texId,
        hasAlpha = d.hasAlpha,
        width = plan.uploadWidth,
        height = plan.uploadHeight,
        isFullyTransparent = d.isFullyTransparent,
        isPreviewMip = d.isPreviewMip,
        targetMaxDimension = minOf(d.targetMaxDimension, maxTextureSize),
        isTopDown = true,
        isSrgb = useHardwareSrgb,
        isAnisotropicEligible = anisotropicEligible,
    )
}

internal fun GlesTextureCache.createSolidTexture(
    r: Int,
    g: Int,
    b: Int,
    a: Int,
): Int {
    val ids = IntArray(1)
    GLES20.glGenTextures(1, ids, 0)
    val texId = ids[0]
    if (texId == 0) return 0
    uploadPool.withScratch(4) { buf ->
        buf
            .put(r.toByte())
            .put(g.toByte())
            .put(b.toByte())
            .put(a.toByte())
            .flip()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        try {
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        } finally {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
    }
    return texId
}
