package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

abstract class SharedTextureCacheCoordinatorTestBase {
    protected data class FakeHandle(
        val handleId: Int,
        val isPreview: Boolean,
        val width: Int,
        val height: Int,
        val targetMaxDimension: Int = maxOf(width, height),
        val requiresShaderSrgbDecode: Boolean = false,
        val hasAlpha: Boolean? = null,
    )

    protected data class DestroyEvent(
        val kind: String,
        val id: UUID?,
        val oldHandle: FakeHandle,
        val replacement: FakeHandle? = null,
    )

    protected open class FakeBackend(
        private val supportedFormats: Set<TexturePixelFormat> = setOf(TexturePixelFormat.RGBA8),
    ) : TextureCacheBackend<FakeHandle> {
        private val nextId = AtomicInteger(1)
        var failNextUpload: Boolean = false
        var failNextMediaCreate: Boolean = false
        val destroyEvents = ArrayList<DestroyEvent>()
        val mediaSubRectUploads = ArrayList<Pair<FakeHandle, MediaFrame>>()

        override fun isPreviewMip(texture: FakeHandle): Boolean = texture.isPreview

        override fun targetMaxDimension(texture: FakeHandle): Int = texture.targetMaxDimension

        override fun hasAlpha(texture: FakeHandle): Boolean? = texture.hasAlpha

        override fun supportsFormat(format: TexturePixelFormat): Boolean = format in supportedFormats

        override fun isValid(texture: FakeHandle): Boolean = texture.handleId != 0

        override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

        override fun upload(
            id: UUID,
            data: TextureData,
            entry: SharedTextureEntry?,
        ): FakeHandle {
            if (failNextUpload) {
                failNextUpload = false
                return FakeHandle(0, data.isPreviewMip, data.width, data.height, data.targetMaxDimension)
            }
            return FakeHandle(nextId.getAndIncrement(), data.isPreviewMip, data.width, data.height, data.targetMaxDimension)
        }

        override fun createMediaTexture(
            width: Int,
            height: Int,
            backgroundColorArgb: Int,
        ): FakeHandle {
            if (failNextMediaCreate) {
                failNextMediaCreate = false
                return FakeHandle(0, isPreview = false, width = width, height = height)
            }
            return FakeHandle(nextId.getAndIncrement(), isPreview = false, width = width, height = height)
        }

        override fun uploadMediaSubRect(
            texture: FakeHandle,
            frame: MediaFrame,
        ) {
            mediaSubRectUploads += texture to frame
        }

        override fun destroyPromotedPreview(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("promoted", id, oldTexture, replacement)
        }

        override fun destroyReplacedMedia(
            id: UUID,
            oldTexture: FakeHandle,
            replacement: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("replaced_media", id, oldTexture, replacement)
        }

        override fun destroyPrunedMedia(
            id: UUID,
            oldTexture: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("pruned_media", id, oldTexture)
        }

        override fun destroyEvictedTexture(
            id: UUID,
            oldTexture: FakeHandle,
        ) {
            destroyEvents += DestroyEvent("evicted", id, oldTexture)
        }

        override fun destroyOnTeardown(texture: FakeHandle) {
            destroyEvents += DestroyEvent("teardown", null, texture)
        }
    }

    protected fun gatedHttp(
        gate: CompletableDeferred<HttpResponse>,
        onGet: ((String) -> Unit)? = null,
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            onGet?.invoke(url)
            return gate.await()
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = gate.await()
    }

    protected fun dummyHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    protected fun sampleTexture(
        size: Int,
        isPreviewMip: Boolean = false,
        targetMaxDimension: Int = size,
        pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
        hasAlpha: Boolean = false,
    ): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = hasAlpha,
        levels = listOf(ByteArray(pixelFormat.mipLevelBytes(size, size).toInt()) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = isPreviewMip,
        targetMaxDimension = targetMaxDimension,
        pixelFormat = pixelFormat,
    )

    protected fun mediaFrame(
        width: Int,
        height: Int,
    ): MediaFrame = MediaFrame(
        textureWidth = width,
        textureHeight = height,
        dirtyX = 0,
        dirtyY = 0,
        dirtyWidth = width,
        dirtyHeight = height,
        rgba = ByteArray(width * height * 4) { 0x40 },
    )
}
