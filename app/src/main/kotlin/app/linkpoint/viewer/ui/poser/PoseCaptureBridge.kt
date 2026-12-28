package app.linkpoint.viewer.ui.poser

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.exifinterface.media.ExifInterface
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.Landmark
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicLong

/**
 * Raised when the on-demand MediaPipe `pose_landmarker.task` model is not present in local
 * storage or app assets.
 */
class PoseModelUnavailableException(
    val modelPath: String,
    cause: Throwable? = null,
) : IOException(
    "Pose model ($modelPath) is not installed locally. Download or provision it to use body pose capture; manual bone posing remains available.",
    cause,
)

/**
 * Strictly on-device MediaPipe Tasks Vision [PoseLandmarker] bridge for Avatar Poser Studio.
 *
 * Camera frames and picked photos are processed locally via MediaPipe's BlazePose landmarker;
 * no camera images or pose landmarks are ever cached to disk or transmitted over the network.
 */
object PoseCaptureBridge {

    const val DEFAULT_MODEL_ASSET_PATH = "pose_landmarker.task"
    internal const val MAX_PHOTO_POSE_EDGE_PX = LiveCaptureBudget.STANDARD_MAX_PHOTO_EDGE_PX

    private val BLAZEPOSE_INDEX_TO_BODY_LANDMARK: List<Pair<Int, BodyLandmarkType>> = listOf(
        0 to BodyLandmarkType.NOSE,
        2 to BodyLandmarkType.LEFT_EYE,
        5 to BodyLandmarkType.RIGHT_EYE,
        7 to BodyLandmarkType.LEFT_EAR,
        8 to BodyLandmarkType.RIGHT_EAR,
        11 to BodyLandmarkType.LEFT_SHOULDER,
        12 to BodyLandmarkType.RIGHT_SHOULDER,
        13 to BodyLandmarkType.LEFT_ELBOW,
        14 to BodyLandmarkType.RIGHT_ELBOW,
        15 to BodyLandmarkType.LEFT_WRIST,
        16 to BodyLandmarkType.RIGHT_WRIST,
        17 to BodyLandmarkType.LEFT_PINKY,
        18 to BodyLandmarkType.RIGHT_PINKY,
        19 to BodyLandmarkType.LEFT_INDEX,
        20 to BodyLandmarkType.RIGHT_INDEX,
        21 to BodyLandmarkType.LEFT_THUMB,
        22 to BodyLandmarkType.RIGHT_THUMB,
        23 to BodyLandmarkType.LEFT_HIP,
        24 to BodyLandmarkType.RIGHT_HIP,
        25 to BodyLandmarkType.LEFT_KNEE,
        26 to BodyLandmarkType.RIGHT_KNEE,
        27 to BodyLandmarkType.LEFT_ANKLE,
        28 to BodyLandmarkType.RIGHT_ANKLE,
        29 to BodyLandmarkType.LEFT_HEEL,
        30 to BodyLandmarkType.RIGHT_HEEL,
        31 to BodyLandmarkType.LEFT_FOOT_INDEX,
        32 to BodyLandmarkType.RIGHT_FOOT_INDEX,
    )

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

    /**
     * Convert a MediaPipe [PoseLandmarkerResult] into pure-Kotlin [BodyLandmark3D] coordinates for
     * retargeting, preferring metric 3D [PoseLandmarkerResult.worldLandmarks] and falling back to
     * normalized 3D [PoseLandmarkerResult.landmarks].
     */
    fun mapPoseLandmarkerResult(result: PoseLandmarkerResult): Map<BodyLandmarkType, BodyLandmark3D> {
        val worldPose = result.worldLandmarks().firstOrNull()
        if (!worldPose.isNullOrEmpty()) {
            return mapWorldLandmarks(worldPose)
        }
        val normalizedPose = result.landmarks().firstOrNull()
        if (!normalizedPose.isNullOrEmpty()) {
            return mapNormalizedLandmarks(normalizedPose)
        }
        return emptyMap()
    }

