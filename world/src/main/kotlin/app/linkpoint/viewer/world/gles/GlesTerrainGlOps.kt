package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.terrain.TerrainComposition
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun shouldApplyTerrainArrayAnisotropyOnCreate(
    levels: Int,
    anisotropy: Float,
): Boolean = levels > 1 &&
    anisotropy.isFinite() &&
    anisotropy > GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY

/** Low-level OpenGL ES 3.0 `GL_TEXTURE_2D_ARRAY` calls, injectable for pure-JVM testing. */
interface GlesTerrainArrayGlOps {
    fun createArrayTexture(
        dim: Int,
        levels: Int,
        srgb: Boolean,
        anisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    ): Int

    fun createCompressedArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
    ): Int = 0

    fun setArrayTextureAnisotropy(
        textureId: Int,
        anisotropy: Float,
    ) {}

    fun uploadSlice(
        textureId: Int,
        layer: Int,
        level: Int = 0,
        width: Int,
        height: Int = width,
        buffer: ByteBuffer,
    )

    fun uploadCompressedSlice(
        textureId: Int,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        internalFormat: Int,
        sizeInBytes: Int,
        buffer: ByteBuffer,
    ) {}

    fun generateMipmaps(textureId: Int)
    fun deleteTexture(textureId: Int)
}

internal inline fun createCheckedImmutableArrayTexture(
    genTexture: () -> Int,
    bindTexture: (Int) -> Unit,
    drainErrors: () -> Boolean,
    allocateStorage: () -> Unit,
    getError: () -> Int,
    configureParameters: () -> Unit,
    deleteTexture: (Int) -> Unit,
    glNoError: Int = GLES20.GL_NO_ERROR,
): Int {
    val texId = genTexture()
    if (texId == 0) return 0
    bindTexture(texId)
    if (!drainErrors()) {
        bindTexture(0)
        deleteTexture(texId)
        return 0
    }
    allocateStorage()
    val err = getError()
    if (err != glNoError) {
        val _ = drainErrors()
        bindTexture(0)
        deleteTexture(texId)
        return 0
    }
    configureParameters()
    bindTexture(0)
    return texId
}

internal object DefaultGlesTerrainArrayGlOps : GlesTerrainArrayGlOps {
    override fun createArrayTexture(
        dim: Int,
        levels: Int,
        srgb: Boolean,
        anisotropy: Float,
    ): Int = createImmutableArrayTexture(
        dim = dim,
        levels = levels,
        internalFormat = if (srgb) GLES30.GL_SRGB8_ALPHA8 else GLES30.GL_RGBA8,
        anisotropy = anisotropy,
    )

