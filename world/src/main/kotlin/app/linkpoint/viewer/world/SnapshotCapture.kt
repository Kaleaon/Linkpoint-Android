package app.linkpoint.viewer.world

import android.app.Activity
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.annotation.VisibleForTesting
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.EquirectangularStitcher
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.viewer.BoundedBitmapDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

/**
 * Captures 2D snapshots and 360-degree equirectangular panoramic snapshots (with Google Photo Sphere
 * `GPano` XMP metadata) from the Filament [SurfaceView] and saves them cleanly via [MediaStore]
 * into `Pictures/Linkpoint` (zero storage permissions required on Android 10+).
 */
object SnapshotCapture {

    const val MAX_ENDPOINT_THUMBNAIL_RAW_BYTES = 28 * 1024
    const val DEFAULT_THUMBNAIL_MAX_EDGE_PX = 320
    const val DEFAULT_THUMBNAIL_QUALITY = 58
    const val MIN_CUSTOM_DIMENSION_PX = 64
    const val MAX_CUSTOM_DIMENSION_CONSTRAINED_PX = 1920
    const val MAX_CUSTOM_DIMENSION_STANDARD_PX = 4096
    const val DEFAULT_CUSTOM_WIDTH_PX = 1920
    const val DEFAULT_CUSTOM_HEIGHT_PX = 1080
    internal const val DEFAULT_SLURL_Z = SnapshotSlurlFormatter.DEFAULT_SLURL_Z
    const val SHARED_SNAPSHOT_DIR_NAME = "shared"
    const val SHARED_SNAPSHOT_FILE_PREFIX = "snapshot_share_"
    const val DEFAULT_MAX_SHARED_SNAPSHOT_FILES = 10
    const val DEFAULT_MAX_SHARED_SNAPSHOT_AGE_MS = 24L * 60L * 60L * 1000L
    const val STICKER_MAX_DIMENSION: Int = 512
    const val MIN_CHROMA_KEY_TOLERANCE: Float = 0.05f
    const val MAX_CHROMA_KEY_TOLERANCE: Float = 0.65f
    const val DEFAULT_CHROMA_KEY_TOLERANCE: Float = 0.28f
    const val MIN_CHROMA_KEY_SOFTNESS: Float = 0.01f
    const val MAX_CHROMA_KEY_SOFTNESS: Float = 0.40f
    const val DEFAULT_CHROMA_KEY_SOFTNESS: Float = 0.12f
    const val DEFAULT_CHROMA_KEY_DESPILL: Float = 1.0f
    private val snapshotTimestampFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    fun buildSlurl(
        regionName: String?,
        x: Int? = null,
        y: Int? = null,
        z: Int? = null,
    ): String? = SnapshotMetadataPackager.buildSlurl(regionName, x, y, z)

    fun buildShareCaption(metadata: SnapshotMetadata?): String? = SnapshotMetadataPackager.buildShareCaption(metadata)

    fun buildSnapshotXmp(
        metadata: SnapshotMetadata?,
        gpanoWidth: Int? = null,
        gpanoHeight: Int? = null,
        headingDegrees: Float = 0f,
    ): String = SnapshotMetadataPackager.buildSnapshotXmp(metadata, gpanoWidth, gpanoHeight, headingDegrees)

    internal fun buildExifApp1Segment(metadata: SnapshotMetadata): ByteArray = SnapshotMetadataPackager.buildExifApp1Segment(metadata)

    fun injectJpegMetadata(
        jpegBytes: ByteArray,
        metadata: SnapshotMetadata?,
        gpanoWidth: Int? = null,
        gpanoHeight: Int? = null,
        headingDegrees: Float = 0f,
    ): ByteArray = SnapshotMetadataPackager.injectJpegMetadata(
        jpegBytes = jpegBytes,
        metadata = metadata,
        gpanoWidth = gpanoWidth,
        gpanoHeight = gpanoHeight,
        headingDegrees = headingDegrees,
    )

    fun packageMotionPhotoJpeg(
        jpegBytes: ByteArray,
        mp4Bytes: ByteArray,
        presentationTimestampUs: Long = -1L,
        metadata: SnapshotMetadata? = null,
    ): ByteArray = SnapshotMetadataPackager.packageMotionPhotoJpeg(
        jpegBytes = jpegBytes,
        mp4Bytes = mp4Bytes,
        presentationTimestampUs = presentationTimestampUs,
        metadata = metadata,
    )

    fun applyPostcardBadge(
        source: Bitmap,
        metadata: SnapshotMetadata?,
    ): Bitmap = SnapshotImageProcessing.applyPostcardBadge(source, metadata)

    fun keyChromaGreenPixels(
        pixels: IntArray,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ): IntArray = SnapshotImageProcessing.keyChromaGreenPixels(pixels, config)

    internal fun keyChromaGreenPixelsInPlace(
        pixels: IntArray,
        count: Int = pixels.size,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ) = SnapshotImageProcessing.keyChromaGreenPixelsInPlace(pixels, count, config)

    fun applyChromaKeyCutout(
        source: Bitmap,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ): Bitmap = SnapshotImageProcessing.applyChromaKeyCutout(source, config)