    internal fun mapWorldLandmarks(landmarks: List<Landmark>): Map<BodyLandmarkType, BodyLandmark3D> {
        if (landmarks.isEmpty()) return emptyMap()
        val out = HashMap<BodyLandmarkType, BodyLandmark3D>(BLAZEPOSE_INDEX_TO_BODY_LANDMARK.size)
        for ((index, bodyType) in BLAZEPOSE_INDEX_TO_BODY_LANDMARK) {
            if (index >= landmarks.size) continue
            val lm = landmarks[index]
            out[bodyType] = BodyLandmark3D(
                x = lm.x(),
                y = lm.y(),
                z = lm.z(),
                visibility = lm.visibility().orElse(1f),
            )
        }
        return out
    }

    internal fun mapNormalizedLandmarks(
        landmarks: List<NormalizedLandmark>,
    ): Map<BodyLandmarkType, BodyLandmark3D> {
        if (landmarks.isEmpty()) return emptyMap()
        val out = HashMap<BodyLandmarkType, BodyLandmark3D>(BLAZEPOSE_INDEX_TO_BODY_LANDMARK.size)
        for ((index, bodyType) in BLAZEPOSE_INDEX_TO_BODY_LANDMARK) {
            if (index >= landmarks.size) continue
            val lm = landmarks[index]
            out[bodyType] = BodyLandmark3D(
                x = lm.x(),
                y = lm.y(),
                z = lm.z(),
                visibility = lm.visibility().orElse(1f),
            )
        }
        return out
    }

    internal fun buildModelBaseOptions(
        context: Context,
        modelPath: String,
    ): BaseOptions {
        val trimmed = modelPath.trim()
        if (trimmed.isEmpty()) {
            throw PoseModelUnavailableException(DEFAULT_MODEL_ASSET_PATH)
        }
        val localFile = resolveLocalModelFile(context, trimmed)
        if (localFile != null) {
            val buffer = loadModelFileToDirectBuffer(localFile, trimmed)
            return BaseOptions.builder()
                .setModelAssetBuffer(buffer)
                .build()
        }
        try {
            context.assets.open(trimmed).use { }
        } catch (e: IOException) {
            throw PoseModelUnavailableException(trimmed, e)
        }
        return BaseOptions.builder()
            .setModelAssetPath(trimmed)
            .build()
    }

    private fun resolveLocalModelFile(context: Context, modelPath: String): File? {
        val direct = File(modelPath)
        if (direct.isFile && direct.canRead()) {
            return direct
        }
        val appLocal = File(context.filesDir, modelPath)
        if (appLocal.isFile && appLocal.canRead()) {
            return appLocal
        }
        return null
    }

    private fun loadModelFileToDirectBuffer(file: File, modelPath: String): ByteBuffer {
        if (file.length() <= 0L) {
            throw PoseModelUnavailableException(modelPath)
        }
        return try {
            FileInputStream(file).channel.use { channel ->
                channel.map(FileChannel.MapMode.READ_ONLY, 0L, channel.size())
            }
        } catch (e: IOException) {
            throw PoseModelUnavailableException(modelPath, e)
        }
    }

    /** Create a synchronous [RunningMode.VIDEO] MediaPipe [PoseLandmarker] for CameraX `ImageAnalysis`. */
    fun createStreamLandmarker(
        context: Context,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    ): Result<PoseLandmarker> = try {
        val baseOptions = buildModelBaseOptions(context, modelAssetPath)
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputSegmentationMasks(false)
            .build()
        Result.success(PoseLandmarker.createFromOptions(context, options))
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Throwable) {
        Result.failure(err)
    }

