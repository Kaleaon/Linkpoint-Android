package app.linkpoint.viewer.ui.poser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import app.linkpoint.core.scene.FaceBlendshapeRetargeter
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceHeadEulerDeg
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Strictly on-device MediaPipe Tasks Vision [FaceLandmarker] bridge for Avatar Poser Studio.
 *
 * Extracts 52 ARKit-compatible blendshape weights and 3D head orientation from live CameraX
 * frames or picked portrait photos. No camera frames, bitmaps, or facial landmarks are ever
 * cached to disk or transmitted over the network.
 */
object FaceCaptureBridge {

    const val DEFAULT_MODEL_ASSET_PATH = "face_landmarker.task"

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

    /** Create a streaming on-device MediaPipe [FaceLandmarker] for CameraX `ImageAnalysis`. */
    fun createStreamLandmarker(
        context: Context,
        onFrame: (FaceCaptureFrame?) -> Unit,
        onError: (Throwable) -> Unit,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    ): Result<FaceLandmarker> = runCatching {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(modelAssetPath)
            .build()
        val options = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.5f)
            .setMinFacePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .setResultListener { result, _ ->
                onFrame(mapFaceLandmarkerResult(result))
            }
            .setErrorListener { err ->
                onError(err)
            }
            .build()
        FaceLandmarker.createFromOptions(context, options)
    }

    /** Process a single CameraX [ImageProxy] frame on-device and always close [imageProxy]. */
    fun processImageProxy(
        landmarker: FaceLandmarker,
        imageProxy: ImageProxy,
        onError: (Throwable) -> Unit,
    ) {
        try {
            val rawBitmap = imageProxy.toBitmap()
            val rotation = imageProxy.imageInfo.rotationDegrees
            val bitmap = rotateIfNeeded(rawBitmap, rotation)
            val mpImage = BitmapImageBuilder(bitmap).build()
            landmarker.detectAsync(mpImage, SystemClock.uptimeMillis())
        } catch (err: Throwable) {
            onError(err)
        } finally {
            imageProxy.close()
        }
    }

    /** Detect 52 facial blendshapes and head orientation on-device from a picked photo [uri]. */
    suspend fun detectFaceFromUri(
        context: Context,
        uri: Uri,
        modelAssetPath: String = DEFAULT_MODEL_ASSET_PATH,
    ): Result<FaceCaptureFrame?> = withContext(Dispatchers.IO) {
        try {
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return@withContext Result.failure(IllegalArgumentException("Could not decode selected photo."))
            val argb = if (decoded.config == Bitmap.Config.ARGB_8888) {
                decoded
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, false)
            }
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
                val result = landmarker.detect(mpImage)
                Result.success(mapFaceLandmarkerResult(result))
            } finally {
                landmarker.close()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    private fun rotateIfNeeded(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply {
            val _ = postRotate(rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