    fun resolveStaticWebpCompressFormat(
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Bitmap.CompressFormat = SnapshotImageProcessing.resolveStaticWebpCompressFormat(sdkInt)

    fun compressStaticWebpBitmap(
        encodeBitmap: Bitmap,
        quality: Int = 100,
        sdkInt: Int = Build.VERSION.SDK_INT,
        compressor: (Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean = { bmp, fmt, q, out ->
            bmp.compress(fmt, q, out)
        },
    ): ByteArray? = SnapshotImageProcessing.compressStaticWebpBitmap(encodeBitmap, quality, sdkInt, compressor)

    suspend fun renderStickerWebpBytes(
        bitmap: Bitmap,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.FIT,
        chromaKeyConfig: ChromaKeyConfig? = ChromaKeyConfig.DEFAULT,
        maxDimension: Int = STICKER_MAX_DIMENSION,
    ): ByteArray? = SnapshotImageProcessing.renderStickerWebpBytes(bitmap, framingMode, chromaKeyConfig, maxDimension)

    suspend fun renderSnapshotBytes(
        bitmap: Bitmap,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        metadata: SnapshotMetadata? = null,
        includePostcardBadge: Boolean = false,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        motionPhotoClip: ReplayMicroVideoClip? = null,
        severeThermalActive: Boolean = false,
        customSize: CustomSnapshotSize? = null,
        chromaKeyConfig: ChromaKeyConfig? = null,
        thermalProtectionActive: Boolean = false,
    ): ByteArray? = SnapshotImageProcessing.renderSnapshotBytes(
        bitmap = bitmap,
        format = format,
        resolution = resolution,
        framingMode = framingMode,
        metadata = metadata,
        includePostcardBadge = includePostcardBadge,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        motionPhotoClip = motionPhotoClip,
        severeThermalActive = severeThermalActive,
        customSize = customSize,
        chromaKeyConfig = chromaKeyConfig,
        thermalProtectionActive = thermalProtectionActive,
    )

    fun isUltraHdrSupported(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): Boolean = SnapshotImageProcessing.isUltraHdrSupported(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        sdkInt = sdkInt,
        thermalProtectionActive = thermalProtectionActive,
    )

    fun isMotionExportSupported(
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        severeThermalActive: Boolean = false,
    ): Boolean = SnapshotImageProcessing.isMotionExportSupported(
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        severeThermalActive = severeThermalActive,
    )

    fun allowedFormats(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): List<SnapshotFormat> = SnapshotImageProcessing.allowedFormats(
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        sdkInt = sdkInt,
        thermalProtectionActive = thermalProtectionActive,
    )

    fun clampFormatForDevice(
        format: SnapshotFormat,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): SnapshotFormat = SnapshotImageProcessing.clampFormatForDevice(
        format = format,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        sdkInt = sdkInt,
        thermalProtectionActive = thermalProtectionActive,
    )

    fun attachUltraHdrGainmap(
        sdrBitmap: Bitmap,
        hdrFrame: HdrLinearFrame,
    ): Boolean = SnapshotImageProcessing.attachUltraHdrGainmap(sdrBitmap, hdrFrame)

    fun extractSdrArgbPixelsForGainmap(sdrBitmap: Bitmap): Pair<IntArray, Boolean> = SnapshotImageProcessing.extractSdrArgbPixelsForGainmap(sdrBitmap)

    @VisibleForTesting
    var snapshotBitmapCompressorOverrideForTesting: ((Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean)?
        get() = SnapshotImageProcessing.snapshotBitmapCompressorOverrideForTesting
        set(value) {
            SnapshotImageProcessing.snapshotBitmapCompressorOverrideForTesting = value
        }

    fun compressSnapshotBitmap(
        encodeBitmap: Bitmap,
        effectiveFormat: SnapshotFormat,
        quality: Int,
        compressor: (Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean = { bmp, fmt, q, out ->
            bmp.compress(fmt, q, out)
        },
    ): ByteArray? = SnapshotImageProcessing.compressSnapshotBitmap(encodeBitmap, effectiveFormat, quality, compressor)

    fun allowedResolutions(deviceTier: DeviceTier): List<SnapshotResolution> = SnapshotImageProcessing.allowedResolutions(deviceTier)

    fun clampResolutionForTier(
        resolution: SnapshotResolution,
        deviceTier: DeviceTier,
    ): SnapshotResolution = SnapshotImageProcessing.clampResolutionForTier(resolution, deviceTier)

    fun maxCustomDimensionForTier(deviceTier: DeviceTier): Int = SnapshotImageProcessing.maxCustomDimensionForTier(deviceTier)

    fun clampCustomSizeForTier(
        customSize: CustomSnapshotSize,
        deviceTier: DeviceTier,
    ): CustomSnapshotSize = SnapshotImageProcessing.clampCustomSizeForTier(customSize, deviceTier)

    fun constrainCustomDimension(
        current: CustomSnapshotSize,
        editedWidth: Int? = null,
        editedHeight: Int? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): CustomSnapshotSize = SnapshotImageProcessing.constrainCustomDimension(
        current = current,
        editedWidth = editedWidth,
        editedHeight = editedHeight,
        deviceTier = deviceTier,
    )

    fun swapCustomOrientation(
        current: CustomSnapshotSize,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): CustomSnapshotSize = SnapshotImageProcessing.swapCustomOrientation(current, deviceTier)

    fun computeTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        resolution: SnapshotResolution,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): Pair<Int, Int> = SnapshotImageProcessing.computeTargetDimensions(srcWidth, srcHeight, resolution, deviceTier, customSize)

    fun computeJ2kUploadDimensions(
        srcWidth: Int,
        srcHeight: Int,
        resolution: SnapshotResolution,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): Pair<Int, Int> = SnapshotImageProcessing.computeJ2kUploadDimensions(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        resolution = resolution,
        maxDimension = maxDimension,
        deviceTier = deviceTier,
        customSize = customSize,
    )

    fun computeCenterCropRect(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): CropRect = SnapshotImageProcessing.computeCenterCropRect(srcWidth, srcHeight, targetWidth, targetHeight)

    fun computeFitPlacement(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): FitPlacement = SnapshotImageProcessing.computeFitPlacement(srcWidth, srcHeight, targetWidth, targetHeight)

    fun frameBitmap(
        source: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
        transparentLetterbox: Boolean = false,
    ): Bitmap = SnapshotImageProcessing.frameBitmap(source, resolution, framingMode, deviceTier, customSize, transparentLetterbox)

    fun frameBitmapToDimensions(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        transparentLetterbox: Boolean = false,
    ): Bitmap = SnapshotImageProcessing.frameBitmapToDimensions(source, targetWidth, targetHeight, framingMode, transparentLetterbox)

    fun encodeArgbPixelsToJ2c(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
    ): SnapshotJ2kPayload = SnapshotImageProcessing.encodeArgbPixelsToJ2c(pixels, width, height, maxDimension)

    suspend fun encodeBitmapToJ2c(
        bitmap: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): SnapshotJ2kPayload = SnapshotImageProcessing.encodeBitmapToJ2c(
        bitmap = bitmap,
        resolution = resolution,
        framingMode = framingMode,
        maxDimension = maxDimension,
        deviceTier = deviceTier,
        customSize = customSize,
    )

    suspend fun encodeBitmapForSocialUpload(
        bitmap: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        compressFormat: Bitmap.CompressFormat,
        quality: Int = 90,
        includePostcardBadge: Boolean = false,
        metadata: SnapshotMetadata? = null,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
        maxDimension: Int = 1920,
    ): ByteArray = SnapshotImageProcessing.encodeBitmapForSocialUpload(
        bitmap = bitmap,
        resolution = resolution,
        framingMode = framingMode,
        compressFormat = compressFormat,
        quality = quality,
        includePostcardBadge = includePostcardBadge,
        metadata = metadata,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        customSize = customSize,
        maxDimension = maxDimension,
    )

    suspend fun encodeJpegBytesToJ2c(
        jpegBytes: ByteArray,
        maxDimension: Int = 512,
    ): SnapshotJ2kPayload? = SnapshotImageProcessing.encodeJpegBytesToJ2c(jpegBytes, maxDimension)

    /**
     * Prune expired or excess temporary snapshot share files (`snapshot_share_*`) inside
     * `cacheDir/shared/` so repeated shares do not accumulate unbounded cache storage.
     * Unrelated files in `cacheDir/shared/` (such as calendar `.ics` exports) are preserved.
     */
    fun pruneSharedSnapshotCache(
        cacheDir: File,
        maxFiles: Int = DEFAULT_MAX_SHARED_SNAPSHOT_FILES,
        maxAgeMs: Long = DEFAULT_MAX_SHARED_SNAPSHOT_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val sharedDir = File(cacheDir, SHARED_SNAPSHOT_DIR_NAME)
        if (!sharedDir.isDirectory) return 0
        val candidates = sharedDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(SHARED_SNAPSHOT_FILE_PREFIX) }
            ?: return 0
        if (candidates.isEmpty()) return 0

        var deleted = 0
        val cutoff = nowMs - maxAgeMs.coerceAtLeast(0L)
        val remaining = mutableListOf<File>()
        for (file in candidates) {
            if (maxAgeMs >= 0L && file.lastModified() < cutoff) {
                if (file.delete()) deleted++
            } else {
                remaining += file
            }
        }
        val limit = maxFiles.coerceAtLeast(0)
        if (remaining.size > limit) {
            // Delete oldest files first
            remaining.sortBy { it.lastModified() }
            val excess = remaining.size - limit
            for (i in 0 until excess) {
                if (remaining[i].delete()) deleted++
            }
        }
        return deleted
    }

    /**
     * Save a static transparent WebP sticker (`image/webp`, up to `512 x 512`) to
     * `Pictures/Linkpoint` via [MediaStore]. Does NOT recycle [bitmap].
     */
    suspend fun saveStickerWebpToDevice(
        context: Context,
        bitmap: Bitmap,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.FIT,
        chromaKeyConfig: ChromaKeyConfig? = ChromaKeyConfig.DEFAULT,
        fileNamePrefix: String? = null,
        maxDimension: Int = STICKER_MAX_DIMENSION,
    ): String? {
        val webpBytes = renderStickerWebpBytes(
            bitmap = bitmap,
            framingMode = framingMode,
            chromaKeyConfig = chromaKeyConfig,
            maxDimension = maxDimension,
        ) ?: return null
        val safePrefix = sanitizeFileNamePrefix(fileNamePrefix)
        return withContext(Dispatchers.IO) {
            saveImageToMediaStore(
                context = context,
                imageBytes = webpBytes,
                fileName = "$safePrefix.${AnimatedWebpEncoder.FILE_EXTENSION}",
                mimeType = AnimatedWebpEncoder.MIME_WEBP,
            )?.fileName
        }
    }

    /**
     * Render and write a static transparent WebP sticker (`image/webp`, up to `512 x 512`) into
     * the FileProvider `shared/` cache directory and return a [PreparedShareSnapshot].
     */
    suspend fun prepareShareStickerWebpFile(
        context: Context,
        bitmap: Bitmap,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.FIT,
        chromaKeyConfig: ChromaKeyConfig? = ChromaKeyConfig.DEFAULT,
        fileNamePrefix: String? = null,
        metadata: SnapshotMetadata? = null,
        maxDimension: Int = STICKER_MAX_DIMENSION,
    ): PreparedShareSnapshot? {
        val webpBytes = renderStickerWebpBytes(
            bitmap = bitmap,
            framingMode = framingMode,
            chromaKeyConfig = chromaKeyConfig,
            maxDimension = maxDimension,
        ) ?: return null
        return prepareShareAnimatedWebpFile(
            context = context,
            webpBytes = webpBytes,
            fileNamePrefix = fileNamePrefix,
            metadata = metadata,
        )
    }

    /**
     * Render and write a snapshot into the FileProvider `shared/` cache directory, prune old
     * cached share files, and return the [PreparedShareSnapshot] ready for [buildShareIntent].
     */
    suspend fun prepareShareSnapshotFile(
        context: Context,
        bitmap: Bitmap,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        fileNamePrefix: String? = null,
        metadata: SnapshotMetadata? = null,
        includePostcardBadge: Boolean = false,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        motionPhotoClip: ReplayMicroVideoClip? = null,
        severeThermalActive: Boolean = false,
        customSize: CustomSnapshotSize? = null,
        chromaKeyConfig: ChromaKeyConfig? = null,
        thermalProtectionActive: Boolean = false,
    ): PreparedShareSnapshot? {
        val effectiveThermalProtection = thermalProtectionActive || severeThermalActive
        val effectiveFormat = when {
            is360Panorama -> SnapshotFormat.JPEG

            chromaKeyConfig != null -> SnapshotFormat.PNG

            else -> clampFormatForDevice(
                format = format,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                thermalProtectionActive = effectiveThermalProtection,
            )
        }
        val bytes = renderSnapshotBytes(
            bitmap = bitmap,
            format = effectiveFormat,
            resolution = resolution,
            framingMode = framingMode,
            metadata = metadata,
            includePostcardBadge = includePostcardBadge,
            is360Panorama = is360Panorama,
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            motionPhotoClip = motionPhotoClip,
            severeThermalActive = severeThermalActive,
            customSize = customSize,
            chromaKeyConfig = chromaKeyConfig,
            thermalProtectionActive = effectiveThermalProtection,
        ) ?: return null

        val safePrefix = sanitizeFileNamePrefix(fileNamePrefix)
        val fileName = "${SHARED_SNAPSHOT_FILE_PREFIX}${safePrefix}_${timestamp()}.${effectiveFormat.ext}"
        val outFile = withContext(Dispatchers.IO) {
            val sharedDir = File(context.cacheDir, SHARED_SNAPSHOT_DIR_NAME)
            if (!sharedDir.exists()) {
                val created = sharedDir.mkdirs()
                if (!created && !sharedDir.isDirectory) return@withContext null
            }
            val file = File(sharedDir, fileName)
            file.writeBytes(bytes)
            val prunedCount = pruneSharedSnapshotCache(context.cacheDir)
            if (prunedCount < 0) return@withContext null
            file
        } ?: return null

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
        val caption = buildShareCaption(metadata)
        return PreparedShareSnapshot(
            file = outFile,
            uri = uri,
            mimeType = effectiveFormat.mime,
            caption = caption,
        )
    }

    /**
     * Write an already-encoded animated WebP loop into the FileProvider `shared/` cache directory,
     * enforce the existing retention policy via [pruneSharedSnapshotCache], and return the
     * [PreparedShareSnapshot] with MIME type `image/webp`.
     */
    suspend fun prepareShareAnimatedWebpFile(
        context: Context,
        webpBytes: ByteArray,
        fileNamePrefix: String? = null,
        metadata: SnapshotMetadata? = null,
    ): PreparedShareSnapshot? {
        if (webpBytes.isEmpty()) return null
        val safePrefix = sanitizeFileNamePrefix(fileNamePrefix)
        val fileName = "${SHARED_SNAPSHOT_FILE_PREFIX}${safePrefix}_${timestamp()}.${AnimatedWebpEncoder.FILE_EXTENSION}"
        val outFile = withContext(Dispatchers.IO) {
            val sharedDir = File(context.cacheDir, SHARED_SNAPSHOT_DIR_NAME)
            if (!sharedDir.exists()) {
                val created = sharedDir.mkdirs()
                if (!created && !sharedDir.isDirectory) return@withContext null
            }
            val file = File(sharedDir, fileName)
            file.writeBytes(webpBytes)
            val prunedCount = pruneSharedSnapshotCache(context.cacheDir)
            if (prunedCount < 0) return@withContext null
            file
        } ?: return null

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
        val caption = buildShareCaption(metadata)
        return PreparedShareSnapshot(
            file = outFile,
            uri = uri,
            mimeType = AnimatedWebpEncoder.MIME_WEBP,
            caption = caption,
        )
    }

    /**
     * Build a native Android share chooser (`Intent.createChooser` wrapping `Intent.ACTION_SEND`)
     * with `FLAG_GRANT_READ_URI_PERMISSION`, `ClipData` thumbnail URI, and optional `EXTRA_TEXT`.
     */
    fun buildShareIntent(
        uri: Uri,
        mimeType: String,
        caption: String?,
        chooserTitle: CharSequence,
        addNewTaskFlag: Boolean = false,
    ): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            if (!caption.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TEXT, caption)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    /** Launch the native Android share sheet for a [PreparedShareSnapshot]. */
    fun launchShareIntent(
        context: Context,
        prepared: PreparedShareSnapshot,
        chooserTitle: CharSequence,
    ) {
        val chooser = buildShareIntent(
            uri = prepared.uri,
            mimeType = prepared.mimeType,
            caption = prepared.caption,
            chooserTitle = chooserTitle,
            addNewTaskFlag = context !is Activity,
        )
        context.startActivity(chooser)
    }

    /** Default inventory/file name for a newly captured snapshot (`Linkpoint Snapshot yyyyMMdd_HHmmss`). */
    fun defaultSnapshotName(now: Instant = Instant.now()): String = "Linkpoint Snapshot ${now.atZone(ZoneId.systemDefault()).format(snapshotTimestampFmt)}"

    /**
     * Save a frozen [bitmap] to `Pictures/Linkpoint` via [MediaStore] at full selected [resolution]
     * using aspect-preserving [framingMode], optional postcard badge, and EXIF/XMP SLURL metadata.
     * Does NOT recycle [bitmap].
     */
    suspend fun saveBitmapToDevice(
        context: Context,
        bitmap: Bitmap,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        fileNamePrefix: String? = null,
        metadata: SnapshotMetadata? = null,
        includePostcardBadge: Boolean = false,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        motionPhotoClip: ReplayMicroVideoClip? = null,
        severeThermalActive: Boolean = false,
        customSize: CustomSnapshotSize? = null,
        chromaKeyConfig: ChromaKeyConfig? = null,
        journalStore: WorldSnapshotJournalSink? = null,
        accountScope: String? = null,
        thermalProtectionActive: Boolean = false,
    ): String? {
        val effectiveThermalProtection = thermalProtectionActive || severeThermalActive
        val effectiveFormat = when {
            is360Panorama -> SnapshotFormat.JPEG

            chromaKeyConfig != null -> SnapshotFormat.PNG

            else -> clampFormatForDevice(
                format = format,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                thermalProtectionActive = effectiveThermalProtection,
            )
        }
        val bytes = renderSnapshotBytes(
            bitmap = bitmap,
            format = effectiveFormat,
            resolution = resolution,
            framingMode = framingMode,
            metadata = metadata,
            includePostcardBadge = includePostcardBadge,
            is360Panorama = is360Panorama,
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            motionPhotoClip = motionPhotoClip,
            severeThermalActive = severeThermalActive,
            customSize = customSize,
            chromaKeyConfig = chromaKeyConfig,
            thermalProtectionActive = effectiveThermalProtection,
        ) ?: return null
        val safePrefix = sanitizeFileNamePrefix(fileNamePrefix)
        return withContext(Dispatchers.IO) {
            val saved = saveImageToMediaStore(
                context = context,
                imageBytes = bytes,
                fileName = "$safePrefix.${effectiveFormat.ext}",
                mimeType = effectiveFormat.mime,
            ) ?: return@withContext null
            if (journalStore != null && !accountScope.isNullOrBlank()) {
                val _ = runCatching {
                    journalStore.recordWorldSnapshot(
                        accountScope = accountScope,
                        saved = saved,
                        format = effectiveFormat,
                        is360Panorama = is360Panorama,
                        metadata = metadata,
                        thumbnailBitmap = bitmap,
                    )
                }
            }
            saved.fileName
        }
    }

    /** Save an already-encoded animated WebP loop (`image/webp`) to `Pictures/Linkpoint` via MediaStore. */
    suspend fun saveAnimatedWebpToDevice(
        context: Context,
        webpBytes: ByteArray,
        fileNamePrefix: String? = null,
    ): String? {
        if (webpBytes.isEmpty()) return null
        val safePrefix = sanitizeFileNamePrefix(fileNamePrefix)
        return withContext(Dispatchers.IO) {
            saveImageToMediaStore(
                context = context,
                imageBytes = webpBytes,
                fileName = "$safePrefix.${AnimatedWebpEncoder.FILE_EXTENSION}",
                mimeType = AnimatedWebpEncoder.MIME_WEBP,
            )?.fileName
        }
    }

    internal fun sanitizeFileNamePrefix(rawName: String?): String {
        val cleaned = rawName.orEmpty()
            .trim()
            .replace(Regex("""[^A-Za-z0-9._ -]+"""), "_")
            .replace(Regex("""\s+"""), "_")
            .trim('_', '.')
            .take(63)
        return cleaned.ifBlank { "Linkpoint_${timestamp()}" }
    }

    fun computeBoundedCaptureDimensions(
        srcW: Int,
        srcH: Int,
        maxLongEdgePx: Int,
    ): Pair<Int, Int> {
        if (maxLongEdgePx <= 0) return srcW to srcH
        val longEdge = maxOf(srcW, srcH)
        if (longEdge <= maxLongEdgePx) return srcW to srcH
        val scale = maxLongEdgePx.toDouble() / longEdge.toDouble()
        val dstW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val dstH = (srcH * scale).roundToInt().coerceAtLeast(1)
        return dstW to dstH
    }

    fun computeBoundedCaptureDimensions(
        srcW: Int,
        srcH: Int,
        capturePolicy: PixelCopyCapturePolicy,
    ): Pair<Int, Int> = computeBoundedCaptureDimensions(
        srcW = srcW,
        srcH = srcH,
        maxLongEdgePx = capturePolicy.resolveMaxLongEdgePx(srcW, srcH),
    )

    /**
     * Downscale [bitmap] proportionally so its longest edge does not exceed [maxLongEdgePx].
     * Returns [bitmap] unchanged when [maxLongEdgePx] <= 0 or already within bounds; otherwise
     * recycles [bitmap] after creating the scaled copy.
     */
    fun scaleBitmapToMaxLongEdge(
        bitmap: Bitmap,
        maxLongEdgePx: Int,
    ): Bitmap {
        if (maxLongEdgePx <= 0 || bitmap.isRecycled) return bitmap
        val (dstW, dstH) = computeBoundedCaptureDimensions(bitmap.width, bitmap.height, maxLongEdgePx)
        if (dstW == bitmap.width && dstH == bitmap.height) return bitmap
        val scaled = bitmap.scale(dstW, dstH)
        if (scaled !== bitmap && !bitmap.isRecycled) {
            bitmap.recycle()
        }
        return scaled
    }

    /** Capture one RGBA bitmap from [surfaceView] using PixelCopy, preserving [preferredColorSpace] when supplied. */
    suspend fun captureSurfaceBitmap(
        surfaceView: SurfaceView,
        capturePolicy: PixelCopyCapturePolicy,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        preferredColorSpace: ColorSpace? = null,
    ): Bitmap? {
        val srcW = surfaceView.width
        val srcH = surfaceView.height
        if (srcW <= 0 || srcH <= 0 || !surfaceView.holder.surface.isValid) return null
        return captureSurfaceBitmapInternal(
            srcW = srcW,
            srcH = srcH,
            capturePolicy = capturePolicy,
            isSurfaceValid = true,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            framingMode = framingMode,
            preferredColorSpace = preferredColorSpace,
            requestPixelCopy = { bmp, onFinished ->
                PixelCopy.request(
                    surfaceView,
                    bmp,
                    { code -> onFinished(code) },
                    Handler(Looper.getMainLooper()),
                )
            },
        )
    }

    internal suspend fun captureSurfaceBitmapInternal(
        srcW: Int,
        srcH: Int,
        capturePolicy: PixelCopyCapturePolicy,
        isSurfaceValid: Boolean = true,
        targetWidth: Int = 0,
        targetHeight: Int = 0,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        preferredColorSpace: ColorSpace? = null,
        framingDispatcher: CoroutineDispatcher = Dispatchers.Default,
        frameBitmap: (Bitmap, Int, Int, SnapshotFramingMode) -> Bitmap = { src, w, h, mode ->
            frameBitmapToDimensions(src, w, h, mode)
        },
        requestPixelCopy: (Bitmap, (Int) -> Unit) -> Unit,
    ): Bitmap? {
        if (srcW <= 0 || srcH <= 0 || !isSurfaceValid) return null
        val (copyW, copyH) = computeBoundedCaptureDimensions(srcW, srcH, capturePolicy)
        val bmp = if (preferredColorSpace != null) {
            createBitmap(copyW, copyH, Bitmap.Config.ARGB_8888, hasAlpha = true, colorSpace = preferredColorSpace)
        } else {
            createBitmap(copyW, copyH)
        }
        val recycled = AtomicBoolean(false)
        fun recycleOnce() {
            if (recycled.compareAndSet(false, true) && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
        val ok = suspendCancellableCoroutine<Boolean> { cont ->
            try {
                requestPixelCopy(bmp) { code ->
                    if (code == PixelCopy.SUCCESS && cont.isActive) {
                        cont.resume(true) { _, _, _ -> recycleOnce() }
                    } else {
                        // Either PixelCopy failed or the coroutine was cancelled while
                        // RenderThread was still writing: the listener owns recycling now.
                        recycleOnce()
                        if (cont.isActive) {
                            cont.resume(false)
                        }
                    }
                }
            } catch (e: Exception) {
                recycleOnce()
                if (e is CancellationException) throw e
                if (cont.isActive) {
                    cont.resume(false)
                }
            }
        }
        if (!ok) {
            recycleOnce()
            return null
        }
        if (targetWidth > 0 && targetHeight > 0 && (targetWidth != copyW || targetHeight != copyH)) {
            val framedRef = AtomicReference<Bitmap?>(null)
            var delivered = false
            try {
                val result = withContext(framingDispatcher) {
                    val out = frameBitmap(bmp, targetWidth, targetHeight, framingMode)
                    framedRef.set(out)
                    out
                }
                if (result !== bmp) {
                    recycleOnce()
                }
                delivered = true
                return result
            } finally {
                if (!delivered) {
                    val unreturnedFramed = framedRef.getAndSet(null)
                    if (unreturnedFramed != null && unreturnedFramed !== bmp && !unreturnedFramed.isRecycled) {
                        unreturnedFramed.recycle()
                    }
                    recycleOnce()
                }
            }
        }
        return bmp
    }

    /**
     * Composite a transparent 3D RGBA [foregroundOverlay] on top of a live CameraX
     * [cameraBackground] bitmap using center-crop aspect-fill for the camera background so
     * mixed-reality snapshots have no black cutouts, clipped alpha, or aspect-ratio distortion.
     *
     * When [foregroundOverlay] is mutable `ARGB_8888` and matches [preferredColorSpace] (or none
     * is requested), draws [cameraBackground] behind [foregroundOverlay] in place with
     * `PorterDuff.Mode.DST_OVER` to avoid allocating a third full-display bitmap. Otherwise falls
     * back safely to allocating an output bitmap with `SRC_OVER` compositing.
     */
    fun compositePassthroughBitmaps(
        cameraBackground: Bitmap,
        foregroundOverlay: Bitmap,
        preferredColorSpace: ColorSpace? = null,
    ): Bitmap {
        val outW = foregroundOverlay.width.coerceAtLeast(1)
        val outH = foregroundOverlay.height.coerceAtLeast(1)
        val bgW = cameraBackground.width.coerceAtLeast(1).toFloat()
        val bgH = cameraBackground.height.coerceAtLeast(1).toFloat()
        val scale = maxOf(outW / bgW, outH / bgH)
        val drawW = bgW * scale
        val drawH = bgH * scale
        val left = (outW - drawW) * 0.5f
        val top = (outH - drawH) * 0.5f
        val bgRect = android.graphics.RectF(left, top, left + drawW, top + drawH)
        val canCompositeInPlace = foregroundOverlay.isMutable &&
            foregroundOverlay.config == Bitmap.Config.ARGB_8888 &&
            (preferredColorSpace == null || foregroundOverlay.colorSpace == preferredColorSpace)
        if (canCompositeInPlace) {
            val canvas = android.graphics.Canvas(foregroundOverlay)
            val bgPaint = android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
            ).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OVER)
            }
            canvas.drawBitmap(cameraBackground, null, bgRect, bgPaint)
            return foregroundOverlay
        }
        val out = if (preferredColorSpace != null) {
            createBitmap(outW, outH, Bitmap.Config.ARGB_8888, hasAlpha = true, colorSpace = preferredColorSpace)
        } else {
            createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        }
        val canvas = android.graphics.Canvas(out)
        val bgPaint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
        )
        canvas.drawBitmap(cameraBackground, null, bgRect, bgPaint)
        val fgPaint = android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG,
        )
        canvas.drawBitmap(foregroundOverlay, 0f, 0f, fgPaint)
        return out
    }

    /**
     * Capture one mixed-reality snapshot by grabbing the live CameraX frame via
     * [cameraBackgroundProvider] and compositing the transparent Filament [surfaceView]
     * `PixelCopy` RGBA buffer on top. Falls back to the 3D surface bitmap alone if the camera
     * frame is momentarily unavailable.
     */
    suspend fun capturePassthroughCompositeBitmap(
        surfaceView: SurfaceView,
        cameraBackgroundProvider: suspend () -> Bitmap?,
        capturePolicy: PixelCopyCapturePolicy,
        preferredColorSpace: ColorSpace? = null,
    ): Bitmap? = capturePassthroughCompositeBitmapInternal(
        cameraBackgroundProvider = cameraBackgroundProvider,
        overlayProvider = {
            captureSurfaceBitmap(
                surfaceView = surfaceView,
                capturePolicy = capturePolicy,
                preferredColorSpace = preferredColorSpace,
            )
        },
        preferredColorSpace = preferredColorSpace,
    )

    internal suspend fun capturePassthroughCompositeBitmapInternal(
        cameraBackgroundProvider: suspend () -> Bitmap?,
        overlayProvider: suspend () -> Bitmap?,
        preferredColorSpace: ColorSpace? = null,
        compositeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Bitmap? {
        val cameraBg = cameraBackgroundProvider()
        val overlay = try {
            overlayProvider()
        } catch (e: Throwable) {
            if (cameraBg != null && !cameraBg.isRecycled) cameraBg.recycle()
            throw e
        }
        if (overlay == null) {
            if (cameraBg != null && !cameraBg.isRecycled) cameraBg.recycle()
            return null
        }
        if (cameraBg == null || cameraBg.isRecycled) {
            return overlay
        }
        return withContext(compositeDispatcher) {
            var composited: Bitmap? = null
            try {
                composited = compositePassthroughBitmaps(
                    cameraBackground = cameraBg,
                    foregroundOverlay = overlay,
                    preferredColorSpace = preferredColorSpace,
                )
                composited
            } finally {
                if (!cameraBg.isRecycled) cameraBg.recycle()
                if (composited !== overlay && !overlay.isRecycled) overlay.recycle()
            }
        }
    }

    internal data class Resolved2dSnapshotSource(
        val bitmap: Bitmap,
        val renderResolution: SnapshotResolution,
        val renderCustomSize: CustomSnapshotSize?,
        val usedOffscreenCapture: Boolean,
        val clampedByDeviceLimit: Boolean,
    )

    internal suspend fun resolve2dSnapshotSource(
        liveViewportWidth: Int,
        liveViewportHeight: Int,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode,
        deviceTier: DeviceTier,
        customSize: CustomSnapshotSize?,
        showUiInSnapshot: Boolean,
        maxOffscreenDimensionPx: Int = MAX_CUSTOM_DIMENSION_STANDARD_PX,
        offscreenCaptureProvider: (suspend (width: Int, height: Int) -> Bitmap?)? = null,
        onResolutionClamped: ((requestedWidth: Int, requestedHeight: Int, actualWidth: Int, actualHeight: Int) -> Unit)? = null,
        fallbackPixelCopy: suspend () -> Bitmap?,
    ): Resolved2dSnapshotSource? {
        val effectiveResolution = clampResolutionForTier(resolution, deviceTier)
        val plan = OffscreenHiResSnapshotPolicy.planCapture(
            liveViewportWidth = liveViewportWidth,
            liveViewportHeight = liveViewportHeight,
            resolution = effectiveResolution,
            customSize = customSize,
            framingMode = framingMode,
            showUiInSnapshot = showUiInSnapshot,
            passthroughActive = false,
            offscreenCaptureSupported = offscreenCaptureProvider != null,
            deviceTier = deviceTier,
            maxOffscreenDimensionPx = maxOffscreenDimensionPx,
        )
        if (plan.useOffscreen && offscreenCaptureProvider != null) {
            val offscreenBmp = try {
                offscreenCaptureProvider(plan.renderWidth, plan.renderHeight)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (offscreenBmp != null && !offscreenBmp.isRecycled) {
                if (plan.clampedByDeviceLimit) {
                    onResolutionClamped?.invoke(
                        plan.requestedWidth,
                        plan.requestedHeight,
                        plan.clampedTargetWidth,
                        plan.clampedTargetHeight,
                    )
                }
                val (renderRes, renderCustom) = when (framingMode) {
                    SnapshotFramingMode.CROP -> SnapshotResolution.NATIVE to null

                    SnapshotFramingMode.FIT -> SnapshotResolution.CUSTOM to CustomSnapshotSize(
                        width = plan.clampedTargetWidth,
                        height = plan.clampedTargetHeight,
                        lockAspectRatio = false,
                    )
                }
                return Resolved2dSnapshotSource(
                    bitmap = offscreenBmp,
                    renderResolution = renderRes,
                    renderCustomSize = renderCustom,
                    usedOffscreenCapture = true,
                    clampedByDeviceLimit = plan.clampedByDeviceLimit,
                )
            }
        }
        val fallbackBmp = fallbackPixelCopy() ?: return null
        return Resolved2dSnapshotSource(
            bitmap = fallbackBmp,
            renderResolution = effectiveResolution,
            renderCustomSize = customSize,
            usedOffscreenCapture = false,
            clampedByDeviceLimit = false,
        )
    }

    /** Capture a 2D snapshot as encoded image bytes ([SnapshotFormat.JPEG], [SnapshotFormat.ULTRA_HDR], or [SnapshotFormat.PNG]). */
    suspend fun capture2dBytes(
        surfaceView: SurfaceView,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        preferredColorSpace: ColorSpace? = null,
        hdrLinearFrameProvider: (suspend () -> HdrLinearFrame?)? = null,
        customSize: CustomSnapshotSize? = null,
        thermalProtectionActive: Boolean = false,
        showUiInSnapshot: Boolean = false,
        hostWindowView: View? = null,
        offscreenCaptureProvider: (suspend (width: Int, height: Int) -> Bitmap?)? = null,
        maxOffscreenDimensionPx: Int = MAX_CUSTOM_DIMENSION_STANDARD_PX,
        onResolutionClamped: ((requestedWidth: Int, requestedHeight: Int, actualWidth: Int, actualHeight: Int) -> Unit)? = null,
    ): ByteArray? {
        val effectiveFormat = clampFormatForDevice(format, deviceTier, batterySaverEnabled, thermalProtectionActive = thermalProtectionActive)
        val capturePolicy = PixelCopyCapturePolicy.TierAwareViewport(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalProtectionActive = thermalProtectionActive,
        )
        val resolved = resolve2dSnapshotSource(
            liveViewportWidth = surfaceView.width,
            liveViewportHeight = surfaceView.height,
            resolution = resolution,
            framingMode = framingMode,
            deviceTier = deviceTier,
            customSize = customSize,
            showUiInSnapshot = showUiInSnapshot,
            maxOffscreenDimensionPx = maxOffscreenDimensionPx,
            offscreenCaptureProvider = offscreenCaptureProvider,
            onResolutionClamped = onResolutionClamped,
            fallbackPixelCopy = {
                captureSnapshotSourceBitmap(
                    surfaceView = surfaceView,
                    showUiInSnapshot = showUiInSnapshot,
                    hostWindowView = hostWindowView,
                    preferredColorSpace = preferredColorSpace,
                    capturePolicy = capturePolicy,
                )
            },
        ) ?: return null
        val bmp = resolved.bitmap
        return try {
            if (!showUiInSnapshot && effectiveFormat == SnapshotFormat.ULTRA_HDR && hdrLinearFrameProvider != null) {
                val hdrFrame = hdrLinearFrameProvider()
                if (hdrFrame != null) {
                    val _ = withContext(Dispatchers.Default) { attachUltraHdrGainmap(bmp, hdrFrame) }
                }
            }
            renderSnapshotBytes(
                bitmap = bmp,
                format = effectiveFormat,
                resolution = resolved.renderResolution,
                framingMode = framingMode,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                customSize = resolved.renderCustomSize,
                thermalProtectionActive = thermalProtectionActive,
            )
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    /**
     * Capture the live 3D viewport as both a high-resolution shareable JPEG (`<= 1280px` edge)
     * and a compact inline JPEG thumbnail data URI (`<= 28 KB` raw) suitable for bug reports.
     */
    suspend fun captureBugReportSnapshot(
        surfaceView: SurfaceView,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
        thumbnailMaxEdgePx: Int = 320,
        thumbnailQuality: Int = 58,
    ): CapturedSnapshot? = captureBugReportSnapshotInternal(
        maxEdgePx = maxEdgePx,
        quality = quality,
        thumbnailMaxEdgePx = thumbnailMaxEdgePx,
        thumbnailQuality = thumbnailQuality,
        captureBitmap = { capturePolicy ->
            captureSurfaceBitmap(
                surfaceView = surfaceView,
                capturePolicy = capturePolicy,
            )
        },
    )

    internal suspend fun captureBugReportSnapshotInternal(
        maxEdgePx: Int = 1280,
        quality: Int = 82,
        thumbnailMaxEdgePx: Int = 320,
        thumbnailQuality: Int = 58,
        captureBitmap: suspend (PixelCopyCapturePolicy) -> Bitmap?,
    ): CapturedSnapshot? {
        val bmp = captureBitmap(PixelCopyCapturePolicy.fromMaxLongEdgePx(maxEdgePx)) ?: return null
        return prepareSnapshotFromBitmap(
            bitmap = bmp,
            recycleSource = true,
            maxEdgePx = maxEdgePx,
            quality = quality,
            thumbnailMaxEdgePx = thumbnailMaxEdgePx,
            thumbnailQuality = thumbnailQuality,
            source = SnapshotSource.LIVE_VIEWPORT,
        )
    }

    private inline fun <T> withUriInputStream(
        context: Context,
        uri: Uri,
        block: (InputStream) -> T,
    ): T? = try {
        context.contentResolver.openInputStream(uri)?.use(block)
    } catch (e: CancellationException) {
        throw e
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * Decode a user-selected Photo Picker (`PickVisualMedia`) URI into a shareable JPEG + compact
     * endpoint thumbnail without requiring broad storage permissions.
     */
    suspend fun loadSnapshotFromUri(
        context: Context,
        uri: Uri,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
    ): CapturedSnapshot? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsRead = withUriInputStream(context, uri) { input ->
            val _ = BitmapFactory.decodeStream(input, null, bounds)
            true
        }
        if (boundsRead != true) return@withContext null
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return@withContext null
        val sampleSize = BoundedBitmapDecoder.computeInSampleSize(
            srcWidth = srcW,
            srcHeight = srcH,
            maxWidthPx = maxEdgePx,
            maxHeightPx = maxEdgePx,
            preserveMinimumResolution = true,
        )
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = withUriInputStream(context, uri) { input ->
            BitmapFactory.decodeStream(input, null, opts)
        } ?: return@withContext null
        prepareSnapshotFromBitmap(
            bitmap = decoded,
            recycleSource = true,
            maxEdgePx = maxEdgePx,
            quality = quality,
            source = SnapshotSource.ATTACHED_IMAGE,
        )
    }

    suspend fun prepareSnapshotFromBitmap(
        bitmap: Bitmap,
        recycleSource: Boolean = false,
        maxEdgePx: Int = 1280,
        quality: Int = 82,
        thumbnailMaxEdgePx: Int = DEFAULT_THUMBNAIL_MAX_EDGE_PX,
        thumbnailQuality: Int = DEFAULT_THUMBNAIL_QUALITY,
        source: SnapshotSource = SnapshotSource.VIEWPORT_SNAPSHOT,
    ): CapturedSnapshot? = withContext(Dispatchers.Default) {
        var displayBmp: Bitmap? = null
        try {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@withContext null
            displayBmp = scaleDownPreservingAspect(bitmap, maxEdgePx)
            val fullBytes = compressJpeg(displayBmp, quality)
            val thumbBytes = encodeCompactThumbnailBytes(
                sourceBitmap = displayBmp,
                thumbnailMaxEdgePx = thumbnailMaxEdgePx,
                thumbnailQuality = thumbnailQuality,
            )
            val thumbDataUri = if (thumbBytes.isNotEmpty()) {
                "data:image/jpeg;base64," + Base64.Default.encode(thumbBytes)
            } else {
                ""
            }
            CapturedSnapshot(
                jpegBytes = fullBytes,
                width = displayBmp.width,
                height = displayBmp.height,
                thumbnailDataUri = thumbDataUri,
                mimeType = "image/jpeg",
                source = source,
                thumbnailJpegBytes = thumbBytes,
            )
        } finally {
            if (displayBmp != null && displayBmp !== bitmap && !displayBmp.isRecycled) {
                displayBmp.recycle()
            }
            if (recycleSource && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    /**
     * Decode [jpegBytes] with a bounded `RGB_565` subsampled decode and encode a compact JPEG
     * thumbnail capped at [maxEdgePx] on its longest edge and [MAX_ENDPOINT_THUMBNAIL_RAW_BYTES]
     * on disk. Used as a fallback when a [CapturedSnapshot] does not carry precomputed
     * [CapturedSnapshot.thumbnailJpegBytes].
     */
    suspend fun downscaleJpegToCompactThumbnail(
        jpegBytes: ByteArray,
        maxEdgePx: Int = DEFAULT_THUMBNAIL_MAX_EDGE_PX,
        quality: Int = DEFAULT_THUMBNAIL_QUALITY,
    ): ByteArray? = withContext(Dispatchers.Default) {
        if (jpegBytes.isEmpty() || maxEdgePx <= 0) return@withContext null
        val decoded = BoundedBitmapDecoder.decodeByteArray(
            bytes = jpegBytes,
            maxEdgePx = maxEdgePx,
            preferredConfig = Bitmap.Config.RGB_565,
            preserveMinimumResolution = true,
        ) ?: return@withContext null
        try {
            encodeCompactThumbnailBytes(
                sourceBitmap = decoded,
                thumbnailMaxEdgePx = maxEdgePx,
                thumbnailQuality = quality,
            ).takeIf { it.isNotEmpty() }
        } finally {
            if (!decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    private fun encodeCompactThumbnailBytes(
        sourceBitmap: Bitmap,
        thumbnailMaxEdgePx: Int,
        thumbnailQuality: Int,
    ): ByteArray {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0 || thumbnailMaxEdgePx <= 0) {
            return ByteArray(0)
        }
        val minEdge = minOf(120, thumbnailMaxEdgePx)
        var edge = thumbnailMaxEdgePx
        var q = thumbnailQuality
        var thumbBytes = ByteArray(0)
        var thumbBmp: Bitmap? = null
        try {
            while (edge >= minEdge) {
                val candidate = scaleDownPreservingAspect(sourceBitmap, edge)
                if (thumbBmp !== candidate && thumbBmp != null && thumbBmp !== sourceBitmap && !thumbBmp.isRecycled) {
                    thumbBmp.recycle()
                }
                thumbBmp = candidate
                thumbBytes = compressJpeg(candidate, q)
                if (thumbBytes.size <= MAX_ENDPOINT_THUMBNAIL_RAW_BYTES) break
                if (q > 42) {
                    q -= 10
                } else {
                    val nextEdge = (edge * 3) / 4
                    if (nextEdge >= edge) break
                    edge = nextEdge
                }
            }
        } finally {
            if (thumbBmp != null && thumbBmp !== sourceBitmap && !thumbBmp.isRecycled) {
                thumbBmp.recycle()
            }
        }
        return thumbBytes
    }

    private fun scaleDownPreservingAspect(src: Bitmap, maxEdgePx: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (maxEdgePx <= 0 || longest <= maxEdgePx) return src
        val ratio = maxEdgePx.toFloat() / longest.toFloat()
        val dstW = (w * ratio).roundToInt().coerceAtLeast(1)
        val dstH = (h * ratio).roundToInt().coerceAtLeast(1)
        return src.scale(dstW, dstH)
    }

    private fun compressJpeg(bmp: Bitmap, quality: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(25, 100), baos)
        return baos.toByteArray()
    }

    /** Save an already-encoded JPEG snapshot into `Pictures/Linkpoint` via MediaStore. */
    suspend fun saveJpegBytesToPictures(
        context: Context,
        jpegBytes: ByteArray,
        fileName: String = "Linkpoint_${timestamp()}.jpg",
    ): String? = saveSnapshotBytesToPictures(
        context = context,
        imageBytes = jpegBytes,
        format = SnapshotFormat.JPEG,
        fileName = fileName,
    )

    /** Save already-encoded 2D snapshot bytes ([SnapshotFormat.JPEG] or [SnapshotFormat.PNG]) into `Pictures/Linkpoint`. */
    suspend fun saveSnapshotBytesToPictures(
        context: Context,
        imageBytes: ByteArray,
        format: SnapshotFormat,
        fileName: String = "Linkpoint_${timestamp()}.${format.ext}",
    ): String? = withContext(Dispatchers.IO) {
        saveImageToMediaStore(
            context = context,
            imageBytes = imageBytes,
            fileName = fileName,
            mimeType = format.mime,
        )?.fileName
    }

    /** Save a 2D JPEG, Ultra HDR, or PNG snapshot to `Pictures/Linkpoint` via MediaStore. Returns display filename or null. */
    suspend fun save2dSnapshot(
        context: Context,
        surfaceView: SurfaceView,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        metadata: SnapshotMetadata? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        preferredColorSpace: ColorSpace? = null,
        hdrLinearFrameProvider: (suspend () -> HdrLinearFrame?)? = null,
        customSize: CustomSnapshotSize? = null,
        journalStore: WorldSnapshotJournalSink? = null,
        accountScope: String? = null,
        thermalProtectionActive: Boolean = false,
        showUiInSnapshot: Boolean = false,
        hostWindowView: View? = null,
        offscreenCaptureProvider: (suspend (width: Int, height: Int) -> Bitmap?)? = null,
        maxOffscreenDimensionPx: Int = MAX_CUSTOM_DIMENSION_STANDARD_PX,
        onResolutionClamped: ((requestedWidth: Int, requestedHeight: Int, actualWidth: Int, actualHeight: Int) -> Unit)? = null,
    ): String? {
        val effectiveFormat = clampFormatForDevice(format, deviceTier, batterySaverEnabled, thermalProtectionActive = thermalProtectionActive)
        val rawBytes = capture2dBytes(
            surfaceView = surfaceView,
            format = effectiveFormat,
            resolution = resolution,
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            preferredColorSpace = preferredColorSpace,
            hdrLinearFrameProvider = hdrLinearFrameProvider,
            customSize = customSize,
            thermalProtectionActive = thermalProtectionActive,
            showUiInSnapshot = showUiInSnapshot,
            hostWindowView = hostWindowView,
            offscreenCaptureProvider = offscreenCaptureProvider,
            maxOffscreenDimensionPx = maxOffscreenDimensionPx,
            onResolutionClamped = onResolutionClamped,
        ) ?: return null
        val bytes = if ((effectiveFormat == SnapshotFormat.JPEG || effectiveFormat == SnapshotFormat.ULTRA_HDR) && metadata != null) {
            withContext(Dispatchers.Default) { injectJpegMetadata(rawBytes, metadata) }
        } else {
            rawBytes
        }
        return withContext(Dispatchers.IO) {
            val saved = saveImageToMediaStore(
                context = context,
                imageBytes = bytes,
                fileName = "Linkpoint_${timestamp()}.${effectiveFormat.ext}",
                mimeType = effectiveFormat.mime,
            ) ?: return@withContext null
            if (journalStore != null && !accountScope.isNullOrBlank()) {
                val _ = runCatching {
                    journalStore.recordWorldSnapshotFromEncodedBytes(
                        accountScope = accountScope,
                        saved = saved,
                        format = effectiveFormat,
                        is360Panorama = false,
                        metadata = metadata,
                        encodedImageBytes = bytes,
                    )
                }
            }
            saved.fileName
        }
    }

    /**
     * Stitch 6 captured square cubemap bitmaps (`+X, -X, +Y, -Y, +Z, -Z`) into a 2:1
     * equirectangular [Bitmap], recycling each input face bitmap immediately after extracting
     * its pixels and streaming stitched rows directly into the destination bitmap.
     */
    suspend fun stitch360PanoramaBitmap(
        faces: Array<Bitmap>,
        outWidth: Int = DeviceTierDefaults.DEFAULT_PANORAMA_OUTPUT_WIDTH,
        outHeight: Int = DeviceTierDefaults.DEFAULT_PANORAMA_OUTPUT_HEIGHT,
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (faces.size != 6 || outWidth <= 0 || outHeight <= 0 || faces.any { it.isRecycled }) {
            return@withContext null
        }
        var outBmp: Bitmap? = null
        try {
            val faceSize = faces.minOf { minOf(it.width, it.height) }.coerceAtLeast(16)
            val scratchPixels = IntArray(faceSize * faceSize)
            val rgbaFaces = ArrayList<ByteArray>(6)
            for (idx in 0 until 6) {
                val face = faces[idx]
                val rgba = bitmapCenterSquareToRgba(face, faceSize, scratchPixels)
                if (!face.isRecycled) {
                    face.recycle()
                }
                val _ = rgbaFaces.add(rgba)
            }
            val destination = createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
            outBmp = destination
            EquirectangularStitcher.stitchRowsArgb(rgbaFaces, faceSize, outWidth, outHeight) { y, rowArgb ->
                destination.setPixels(rowArgb, 0, outWidth, 0, y, outWidth, 1)
            }
            destination
        } catch (t: Throwable) {
            outBmp?.let { bmp -> if (!bmp.isRecycled) bmp.recycle() }
            throw t
        } finally {
            for (f in faces) {
                if (!f.isRecycled) f.recycle()
            }
        }
    }

    private fun bitmapCenterSquareToRgba(
        bmp: Bitmap,
        size: Int,
        scratchPixels: IntArray,
    ): ByteArray {
        val x0 = ((bmp.width - size) / 2).coerceAtLeast(0)
        val y0 = ((bmp.height - size) / 2).coerceAtLeast(0)
        bmp.getPixels(scratchPixels, 0, size, x0, y0, size, size)
        val out = ByteArray(size * size * 4)
        var dst = 0
        for (i in 0 until size * size) {
            val px = scratchPixels[i]
            out[dst++] = ((px ushr 16) and 0xFF).toByte()
            out[dst++] = ((px ushr 8) and 0xFF).toByte()
            out[dst++] = (px and 0xFF).toByte()
            out[dst++] = ((px ushr 24) and 0xFF).toByte()
        }
        return out
    }

    fun saveImageToMediaStore(
        context: Context,
        imageBytes: ByteArray,
        fileName: String,
        mimeType: String,
    ): SavedMediaStoreSnapshot? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Linkpoint")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            val outputStream = resolver.openOutputStream(uri)
            if (outputStream == null) {
                deleteMediaStoreUriQuietly(resolver, uri)
                return null
            }
            outputStream.use { it.write(imageBytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return SavedMediaStoreSnapshot(fileName = fileName, contentUri = uri)
        } catch (_: Exception) {
            deleteMediaStoreUriQuietly(resolver, uri)
            return null
        }
    }

    private fun deleteMediaStoreUriQuietly(
        resolver: ContentResolver,
        uri: Uri,
    ) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // Best-effort cleanup so no IS_PENDING = 1 MediaStore row is orphaned.
        }
    }

    private fun timestamp(): String = Instant.now().atZone(ZoneId.systemDefault()).format(snapshotTimestampFmt)
}