    /**
     * Process a single CameraX [ImageProxy] frame synchronously on-device, reusing [frameBuffer]
     * when supplied (or recycling a one-shot frame bitmap otherwise) and closing both `MPImage`
     * and [imageProxy] deterministically.
     */
    fun processImageProxy(
        landmarker: PoseLandmarker,
        imageProxy: ImageProxy,
        onLandmarks: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
        onError: (Throwable) -> Unit,
        frameBuffer: FaceCaptureBridge.ReusableFrameBitmapBuffer? = null,
    ) {
        processImageProxyInternal(
            imageProxy = imageProxy,
            onLandmarks = onLandmarks,
            onError = onError,
            frameBuffer = frameBuffer,
            detectForVideo = { bitmap, rotationDegrees, timestampMs ->
                val mpImage = BitmapImageBuilder(bitmap).build()
                try {
                    val imageProcessingOptions = ImageProcessingOptions.builder()
                        .setRotationDegrees(rotationDegrees)
                        .build()
                    mapPoseLandmarkerResult(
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
        onLandmarks: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
        onError: (Throwable) -> Unit,
        timestampProvider: () -> Long = { nextVideoTimestampMs() },
        bitmapProvider: (ImageProxy) -> Bitmap = { it.toBitmap() },
        frameBuffer: FaceCaptureBridge.ReusableFrameBitmapBuffer? = null,
        detectForVideo: (bitmap: Bitmap, rotationDegrees: Int, timestampMs: Long) -> Map<BodyLandmarkType, BodyLandmark3D>,
    ) {
        var ownedBitmap: Bitmap? = null
        try {
            val rotation = imageProxy.imageInfo.rotationDegrees
            if (frameBuffer != null) {
                var detected = false
                var landmarks: Map<BodyLandmarkType, BodyLandmark3D> = emptyMap()
                val _ = frameBuffer.withFrameBitmap(
                    imageProxy = imageProxy,
                    fallbackBitmapProvider = bitmapProvider,
                ) { reusableBitmap ->
                    val timestampMs = timestampProvider()
                    landmarks = detectForVideo(reusableBitmap, rotation, timestampMs)
                    detected = true
                }
                if (detected) {
                    onLandmarks(landmarks)
                }
            } else {
                val frameBitmap = bitmapProvider(imageProxy)
                ownedBitmap = frameBitmap
                val timestampMs = timestampProvider()
                val landmarks = detectForVideo(frameBitmap, rotation, timestampMs)
                onLandmarks(landmarks)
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

    /** Map an [ExifInterface] orientation constant to clockwise rotation degrees. */
    internal fun exifOrientationToRotationDegrees(orientation: Int): Int = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_TRANSPOSE,
        -> 90

        ExifInterface.ORIENTATION_ROTATE_180 -> 180

        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSVERSE,
        -> 270

        else -> 0
    }

    /** Read EXIF orientation from [uri] and return clockwise rotation degrees (`0`, `90`, `180`, `270`). */
    internal fun readExifRotationDegrees(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Int = try {
        contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            exifOrientationToRotationDegrees(orientation)
        } ?: 0
    } catch (_: IOException) {
        0
    } catch (_: SecurityException) {
        0
    } catch (_: IllegalArgumentException) {
        0
    }

    /** Detect 3D body landmarks on-device from a user-selected photo [uri]. */
    suspend fun detectPoseFromUri(
        context: Context,
        uri: Uri,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
        maxEdgePx: Int = MAX_PHOTO_POSE_EDGE_PX,
    ): Result<Map<BodyLandmarkType, BodyLandmark3D>> = detectPoseFromUriInternal(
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

    internal suspend fun detectPoseFromUriInternal(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = MAX_PHOTO_POSE_EDGE_PX,
        decodeBitmap: () -> Bitmap? = {
            FaceCaptureBridge.decodePhotoBitmap(context.contentResolver, uri, maxEdgePx = maxEdgePx)
        },
        copyToArgb8888: (Bitmap) -> Bitmap? = { it.copy(Bitmap.Config.ARGB_8888, false) },
        detectBitmap: suspend (Bitmap) -> Map<BodyLandmarkType, BodyLandmark3D>,
    ): Result<Map<BodyLandmarkType, BodyLandmark3D>> = withContext(Dispatchers.IO) {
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
    ): Map<BodyLandmarkType, BodyLandmark3D> {
        val baseOptions = buildModelBaseOptions(context, modelAssetPath)
        val options = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setOutputSegmentationMasks(false)
            .build()
        val landmarker = PoseLandmarker.createFromOptions(context, options)
        try {
            val mpImage = BitmapImageBuilder(argb).build()
            try {
                val result = landmarker.detect(mpImage)
                return mapPoseLandmarkerResult(result)
            } finally {
                mpImage.close()
            }
        } finally {
            landmarker.close()
        }
    }
}
