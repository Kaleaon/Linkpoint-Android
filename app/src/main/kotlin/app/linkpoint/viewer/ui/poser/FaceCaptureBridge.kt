package app.linkpoint.viewer.ui.poser

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.net.Uri
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap
import app.linkpoint.core.scene.FaceBlendshapeRetargeter
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import app.linkpoint.viewer.BoundedBitmapDecoder
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * Strictly on-device MediaPipe Tasks Vision [FaceLandmarker] bridge for Avatar Poser Studio.
 *
 * Extracts 52 ARKit-compatible blendshape weights and 3D head orientation from live CameraX
 * frames or picked portrait photos. No camera frames, bitmaps, or facial landmarks are ever
 * cached to disk or transmitted over the network.
 */
object FaceCaptureBridge {

    const val DEFAULT_MODEL_ASSET_PATH = "face_landmarker.task"
    internal const val MAX_PHOTO_FACE_EDGE_PX = LiveCaptureBudget.STANDARD_MAX_PHOTO_EDGE_PX

    /**
     * Session-scoped reusable `ARGB_8888` frame buffer for live CameraX face tracking.
     *
     * Reallocates its backing [Bitmap] and scratch pixel buffer only when incoming frame
     * dimensions change, eliminating per-frame `ARGB_8888` bitmap churn, and recycles its
     * backing [Bitmap] deterministically on [close].
     */
    class ReusableFrameBitmapBuffer : AutoCloseable {
        private val lock = Any()
        private var bitmap: Bitmap? = null
        private var argbPixels: IntArray = IntArray(0)
        private var closed: Boolean = false

        internal val currentBitmapForTest: Bitmap?
            get() = synchronized(lock) { bitmap }

        internal val isClosed: Boolean
            get() = synchronized(lock) { closed }

        internal fun <R> withFrameBitmap(
            imageProxy: ImageProxy,
            fallbackBitmapProvider: (ImageProxy) -> Bitmap = { it.toBitmap() },
            block: (Bitmap) -> R,
        ): R? = synchronized(lock) {
            if (closed) return null
            val target = populateLocked(imageProxy, fallbackBitmapProvider)
            block(target)
        }

        override fun close() {
            synchronized(lock) {
                closed = true
                val existing = bitmap
                bitmap = null
                argbPixels = IntArray(0)
                if (existing != null && !existing.isRecycled) {
                    existing.recycle()
                }
            }
        }

        private fun populateLocked(
            imageProxy: ImageProxy,
            fallbackBitmapProvider: (ImageProxy) -> Bitmap,
        ): Bitmap {
            val width = imageProxy.width
            val height = imageProxy.height
            val planes = imageProxy.planes
            if (width > 0 && height > 0) {
                if (imageProxy.format == ImageFormat.YUV_420_888 && planes.size >= 3) {
                    if (tryConvertYuv420Locked(width, height, planes)) {
                        return requireNotNull(bitmap)
                    }
                } else if (imageProxy.format == PixelFormat.RGBA_8888 && planes.isNotEmpty()) {
                    if (tryCopyRgba8888Locked(width, height, planes[0])) {
                        return requireNotNull(bitmap)
                    }
                }
            }
            val temp = fallbackBitmapProvider(imageProxy)
            try {
                val target = ensureBitmapLocked(temp.width, temp.height)
                val pixels = ensurePixelsLocked(temp.width * temp.height)
                temp.getPixels(pixels, 0, temp.width, 0, 0, temp.width, temp.height)
                target.setPixels(pixels, 0, temp.width, 0, 0, temp.width, temp.height)
                return target
            } finally {
                if (temp !== bitmap && !temp.isRecycled) {
                    temp.recycle()
                }
            }
        }

        private fun tryConvertYuv420Locked(
            width: Int,
            height: Int,
            planes: Array<ImageProxy.PlaneProxy>,
        ): Boolean {
            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]
            val yBuf = yPlane.buffer.duplicate()
            val uBuf = uPlane.buffer.duplicate()
            val vBuf = vPlane.buffer.duplicate()
            val yBase = yBuf.position()
            val uBase = uBuf.position()
            val vBase = vBuf.position()
            val yRowStride = yPlane.rowStride
            val yPixelStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixelStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixelStride = vPlane.pixelStride
            val maxYIdx = yBase + (height - 1) * yRowStride + (width - 1) * yPixelStride
            val maxUvRow = (height - 1) shr 1
            val maxUvCol = (width - 1) shr 1
            val maxUIdx = uBase + maxUvRow * uRowStride + maxUvCol * uPixelStride
            val maxVIdx = vBase + maxUvRow * vRowStride + maxUvCol * vPixelStride
            if (maxYIdx >= yBuf.limit() || maxUIdx >= uBuf.limit() || maxVIdx >= vBuf.limit()) {
                return false
            }