    override fun createCompressedArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float,
    ): Int = createImmutableArrayTexture(
        dim = dim,
        levels = levels,
        internalFormat = internalFormat,
        anisotropy = anisotropy,
    )

    private fun createImmutableArrayTexture(
        dim: Int,
        levels: Int,
        internalFormat: Int,
        anisotropy: Float,
    ): Int {
        val safeLevels = levels.coerceAtLeast(1)
        return createCheckedImmutableArrayTexture(
            genTexture = {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                ids[0]
            },
            bindTexture = { texId ->
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, texId)
            },
            drainErrors = { GlesPostBloomPass.drainGlErrors() },
            allocateStorage = {
                GLES30.glTexStorage3D(GLES30.GL_TEXTURE_2D_ARRAY, safeLevels, internalFormat, dim, dim, 4)
            },
            getError = GLES20::glGetError,
            configureParameters = {
                GLES20.glTexParameteri(
                    GLES30.GL_TEXTURE_2D_ARRAY,
                    GLES20.GL_TEXTURE_MIN_FILTER,
                    if (safeLevels > 1) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR,
                )
                GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
                GLES20.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
                if (shouldApplyTerrainArrayAnisotropyOnCreate(safeLevels, anisotropy)) {
                    GLES20.glTexParameterf(
                        GLES30.GL_TEXTURE_2D_ARRAY,
                        GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
                        anisotropy,
                    )
                }
            },
            deleteTexture = { texId ->
                GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
            },
        )
    }

    override fun setArrayTextureAnisotropy(
        textureId: Int,
        anisotropy: Float,
    ) {
        if (textureId == 0) return
        if (!anisotropy.isFinite() || anisotropy < GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glTexParameterf(
            GLES30.GL_TEXTURE_2D_ARRAY,
            GlesAnisotropyPolicy.GL_TEXTURE_MAX_ANISOTROPY_EXT,
            anisotropy,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun uploadSlice(
        textureId: Int,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
    ) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexSubImage3D(
            GLES30.GL_TEXTURE_2D_ARRAY,
            level,
            0,
            0,
            layer,
            width,
            height,
            1,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun uploadCompressedSlice(
        textureId: Int,
        layer: Int,
        level: Int,
        width: Int,
        height: Int,
        internalFormat: Int,
        sizeInBytes: Int,
        buffer: ByteBuffer,
    ) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES30.glCompressedTexSubImage3D(
            GLES30.GL_TEXTURE_2D_ARRAY,
            level,
            0,
            0,
            layer,
            width,
            height,
            1,
            internalFormat,
            sizeInBytes,
            buffer,
        )
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun generateMipmaps(textureId: Int) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, textureId)
        GLES20.glGenerateMipmap(GLES30.GL_TEXTURE_2D_ARRAY)
        GLES20.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
    }

    override fun deleteTexture(textureId: Int) {
        if (textureId == 0) return
        GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
    }
}

/** Low-level OpenGL ES `GL_LUMINANCE` terrain composition texture calls, injectable for pure-JVM testing. */
internal interface GlesTerrainCompositionGlOps {
    fun genTexture(): Int
    fun activeTexture0()
    fun bindTexture2d(textureId: Int)
    fun pixelStoreUnpackAlignment1()
    fun setLinearClampParameters()
    fun texImage2dLuminance(size: Int, buffer: ByteBuffer)
    fun texSubImage2dLuminance(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
    )
}

internal object DefaultGlesTerrainCompositionGlOps : GlesTerrainCompositionGlOps {
    override fun genTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        return ids[0]
    }

    override fun activeTexture0() {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }

    override fun bindTexture2d(textureId: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
    }

    override fun pixelStoreUnpackAlignment1() {
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
    }

    override fun setLinearClampParameters() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    override fun texImage2dLuminance(size: Int, buffer: ByteBuffer) {
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            size,
            size,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
    }

    override fun texSubImage2dLuminance(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
    ) {
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            x,
            y,
            width,
            height,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
    }
}

/**
 * Shared 1-byte `GL_LUMINANCE` terrain composition uploader used by both root and neighbor
 * regions. Preserves row-major unflipped byte order, supports incremental dirty-rect sub-uploads,
 * and isolates `GL_TEXTURE0` / `GL_TEXTURE_2D` bindings.
 */
internal inline fun uploadLuminanceCompositionTexture(
    currentTexId: Int,
    currentTexSize: Int,
    currentBuffer: ByteBuffer?,
    size: Int,
    bytes: ByteArray,
    rect: TerrainComposition.DirtyRect,
    fullUpload: Boolean,
    glOps: GlesTerrainCompositionGlOps = DefaultGlesTerrainCompositionGlOps,
    setTexId: (Int) -> Unit,
    setTexSize: (Int) -> Unit,
    setBuffer: (ByteBuffer) -> Unit,
): Boolean {
    if (size <= 0) return false
    val fullSampleCountLong = size.toLong() * size.toLong()
    if (fullSampleCountLong > Int.MAX_VALUE) return false
    if (
        rect.x < 0 ||
        rect.y < 0 ||
        rect.width <= 0 ||
        rect.height <= 0 ||
        rect.width > size - rect.x ||
        rect.height > size - rect.y
    ) {
        return false
    }
    val byteCount = rect.sampleCount
    if (bytes.size < byteCount) return false

    val needsAllocate = currentTexId == 0 || currentTexSize != size
    if (needsAllocate) {
        val coversFullTexture = rect.x == 0 && rect.y == 0 && rect.width == size && rect.height == size
        if (!fullUpload || !coversFullTexture) return false
    }

    var texId = currentTexId
    if (texId == 0) {
        texId = glOps.genTexture()
        if (texId == 0) return false
        setTexId(texId)
        setTexSize(0)
    }

    val buf =
        currentBuffer?.takeIf { it.capacity() >= byteCount }
            ?: ByteBuffer.allocateDirect(fullSampleCountLong.toInt()).order(ByteOrder.nativeOrder()).also(setBuffer)
    val _ = buf.clear()
    val _ = buf.put(bytes, 0, byteCount)
    val _ = buf.flip()

    glOps.activeTexture0()
    glOps.bindTexture2d(texId)
    glOps.pixelStoreUnpackAlignment1()
    if (needsAllocate) {
        glOps.setLinearClampParameters()
        glOps.texImage2dLuminance(size, buf)
        setTexSize(size)
    } else {
        glOps.texSubImage2dLuminance(rect.x, rect.y, rect.width, rect.height, buf)
    }
    glOps.bindTexture2d(0)
    return true
}