            val target = ensureBitmapLocked(width, height)
            val pixels = ensurePixelsLocked(width * height)
            var dstIdx = 0
            for (row in 0 until height) {
                val yRowOffset = yBase + row * yRowStride
                val uvRow = row shr 1
                val uRowOffset = uBase + uvRow * uRowStride
                val vRowOffset = vBase + uvRow * vRowStride
                for (col in 0 until width) {
                    val y = yBuf.get(yRowOffset + col * yPixelStride).toInt() and 0xFF
                    val uvCol = col shr 1
                    val u = (uBuf.get(uRowOffset + uvCol * uPixelStride).toInt() and 0xFF) - 128
                    val v = (vBuf.get(vRowOffset + uvCol * vPixelStride).toInt() and 0xFF) - 128
                    val r = (y + ((1436 * v) shr 10)).coerceIn(0, 255)
                    val g = (y - ((352 * u + 731 * v) shr 10)).coerceIn(0, 255)
                    val b = (y + ((1815 * u) shr 10)).coerceIn(0, 255)
                    pixels[dstIdx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            target.setPixels(pixels, 0, width, 0, 0, width, height)
            return true
        }

        private fun tryCopyRgba8888Locked(
            width: Int,
            height: Int,
            plane: ImageProxy.PlaneProxy,
        ): Boolean {
            val buf = plane.buffer.duplicate()
            val base = buf.position()
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            if (pixelStride < 4) return false
            val maxIdx = base + (height - 1) * rowStride + (width - 1) * pixelStride + 3
            if (maxIdx >= buf.limit()) return false

            val target = ensureBitmapLocked(width, height)
            if (rowStride == width * 4 && pixelStride == 4) {
                target.copyPixelsFromBuffer(buf)
                return true
            }
            val pixels = ensurePixelsLocked(width * height)
            var dstIdx = 0
            for (row in 0 until height) {
                val rowOffset = base + row * rowStride
                for (col in 0 until width) {
                    val pxOffset = rowOffset + col * pixelStride
                    val r = buf.get(pxOffset).toInt() and 0xFF
                    val g = buf.get(pxOffset + 1).toInt() and 0xFF
                    val b = buf.get(pxOffset + 2).toInt() and 0xFF
                    val a = buf.get(pxOffset + 3).toInt() and 0xFF
                    pixels[dstIdx++] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            target.setPixels(pixels, 0, width, 0, 0, width, height)
            return true
        }

        private fun ensureBitmapLocked(width: Int, height: Int): Bitmap {
            val existing = bitmap
            if (
                existing != null &&
                !existing.isRecycled &&
                existing.width == width &&
                existing.height == height &&
                existing.config == Bitmap.Config.ARGB_8888
            ) {
                return existing
            }
            if (existing != null && !existing.isRecycled) {
                existing.recycle()
            }
            return createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                bitmap = it
            }
        }

        private fun ensurePixelsLocked(size: Int): IntArray {
            if (argbPixels.size != size) {
                argbPixels = IntArray(size)
            }
            return argbPixels
        }
    }

    private val lastVideoTimestampMs = AtomicLong(Long.MIN_VALUE)

    /**
     * Returns a strictly monotonically increasing non-negative timestamp in milliseconds for
     * MediaPipe [RunningMode.VIDEO] frames, preventing duplicate or non-increasing timestamps
     * from being rejected by `detectForVideo`.
     */
    internal fun nextVideoTimestampMs(nowMs: Long = SystemClock.uptimeMillis()): Long {
        val clampedNow = maxOf(0L, nowMs)
        return lastVideoTimestampMs.updateAndGet { prev ->
            if (prev == Long.MIN_VALUE) {
                clampedNow
            } else {
                maxOf(clampedNow, prev + 1L)
            }
        }
    }

    internal fun resetVideoTimestampForTest() {
        lastVideoTimestampMs.set(Long.MIN_VALUE)
    }

    /** Convert a MediaPipe [FaceLandmarkerResult] into a pure-Kotlin [FaceCaptureFrame]. */
    fun mapFaceLandmarkerResult(result: FaceLandmarkerResult): FaceCaptureFrame? {
        val blendshapeFaces = result.faceBlendshapes().orElse(null)
        val firstFace = blendshapeFaces?.firstOrNull() ?: return null
        if (firstFace.isEmpty()) return null

        val weights = HashMap<String, Float>(firstFace.size)
        for (category in firstFace) {
            val name = category.categoryName()
            if (!name.isNullOrEmpty()) {
                weights[name] = category.score()
            }
        }
        if (weights.isEmpty()) return null

        val matrix = result.facialTransformationMatrixes().orElse(null)?.firstOrNull()
        val headEuler = if (matrix != null) {
            FaceBlendshapeRetargeter.extractHeadEulerDeg(matrix)
        } else {
            FaceHeadEulerDeg.ZERO
        }
        return FaceCaptureFrame(
            blendshapes = weights,
            headEulerDeg = headEuler,
        )
    }

    /** Create a synchronous [RunningMode.VIDEO] MediaPipe [FaceLandmarker] for CameraX `ImageAnalysis`. */
    fun createStreamLandmarker(
        context: Context,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    ): Result<FaceLandmarker> = runCatching {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    /**
     * Process a single CameraX [ImageProxy] frame synchronously on-device, reusing [frameBuffer]
     * when supplied (or recycling a one-shot frame bitmap otherwise) and closing both `MPImage`
     * and [imageProxy] deterministically.
     */
    fun processImageProxy(
        landmarker: FaceLandmarker,
        imageProxy: ImageProxy,
        onFrame: (FaceCaptureFrame?) -> Unit,
        onError: (Throwable) -> Unit,
        frameBuffer: ReusableFrameBitmapBuffer? = null,
    ) {
        processImageProxyInternal(
            imageProxy = imageProxy,
            onFrame = onFrame,
            onError = onError,
            frameBuffer = frameBuffer,
            detectForVideo = { bitmap, rotationDegrees, timestampMs ->
                val mpImage = BitmapImageBuilder(bitmap).build()
                try {
                    val imageProcessingOptions = ImageProcessingOptions.builder()
                        .setRotationDegrees(rotationDegrees)
                        .build()
                    mapFaceLandmarkerResult(
                        landmarker.detectForVideo(mpImage, imageProcessingOptions, timestampMs),
                    )
                } finally {
                    mpImage.close()
                }
            },
        )
    }

    internal fun processImageProxyInternal(
        imageProxy: ImageProxy,
        onFrame: (FaceCaptureFrame?) -> Unit,
        onError: (Throwable) -> Unit,
        timestampProvider: () -> Long = { nextVideoTimestampMs() },
        bitmapProvider: (ImageProxy) -> Bitmap = { it.toBitmap() },
        frameBuffer: ReusableFrameBitmapBuffer? = null,
        detectForVideo: (bitmap: Bitmap, rotationDegrees: Int, timestampMs: Long) -> FaceCaptureFrame?,
    ) {
        var ownedBitmap: Bitmap? = null
        try {
            val rotation = imageProxy.imageInfo.rotationDegrees
            if (frameBuffer != null) {
                var detected = false
                var frame: FaceCaptureFrame? = null
                val _ = frameBuffer.withFrameBitmap(
                    imageProxy = imageProxy,
                    fallbackBitmapProvider = bitmapProvider,
                ) { reusableBitmap ->
                    val timestampMs = timestampProvider()
                    frame = detectForVideo(reusableBitmap, rotation, timestampMs)
                    detected = true
                }
                if (detected) {
                    onFrame(frame)
                }
            } else {
                val frameBitmap = bitmapProvider(imageProxy)
                ownedBitmap = frameBitmap
                val timestampMs = timestampProvider()
                val frame = detectForVideo(frameBitmap, rotation, timestampMs)
                onFrame(frame)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            onError(err)
        } finally {
            val toRecycle = ownedBitmap
            if (toRecycle != null && !toRecycle.isRecycled) {
                toRecycle.recycle()
            }
            imageProxy.close()
        }
    }

    /**
     * Decode a picked photo [uri] bounded to [maxEdgePx], ensure `ARGB_8888`,
     * and apply EXIF orientation rotation while recycling any superseded intermediate bitmaps.
     */
    internal fun decodePhotoBitmap(
        contentResolver: ContentResolver,
        uri: Uri,
        maxEdgePx: Int = MAX_PHOTO_FACE_EDGE_PX,
    ): Bitmap? {
        val decoded = BoundedBitmapDecoder.decodeUri(
            contentResolver = contentResolver,
            uri = uri,
            maxEdgePx = maxEdgePx,
            preferredConfig = Bitmap.Config.ARGB_8888,
        ) ?: return null
        var argb: Bitmap? = null
        var rotated: Bitmap? = null
        try {
            val resolvedArgb = if (decoded.config == Bitmap.Config.ARGB_8888) {
                decoded
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            }
            argb = resolvedArgb
            if (resolvedArgb !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            val rotationDegrees = PoseCaptureBridge.readExifRotationDegrees(
                contentResolver,
                uri,
            )
            val oriented = rotateIfNeeded(resolvedArgb, rotationDegrees)
            rotated = oriented
            return oriented
        } finally {
            val result = rotated
            val resolvedArgb = argb
            if (result == null) {
                if (resolvedArgb != null && resolvedArgb !== decoded && !resolvedArgb.isRecycled) {
                    resolvedArgb.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            } else {
                if (resolvedArgb != null && resolvedArgb !== result && !resolvedArgb.isRecycled) {
                    resolvedArgb.recycle()
                }
                if (decoded !== result && !decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        }
    }

    /** Detect 52 facial blendshapes and head orientation on-device from a picked photo [uri]. */
    suspend fun detectFaceFromUri(
        context: Context,
        uri: Uri,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
        maxEdgePx: Int = MAX_PHOTO_FACE_EDGE_PX,
    ): Result<FaceCaptureFrame?> = detectFaceFromUriInternal(
        context = context,
        uri = uri,
        maxEdgePx = maxEdgePx,
        detectBitmap = { argb ->
            detectWithImageLandmarker(
                context = context,
                argb = argb,
                modelAssetPath = modelAssetPath,
            )
        },
    )

    internal suspend fun detectFaceFromUriInternal(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = MAX_PHOTO_FACE_EDGE_PX,
        decodeBitmap: () -> Bitmap? = {
            decodePhotoBitmap(context.contentResolver, uri, maxEdgePx = maxEdgePx)
        },
        copyToArgb8888: (Bitmap) -> Bitmap? = { it.copy(Bitmap.Config.ARGB_8888, false) },
        detectBitmap: (Bitmap) -> FaceCaptureFrame?,
    ): Result<FaceCaptureFrame?> = withContext(Dispatchers.IO) {
        try {
            val decoded = decodeBitmap()
                ?: return@withContext Result.failure(IOException())
            var argb: Bitmap? = null
            try {
                val resolvedArgb = if (decoded.config == Bitmap.Config.ARGB_8888) {
                    decoded
                } else {
                    copyToArgb8888(decoded)
                        ?: return@withContext Result.failure(IOException())
                }
                argb = resolvedArgb
                Result.success(detectBitmap(resolvedArgb))
            } finally {
                val copiedArgb = argb
                if (copiedArgb != null && copiedArgb !== decoded && !copiedArgb.isRecycled) {
                    copiedArgb.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private fun detectWithImageLandmarker(
        context: Context,
        argb: Bitmap,
        modelAssetPath: String,
    ): FaceCaptureFrame? {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build()
        val landmarker = FaceLandmarker.createFromOptions(context, options)
        try {
            val mpImage = BitmapImageBuilder(argb).build()
            try {
                val result = landmarker.detect(mpImage)
                return mapFaceLandmarkerResult(result)
            } finally {
                mpImage.close()
            }
        } finally {
            landmarker.close()
        }
    }

    internal fun rotateIfNeeded(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        val normalized = ((rotationDegrees % 360) + 360) % 360
        if (normalized == 0) return bitmap
        val matrix = Matrix().apply {
            val _ = postRotate(normalized.toFloat())
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return rotated
    }
}
