package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.scale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.PromotionDispatchKind
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshPhysicsSource
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.InboundShareStager
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AndroidVorbisAudioTranscoder
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PredictiveBackSheetContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val IMAGE_PREVIEW_MAX_DIM_PX = 512

internal data class PickedUriMetadata(
    val displayName: String,
    val reportedSizeBytes: Long?,
)

private sealed class PickedUriIngestion {
    data class ImageReady(
        val fileName: String,
        val inspection: AssetInspection.Image,
        val previewBitmap: Bitmap?,
    ) : PickedUriIngestion()

    data class RawAssetReady(
        val fileName: String,
        val kind: UploadAssetKind,
        val bytes: ByteArray,
    ) : PickedUriIngestion()

    data class Failure(
        val message: String,
    ) : PickedUriIngestion()
}

/**
 * Query both [OpenableColumns.DISPLAY_NAME] and [OpenableColumns.SIZE] for a picked URI.
 * Providers that return `null` or `-1` for `SIZE` yield `reportedSizeBytes = null` so callers
 * fall back to the streaming byte cap during read.
 */
internal fun queryPickedUriMetadata(
    contentResolver: ContentResolver,
    uri: Uri,
    overrideDisplayName: String? = null,
): PickedUriMetadata {
    var resolvedName = overrideDisplayName?.takeIf { it.isNotBlank() } ?: "asset"
    var reportedSize: Long? = null
    try {
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                if (overrideDisplayName.isNullOrBlank()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        resolvedName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: resolvedName
                    }
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    val size = cursor.getLong(sizeIdx)
                    if (size >= 0L) {
                        reportedSize = size
                    }
                }
            }
        }
    } catch (_: Exception) {
        // Provider may not support OpenableColumns; rely on fallback display name and streaming cap.
    }
    if (reportedSize == null && uri.scheme == "file") {
        val fileLen = uri.path?.let { java.io.File(it).takeIf { f -> f.isFile }?.length() }
        if (fileLen != null && fileLen >= 0L) {
            reportedSize = fileLen
        }
    }
    return PickedUriMetadata(
        displayName = resolvedName,
        reportedSizeBytes = reportedSize,
    )
}

private fun extractInterleavedPixels(bitmap: Bitmap): Pair<Int, ByteArray> {
    val w = bitmap.width
    val h = bitmap.height
    val hasAlpha = bitmap.hasAlpha()
    val components = if (hasAlpha) 4 else 3
    val argb = IntArray(w * h)
    bitmap.getPixels(argb, 0, w, 0, 0, w, h)
    val interleaved = ByteArray(w * h * components)
    if (hasAlpha) {
        for (i in argb.indices) {
            val px = argb[i]
            val o = i * 4
            interleaved[o] = ((px ushr 16) and 0xFF).toByte()
            interleaved[o + 1] = ((px ushr 8) and 0xFF).toByte()
            interleaved[o + 2] = (px and 0xFF).toByte()
            interleaved[o + 3] = ((px ushr 24) and 0xFF).toByte()
        }
    } else {
        for (i in argb.indices) {
            val px = argb[i]
            val o = i * 3
            interleaved[o] = ((px ushr 16) and 0xFF).toByte()
            interleaved[o + 1] = ((px ushr 8) and 0xFF).toByte()
            interleaved[o + 2] = (px and 0xFF).toByte()
        }
    }
    return components to interleaved
}

/**
 * Generates a `<= 512 px` preview thumbnail, scales [decodedBitmap] to [targetWidth]×[targetHeight],
 * extracts interleaved RGB/RGBA bytes in an isolated scope so the temporary `IntArray` is immediately
 * GC-eligible, and recycles all working bitmaps before returning.
 */
private fun buildPreviewAndExtractPixels(
    decodedBitmap: Bitmap,
    targetWidth: Int,
    targetHeight: Int,
): Triple<Bitmap, Int, ByteArray> {
    var previewBitmap: Bitmap? = null
    var workingBitmap: Bitmap? = null
    try {
        val dw = decodedBitmap.width
        val dh = decodedBitmap.height
        previewBitmap = if (dw > IMAGE_PREVIEW_MAX_DIM_PX || dh > IMAGE_PREVIEW_MAX_DIM_PX) {
            val scale = minOf(
                IMAGE_PREVIEW_MAX_DIM_PX.toFloat() / dw,
                IMAGE_PREVIEW_MAX_DIM_PX.toFloat() / dh,
            )
            val pw = (dw * scale).toInt().coerceAtLeast(1)
            val ph = (dh * scale).toInt().coerceAtLeast(1)
            decodedBitmap.scale(pw, ph)
        } else {
            decodedBitmap.copy(decodedBitmap.config ?: Bitmap.Config.ARGB_8888, false)
                ?: decodedBitmap.scale(dw, dh)
        }

        workingBitmap = if (dw != targetWidth || dh != targetHeight) {
            decodedBitmap.scale(targetWidth, targetHeight).also { scaled ->
                if (scaled !== decodedBitmap && !decodedBitmap.isRecycled) {
                    decodedBitmap.recycle()
                }
            }
        } else {
            decodedBitmap
        }

        val (components, interleaved) = extractInterleavedPixels(workingBitmap)
        return Triple(previewBitmap, components, interleaved)
    } catch (t: Throwable) {
        if (previewBitmap != null && previewBitmap !== decodedBitmap && !previewBitmap.isRecycled) {
            previewBitmap.recycle()
        }
        throw t
    } finally {
        if (workingBitmap != null && workingBitmap !== previewBitmap && !workingBitmap.isRecycled) {
            workingBitmap.recycle()
        }
        if (decodedBitmap !== previewBitmap && !decodedBitmap.isRecycled) {
            decodedBitmap.recycle()
        }
    }
}

private fun inspectRawJ2cForUpload(
    j2cBytes: ByteArray,
    fileName: String,
): Pair<AssetInspection.Image, Bitmap?> {
    val decoded = runCatching { J2kDecoder.decode(j2cBytes) }.getOrNull()
    val w = decoded?.width ?: 0
    val h = decoded?.height ?: 0
    val hasAlpha = (decoded?.components ?: 0) == 4
    return AssetUploadLogic.inspectImage(
        bytes = j2cBytes,
        fileName = fileName,
        widthPx = w,
        heightPx = h,
        encodedJ2cBytes = j2cBytes,
        encodedWidthPx = w,
        encodedHeightPx = h,
        hasAlpha = hasAlpha,
        wasResizedForPot = false,
    ) to null
}

/**
 * Stream-decode an image directly from [uri] via [contentResolver] in two passes
 * (`inJustDecodeBounds = true` followed by power-of-two `inSampleSize` targeting
 * [J2kEncoder.SL_MAX_TEXTURE_DIMENSION]), or pass through raw `.j2c` codestreams using the
 * bounded stream reader. Enforces [maxBytes] even when `OpenableColumns.SIZE` is unavailable.
 */
internal fun decodeAndEncodeImageFromUri(
    contentResolver: ContentResolver,
    uri: Uri,
    fileName: String,
    headerBytes: ByteArray,
    reportedByteSize: Long?,
    maxBytes: Long = AssetUploadLogic.MAX_IMAGE_INGESTION_BYTES,
    options: J2kEncodeOptions = J2kEncodeOptions(),
    emptyFileError: String = "Selected file is empty or unreadable.",
    openImageError: (String) -> String = { "Could not open image file \"$it\"." },
    decodeImageError: (String) -> String = { "Could not decode image file \"$it\"." },
): Pair<AssetInspection.Image, Bitmap?> {
    if (reportedByteSize != null && reportedByteSize > maxBytes) {
        throw AssetTooLargeStreamException(maxBytes)
    }

    if (AssetUploadLogic.isRawJ2cHeader(headerBytes)) {
        val readResult = contentResolver.openInputStream(uri)?.use { stream ->
            AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
        } ?: BoundedReadResult.Empty
        return when (readResult) {
            BoundedReadResult.Empty -> throw IllegalArgumentException(emptyFileError)
            is BoundedReadResult.TooLarge -> throw AssetTooLargeStreamException(readResult.maxBytes)
            is BoundedReadResult.Success -> inspectRawJ2cForUpload(readResult.bytes, fileName)
        }
    }

    // Pass 1: Read original image bounds without allocating pixel memory.
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri)?.use { rawStream ->
        val bounded = BoundedInputStream(rawStream, maxBytes)
        try {
            val _ = BitmapFactory.decodeStream(bounded, null, boundsOpts)
        } catch (tooLarge: AssetTooLargeStreamException) {
            throw tooLarge
        } catch (err: Exception) {
            if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
            throw err
        }
        if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
    } ?: throw IllegalArgumentException(openImageError(fileName))

    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(decodeImageError(fileName))
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )

    // Pass 2: Decode subsampled bitmap directly from ContentResolver with streaming byte cap.
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    var streamedBytes = 0L
    val decodedBitmap = contentResolver.openInputStream(uri)?.use { rawStream ->
        val bounded = BoundedInputStream(rawStream, maxBytes)
        val bmp = try {
            BitmapFactory.decodeStream(bounded, null, decodeOpts)
        } catch (tooLarge: AssetTooLargeStreamException) {
            throw tooLarge
        } catch (err: Exception) {
            if (bounded.exceeded) throw AssetTooLargeStreamException(maxBytes)
            throw err
        }
        if (bounded.exceeded) {
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
            throw AssetTooLargeStreamException(maxBytes)
        }
        streamedBytes = bounded.bytesRead
        bmp
    } ?: throw IllegalArgumentException(decodeImageError(fileName))

    val sourceByteSize = (reportedByteSize ?: streamedBytes)
        .coerceIn(0L, Int.MAX_VALUE.toLong())
        .toInt()
    val (previewBitmap, components, interleaved) = buildPreviewAndExtractPixels(
        decodedBitmap = decodedBitmap,
        targetWidth = targetW,
        targetHeight = targetH,
    )
    return try {
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = headerBytes,
            sourceByteSize = sourceByteSize,
            fileName = fileName,
            widthPx = targetW,
            heightPx = targetH,
            components = components,
            pixels = interleaved,
            options = options,
            sourceWidthPx = origW,
            sourceHeightPx = origH,
        )
        inspection to previewBitmap
    } catch (t: Throwable) {
        if (!previewBitmap.isRecycled) previewBitmap.recycle()
        throw t
    }
}

/**
 * Decode an Android image file (PNG/JPEG/WebP/BMP) or pass through an existing `.j2c` codestream,
 * producing an [AssetInspection.Image] populated with a Second Life JPEG2000 `.j2c` payload
 * (`<= 1024 px` power-of-two, lossless alpha) and an optional preview thumbnail.
 */
internal fun decodeAndEncodeImageForUpload(
    bytes: ByteArray,
    fileName: String,
    options: J2kEncodeOptions = J2kEncodeOptions(),
    decodeImageError: (String) -> String = { "Could not decode image file \"$it\"." },
): Pair<AssetInspection.Image, Bitmap?> {
    if (AssetUploadLogic.isRawJ2cHeader(bytes)) {
        return inspectRawJ2cForUpload(bytes, fileName)
    }

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(decodeImageError(fileName))
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decodedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        ?: throw IllegalArgumentException(decodeImageError(fileName))

    val (previewBitmap, components, interleaved) = buildPreviewAndExtractPixels(
        decodedBitmap = decodedBitmap,
        targetWidth = targetW,
        targetHeight = targetH,
    )
    return try {
        val inspection = AssetUploadLogic.encodeImagePixelsToJ2c(
            headerBytes = bytes,
            sourceByteSize = bytes.size,
            fileName = fileName,
            widthPx = targetW,
            heightPx = targetH,
            components = components,
            pixels = interleaved,
            options = options,
            sourceWidthPx = origW,
            sourceHeightPx = origH,
        )
        inspection to previewBitmap
    } catch (t: Throwable) {
        if (!previewBitmap.isRecycled) previewBitmap.recycle()
        throw t
    }
}

/**
 * Transcode an embedded glTF/COLLADA texture (PNG, JPEG, WebP, or pass-through `.j2c`) into a
 * Second Life JPEG 2000 (`.j2c`) codestream (`<= 1024 px`, power-of-two) using bounded
 * `BitmapFactory` subsampling and [J2kEncoder.encode], recycling temporary bitmaps immediately.
 */
internal fun transcodeEmbeddedTextureToJ2c(
    bytes: ByteArray,
    index: Int = 0,
    options: J2kEncodeOptions = J2kEncodeOptions(),
): ByteArray {
    if (bytes.isEmpty() || AssetUploadLogic.isRawJ2cHeader(bytes)) {
        return bytes
    }

    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
    val origW = boundsOpts.outWidth
    val origH = boundsOpts.outHeight
    if (origW <= 0 || origH <= 0) {
        throw IllegalArgumentException(
            "Could not decode embedded texture #${index + 1} for mesh upload; disable texture inclusion or fix the source image.",
        )
    }

    val sampleSize = AssetUploadLogic.computeDecodeSampleSize(origW, origH, options.maxDimension)
    val (targetW, targetH) = J2kEncoder.computeTargetDimensions(
        width = origW,
        height = origH,
        maxDimension = options.maxDimension,
        resizeToPowerOfTwo = options.resizeToPowerOfTwo,
    )
    val decodeOpts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val decodedBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        ?: throw IllegalArgumentException(
            "Could not decode embedded texture #${index + 1} for mesh upload; disable texture inclusion or fix the source image.",
        )

    var workingBitmap: Bitmap? = null
    val (components, interleaved) = try {
        workingBitmap = if (decodedBitmap.width != targetW || decodedBitmap.height != targetH) {
            decodedBitmap.scale(targetW, targetH).also { scaled ->
                if (scaled !== decodedBitmap && !decodedBitmap.isRecycled) {
                    decodedBitmap.recycle()
                }
            }
        } else {
            decodedBitmap
        }
        extractInterleavedPixels(workingBitmap)
    } finally {
        if (workingBitmap != null && !workingBitmap.isRecycled) {
            workingBitmap.recycle()
        }
        if (!decodedBitmap.isRecycled) {
            decodedBitmap.recycle()
        }
    }

    return J2kEncoder.encode(
        width = targetW,
        height = targetH,
        components = components,
        pixels = interleaved,
        options = options,
    ).bytes
}

/**
 * Decodes a picked image for upload with localized failure messages, keeping the
 * [AssetUploadScreen] composable inside its line-count ratchet ceiling.
 */
private fun decodePickedImage(
    ctx: Context,
    uri: Uri,
    fileName: String,
    headerBytes: ByteArray,
    reportedSize: Long?,
    maxBytes: Long,
    options: J2kEncodeOptions = J2kEncodeOptions(),
): Pair<AssetInspection.Image, Bitmap?> = decodeAndEncodeImageFromUri(
    contentResolver = ctx.contentResolver,
    uri = uri,
    fileName = fileName,
    headerBytes = headerBytes,
    reportedByteSize = reportedSize,
    maxBytes = maxBytes,
    options = options,
    emptyFileError = ctx.getString(R.string.commerce_upload_error_selected_file_empty),
    openImageError = { name ->
        ctx.getString(R.string.commerce_upload_error_open_image_file, name)
    },
    decodeImageError = { name ->
        ctx.getString(R.string.commerce_upload_error_decode_image_file, name)
    },
)

/**
 * Full Local Asset Upload Studio supporting on-device encoding and two-step server fee quotes:
 * - **3D Meshes**: Collada (`.dae`) → glTF 2.0 (`.glb`) → Multi-LOD `LLMesh` (`high`, `medium`,
 *   `low`, `lowest`, `physics_convex`) + `asset_resources`.
 * - **Images / Textures**: Photo Picker / Document Picker → pure-Kotlin JPEG2000 `.j2c` (`<= 1024 px`
 *   power-of-two, lossless alpha).
 * - **Animations**: `.bvh` → SL binary `.anim` v1.0 with priority and loop settings (60s max).
 * - **Sounds**: `.wav` → 44.1 kHz mono Ogg Vorbis via bundled native `libvorbisenc` (30s max).
 * - **PBR Materials**: glTF 2.0 PBR material JSON (`AT_MATERIAL = 57`).
 * - **Notecards & LSL Scripts**: `.txt` and `.lsl` UTF-8 assets.
 */
@Composable
fun AssetUploadScreen(
    host: ViewerHost,
    initialFolderId: UUID? = null,
    launchBulkPickerOnOpen: Boolean = false,
    onClose: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val audioTranscoder: AudioUploadTranscoder = remember { AndroidVorbisAudioTranscoder() }

    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val balanceLinden by host.session.balance.collectAsStateWithLifecycle()
    val pendingInboundUpload by host.pendingInboundUpload.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val filamentApiPreference by host.filamentGraphicsApi.collectAsStateWithLifecycle()

    val hasUploadCap = connState == ConnectionState.CONNECTED && !caps["NewFileAgentInventory"].isNullOrBlank()

    // Auto-refresh live L$ balance when opening the upload studio if unknown (matching LindenPaymentModal).
    LaunchedEffect(connState, balanceLinden) {
        if (connState == ConnectionState.CONNECTED && balanceLinden == null) {
            host.session.refreshBalance()
        }
    }

    var kind by remember { mutableStateOf(UploadAssetKind.MESH) }
    var fileName by remember { mutableStateOf("") }
    var assetName by remember { mutableStateOf("") }
    var assetDesc by remember {
        mutableStateOf(ctx.getString(R.string.commerce_upload_default_asset_description))
    }
    var rawBytes by remember { mutableStateOf<ByteArray?>(null) }

    // Collada (.dae) -> glTF 2.0 conversion options, 3-tab mesh studio options & stage
    var colladaOptions by remember { mutableStateOf(ColladaToGltfOptions()) }
    var meshUploadOptions by remember { mutableStateOf(MeshUploadOptions()) }
    var meshReencodeJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var pendingCustomLodTier by remember { mutableStateOf<MeshLodTier?>(null) }
    var pendingCustomPhysicsPick by remember { mutableStateOf(false) }
    var meshStage by remember { mutableStateOf(MeshConversionStage.NO_FILE) }

    // BVH -> .anim v1.0 encoding options
    var bvhOptions by remember { mutableStateOf(BvhEncodeOptions()) }

    // Format-specific inspection & bitmap thumbnail (for images)
    var inspection by remember { mutableStateOf<AssetInspection?>(null) }
    var arPreviewSubject by remember { mutableStateOf<ArSpatialInspectorSubject?>(null) }
    var imagePreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var transcodingBusy by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var sharedBannerKind by remember { mutableStateOf<UploadAssetKind?>(null) }
    var sharedSourceLabel by remember { mutableStateOf<String?>(null) }

    // Multi-asset bulk upload controller
    val bulkMaxQueueItems = host.prefs.deviceTierDefaults.bulkUploadMaxQueueItems
    val bulkController = remember(host, ctx, scope, audioTranscoder) {
        BulkUploadController(host = host, ctx = ctx, scope = scope, audioTranscoder = audioTranscoder)
    }
    var bulkPickerAutoLaunched by remember { mutableStateOf(false) }

    // Next-owner permission toggles & target folder option seeded from persisted Uploads defaults
    val initialUploadPerms = remember { host.defaultCreationPermissions.value.uploads }
    var permModify by remember { mutableStateOf(initialUploadPerms.nextOwnerModify) }
    var permCopy by remember { mutableStateOf(initialUploadPerms.nextOwnerCopy) }
    var permTransfer by remember { mutableStateOf(initialUploadPerms.nextOwnerTransfer) }
    var permManuallyEdited by remember { mutableStateOf(false) }
    var useCurrentFolder by remember(initialFolderId) { mutableStateOf(initialFolderId != null) }

    // Two-step server fee quote & upload confirmation state
    var quoteState by remember { mutableStateOf<UploadQuoteState>(UploadQuoteState.Idle) }
    var uploading by remember { mutableStateOf(false) }
    var uploadError by remember { mutableStateOf<String?>(null) }
    var receipts by remember { mutableStateOf<List<UploadedAssetReceipt>>(emptyList()) }

    // On-demand capture dialogs & Local Texture / PBR Pack promotion state
    var showCameraCaptureDialog by remember { mutableStateOf(false) }
    var showPbrScannerDialog by remember { mutableStateOf(false) }
    var showMicRecordDialog by remember { mutableStateOf(false) }
    var promotingLocalTextureId by remember { mutableStateOf<UUID?>(null) }
    var promotingLocalTextureName by remember { mutableStateOf<String?>(null) }
    var pbrPackSession by remember { mutableStateOf<PbrPackUploadSession?>(null) }
    val ledgerNotices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()

    fun clearBulkQueue() {
        bulkController.clear()
    }

    DisposableEffect(bulkController.batchDirPath) {
        val currentBatchDir = bulkController.batchDirPath
        onDispose {
            if (!currentBatchDir.isNullOrBlank()) {
                val _ = InboundShareStager.deleteBatchDirectory(currentBatchDir)
            }
        }
    }

    DisposableEffect(bulkController) {
        onDispose {
            bulkController.dispose()
        }
    }

    fun invalidateQuote() {
        if (quoteState !is UploadQuoteState.Idle) {
            quoteState = UploadQuoteState.Idle
        }
        val currentMesh = inspection as? AssetInspection.Mesh
        if (currentMesh?.quotedAssetResourcesXml != null) {
            inspection = currentMesh.copy(quotedAssetResourcesXml = null)
        }
        pbrPackSession?.let { activePack ->
            if (activePack.quotedMaps.isNotEmpty() || activePack.quotedMaterial != null) {
                pbrPackSession = activePack.invalidateQuotes()
            }
        }
    }

    // Single-asset state may contain a partially paid pack or an in-flight quote/conversion.
    // Only the bulk queue has a recoverable spool, so trim must not discard single-asset state.
    LaunchedEffect(host, bulkController) {
        host.bulkUploadTrimEvent.drop(1).collect { event ->
            bulkController.trimMemory(event.tier)
        }
    }

    fun runColladaConversion(
        bytes: ByteArray,
        pickedName: String,
        options: ColladaToGltfOptions,
        uploadOptions: MeshUploadOptions = meshUploadOptions,
    ) {
        meshReencodeJob?.cancel()
        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
        parseError = null
        statusNotice = null
        invalidateQuote()
        meshReencodeJob = scope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    Result.success(
                        AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                            daeBytes = bytes,
                            fileName = pickedName,
                            options = options,
                            gltfCache = host.caches.gltfAssets,
                            meshUploadOptions = uploadOptions,
                        ),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            result.onSuccess { mesh ->
                inspection = mesh
                meshStage = MeshConversionStage.GLTF_READY
                val conv = mesh.conversionResult
                statusNotice = if (conv != null) {
                    ctx.getString(
                        R.string.commerce_upload_notice_collada_converted,
                        LocaleFormatters.directionalArrow(),
                        AssetUploadLogic.formatByteSize(mesh.llMeshBytes.size),
                        conv.conversionMs,
                    )
                } else {
                    ctx.getString(R.string.commerce_upload_notice_collada_converted_simple)
                }
            }.onFailure { err ->
                inspection = null
                meshStage = MeshConversionStage.CONVERSION_FAILED
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackMessage = ctx.getString(
                        R.string.commerce_upload_error_collada_conversion_failed,
                        LocaleFormatters.directionalArrow(),
                    ),
                    logTag = "MeshUploadDialog",
                )
            }
        }
    }

    fun applyMeshUploadOptions(nextOptions: MeshUploadOptions) {
        meshUploadOptions = nextOptions
        invalidateQuote()
        parseError = null
        val currentMesh = inspection as? AssetInspection.Mesh ?: return
        meshReencodeJob?.cancel()
        meshReencodeJob = scope.launch {
            val reencoded = withContext(Dispatchers.Default) {
                try {
                    Result.success(AssetUploadLogic.reencodePreparedMesh(currentMesh, nextOptions))
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            reencoded.onSuccess { updatedMesh ->
                inspection = updatedMesh
            }.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.commerce_upload_error_parse_gltf,
                    logTag = "MeshUploadDialog",
                )
            }
        }
    }

    fun runBvhEncode(bytes: ByteArray, pickedName: String, options: BvhEncodeOptions) {
        parseError = null
        statusNotice = null
        invalidateQuote()
        scope.launch {
            runBvhEncodeWithBusyGuard(
                ctx = ctx,
                bytes = bytes,
                pickedName = pickedName,
                options = options,
                onBusyChange = { transcodingBusy = it },
                onSuccess = { info, notice ->
                    inspection = info
                    statusNotice = notice
                },
                onFailure = { errorMessage ->
                    inspection = null
                    statusNotice = null
                    parseError = errorMessage
                },
            )
        }
    }

    fun ingestPickedUri(
        uri: Uri,
        preferredKind: UploadAssetKind?,
        overrideDisplayName: String? = null,
        deleteFileAfterRead: java.io.File? = null,
    ) {
        parseError = null
        uploadError = null
        statusNotice = null
        invalidateQuote()
        val fallbackKind = kind
        scope.launch {
            transcodingBusy = true
            val ingestionResult = withContext(Dispatchers.IO) {
                var resolvedKindForError = preferredKind
                try {
                    val metadata = queryPickedUriMetadata(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                        overrideDisplayName = overrideDisplayName,
                    )
                    val resolvedName = metadata.displayName
                    val reportedSize = metadata.reportedSizeBytes

                    val activeTier = host.deviceTierState.value
                    val preReadLimit = if (preferredKind != null) {
                        AssetUploadLogic.maxIngestionBytes(preferredKind, activeTier)
                    } else {
                        AssetUploadLogic.maxAnyIngestionBytes(activeTier)
                    }
                    if (reportedSize != null && reportedSize > preReadLimit) {
                        val errKind = preferredKind ?: UploadAssetKind.MESH
                        return@withContext PickedUriIngestion.Failure(
                            AssetUploadLogic.formatTooLargeError(errKind, preReadLimit),
                        )
                    }

                    val headerMaxBytes = if (preferredKind == UploadAssetKind.IMAGE) {
                        16
                    } else {
                        AssetUploadLogic.HEADER_SNIFF_MAX_BYTES
                    }
                    val headerBytes = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        AssetUploadLogic.readHeaderBytes(stream, maxHeaderBytes = headerMaxBytes)
                    } ?: ByteArray(0)
                    if (headerBytes.isEmpty()) {
                        return@withContext PickedUriIngestion.Failure(ctx.getString(R.string.commerce_upload_error_selected_file_empty))
                    }

                    val resolvedKind = if (preferredKind == UploadAssetKind.IMAGE) {
                        UploadAssetKind.IMAGE
                    } else {
                        AssetUploadLogic.detectKind(resolvedName, headerBytes, fallbackKind)
                    }
                    resolvedKindForError = resolvedKind

                    val maxBytes = AssetUploadLogic.maxIngestionBytes(resolvedKind, activeTier)
                    if (reportedSize != null && reportedSize > maxBytes) {
                        return@withContext PickedUriIngestion.Failure(
                            AssetUploadLogic.formatTooLargeError(resolvedKind, maxBytes),
                        )
                    }

                    if (resolvedKind == UploadAssetKind.IMAGE) {
                        val imageOpts = J2kEncodeOptions(maxDimension = host.session.localTextures.maxDimension)
                        val (info, preview) = decodePickedImage(
                            ctx = ctx,
                            uri = uri,
                            fileName = resolvedName,
                            headerBytes = headerBytes,
                            reportedSize = reportedSize,
                            maxBytes = maxBytes,
                            options = imageOpts,
                        )
                        PickedUriIngestion.ImageReady(
                            fileName = resolvedName,
                            inspection = info,
                            previewBitmap = preview,
                        )
                    } else {
                        val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                            AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                        } ?: BoundedReadResult.Empty
                        when (readResult) {
                            BoundedReadResult.Empty ->
                                PickedUriIngestion.Failure(ctx.getString(R.string.commerce_upload_error_selected_file_empty))

                            is BoundedReadResult.TooLarge ->
                                PickedUriIngestion.Failure(
                                    AssetUploadLogic.formatTooLargeError(resolvedKind, readResult.maxBytes),
                                )

                            is BoundedReadResult.Success ->
                                PickedUriIngestion.RawAssetReady(
                                    fileName = resolvedName,
                                    kind = resolvedKind,
                                    bytes = readResult.bytes,
                                )
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (tooLarge: AssetTooLargeStreamException) {
                    val errKind = resolvedKindForError ?: UploadAssetKind.IMAGE
                    PickedUriIngestion.Failure(
                        AssetUploadLogic.formatTooLargeError(errKind, tooLarge.maxBytes),
                    )
                } catch (err: Exception) {
                    PickedUriIngestion.Failure(
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = R.string.commerce_upload_error_load_selected_asset,
                            logTag = "MeshUploadDialog",
                        ),
                    )
                } finally {
                    deleteFileAfterRead?.let { staged ->
                        val _ = runCatching { staged.delete() }
                    }
                }
            }

            when (ingestionResult) {
                is PickedUriIngestion.Failure -> {
                    transcodingBusy = false
                    parseError = ingestionResult.message
                    rawBytes = null
                    inspection = null
                    imagePreviewBitmap = null
                    meshStage = MeshConversionStage.NO_FILE
                }

                is PickedUriIngestion.ImageReady -> {
                    transcodingBusy = false
                    fileName = ingestionResult.fileName
                    assetName = ingestionResult.fileName.substringBeforeLast('.')
                        .ifBlank { ingestionResult.fileName }
                        .take(63)
                    kind = UploadAssetKind.IMAGE
                    rawBytes = null
                    meshStage = MeshConversionStage.NO_FILE
                    inspection = ingestionResult.inspection
                    imagePreviewBitmap = ingestionResult.previewBitmap
                    val j2cSize = ingestionResult.inspection.encodedJ2cBytes?.size ?: 0
                    statusNotice = ctx.getString(R.string.commerce_upload_notice_encoded_j2c, ingestionResult.inspection.encodedWidthPx, ingestionResult.inspection.encodedHeightPx, AssetUploadLogic.formatByteSize(j2cSize))
                }

                is PickedUriIngestion.RawAssetReady -> {
                    transcodingBusy = false
                    val pickedName = ingestionResult.fileName
                    val bytes = ingestionResult.bytes
                    val resolvedKind = ingestionResult.kind

                    fileName = pickedName
                    assetName = pickedName.substringBeforeLast('.').ifBlank { pickedName }.take(63)
                    rawBytes = bytes
                    imagePreviewBitmap = null
                    kind = resolvedKind

                    when (resolvedKind) {
                        UploadAssetKind.MESH -> {
                            meshUploadOptions = MeshUploadOptions()
                            if (AssetUploadLogic.isColladaSource(pickedName, bytes)) {
                                runColladaConversion(bytes, pickedName, colladaOptions, MeshUploadOptions())
                            } else {
                                meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
                                val result = withContext(Dispatchers.Default) {
                                    try {
                                        Result.success(
                                            AssetUploadLogic.prepareDirectGltfMesh(
                                                bytes = bytes,
                                                fileName = pickedName,
                                                meshUploadOptions = MeshUploadOptions(),
                                            ),
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (err: Exception) {
                                        Result.failure(err)
                                    }
                                }
                                result.onSuccess { mesh ->
                                    inspection = mesh
                                    rawBytes = null
                                    meshStage = MeshConversionStage.DIRECT_GLTF_READY
                                    statusNotice = ctx.resources.getQuantityString(
                                        R.plurals.commerce_upload_notice_packaged_mesh,
                                        mesh.lodPackage.highTriangles,
                                        mesh.lodPackage.highTriangles,
                                        mesh.lodPackage.physicsHullVertices,
                                    )
                                }.onFailure { err ->
                                    inspection = null
                                    rawBytes = null
                                    meshStage = MeshConversionStage.CONVERSION_FAILED
                                    parseError = err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.commerce_upload_error_parse_gltf,
                                        logTag = "MeshUploadDialog",
                                    )
                                }
                            }
                        }

                        UploadAssetKind.IMAGE -> {
                            // Handled above via PickedUriIngestion.ImageReady without retaining rawBytes.
                        }

                        UploadAssetKind.ANIMATION -> {
                            meshStage = MeshConversionStage.NO_FILE
                            runBvhEncode(bytes, pickedName, bvhOptions)
                        }

                        UploadAssetKind.SOUND -> {
                            meshStage = MeshConversionStage.NO_FILE
                            runSoundTranscodeWithBusyGuard(
                                ctx = ctx,
                                audioTranscoder = audioTranscoder,
                                bytes = bytes,
                                fileName = pickedName,
                                onBusyChange = { transcodingBusy = it },
                                onOutcome = { soundInspection, notice, error ->
                                    inspection = soundInspection
                                    rawBytes = null
                                    statusNotice = notice
                                    parseError = error
                                },
                            )
                        }

                        UploadAssetKind.MATERIAL -> {
                            meshStage = MeshConversionStage.NO_FILE
                            val res = withContext(Dispatchers.Default) {
                                runCatching { AssetUploadLogic.inspectMaterial(bytes) }
                            }
                            res.onSuccess { inspection = it }
                                .onFailure { err ->
                                    inspection = null
                                    parseError = err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.commerce_upload_error_invalid_material_json,
                                        logTag = "MeshUploadDialog",
                                    )
                                }
                        }

                        UploadAssetKind.TEXT -> {
                            meshStage = MeshConversionStage.NO_FILE
                            inspection = withContext(Dispatchers.Default) {
                                AssetUploadLogic.inspectText(bytes, pickedName)
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(imagePreviewBitmap) {
        val currentPreview = imagePreviewBitmap
        onDispose {
            if (currentPreview != null && !currentPreview.isRecycled) {
                currentPreview.recycle()
            }
        }
    }

    fun enqueueBulkUris(
        uris: List<Uri>,
        preferredKind: UploadAssetKind?,
        displayNames: List<String?> = emptyList(),
        stagedPaths: List<String?> = emptyList(),
    ) {
        bulkController.enqueueUris(
            uris = uris,
            preferredKind = preferredKind,
            bvhOptions = bvhOptions,
            displayNames = displayNames,
            stagedPaths = stagedPaths,
            onBeforeEnqueue = {
                parseError = null
                uploadError = null
                statusNotice = null
                invalidateQuote()
            },
        )
    }

    // Zero-permission Android Multi-Document Picker (SAF)
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            clearBulkQueue()
            ingestPickedUri(uris.first(), preferredKind = null)
        } else {
            enqueueBulkUris(uris = uris, preferredKind = null)
        }
    }

    // Zero-permission Android Multi-Photo Picker (strictly Google Play policy compliant for images)
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = bulkMaxQueueItems.coerceAtLeast(2)),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            clearBulkQueue()
            ingestPickedUri(uris.first(), preferredKind = UploadAssetKind.IMAGE)
        } else {
            enqueueBulkUris(uris = uris, preferredKind = UploadAssetKind.IMAGE)
        }
    }

    LaunchedEffect(launchBulkPickerOnOpen) {
        if (launchBulkPickerOnOpen && !bulkPickerAutoLaunched) {
            bulkPickerAutoLaunched = true
            val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                parseError = ctx.getString(R.string.picker_file_unavailable)
            }
        }
    }

    // On-demand CAMERA permission (never requested unless the user taps Capture Camera)
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
    )

    // On-demand RECORD_AUDIO permission (never requested unless the user taps Record Mic)
    val micPermissionRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.SOUND_UPLOAD,
    )

    fun requestCameraCapture(onGranted: () -> Unit = { showCameraCaptureDialog = true }) {
        parseError = null
        if (!hasCameraHardware(ctx)) {
            parseError = ctx.getString(R.string.upload_camera_unavailable)
            return
        }
        cameraPermissionRequester.request(
            onGranted = onGranted,
            onDenied = { parseError = ctx.getString(R.string.upload_camera_permission_denied) },
        )
    }

    fun applyStagedPbrPack(staged: Result<PbrPackUploadSession?>) {
        val pack = staged.getOrNull()
        kind = UploadAssetKind.MATERIAL
        if (pack != null) {
            fileName = "${pack.packName}.gltf"
            assetName = pack.packName
            rawBytes = null
            inspection = null
            imagePreviewBitmap = null
            meshStage = MeshConversionStage.NO_FILE
            pbrPackSession = pack
            statusNotice = ctx.getString(R.string.upload_pbr_pack_banner, pack.packName)
        } else {
            pbrPackSession = null
            parseError = staged.exceptionOrNull()?.toUserFacingError(
                context = ctx,
                fallbackResId = R.string.world_build_studio_local_texture_load_failed,
                logTag = "MeshUploadDialog",
            ) ?: ctx.getString(R.string.world_build_studio_local_texture_load_failed)
        }
    }

    fun resetBeforePbrStaging() {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        invalidateQuote()
    }

    fun ingestSynthesizedPbrMaps(maps: SynthesizedPbrMaps, displayName: String) {
        resetBeforePbrStaging()
        scope.launch {
            transcodingBusy = true
            val maxDim = host.session.localTextures.maxDimension
            val staged = withContext(Dispatchers.Default) {
                runCatching {
                    PbrPackUploadSession.fromSynthesizedMaps(
                        packName = displayName,
                        maps = maps,
                        maxDimension = maxDim,
                    )
                }
            }
            transcodingBusy = false
            applyStagedPbrPack(staged)
        }
    }

    fun requestMicRecord() {
        parseError = null
        micPermissionRequester.request(
            onGranted = { showMicRecordDialog = true },
            onDenied = { parseError = ctx.getString(R.string.upload_mic_permission_denied) },
        )
    }

    fun ingestCapturedImageBytes(
        pngBytes: ByteArray,
        displayName: String,
        localTextureId: UUID? = null,
        localTextureDisplayName: String? = null,
    ) {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = localTextureId
        promotingLocalTextureName = localTextureDisplayName
        invalidateQuote()
        scope.launch {
            transcodingBusy = true
            val imageOpts = J2kEncodeOptions(maxDimension = host.session.localTextures.maxDimension)
            val encodedResult = withContext(Dispatchers.Default) {
                runCatching {
                    decodeAndEncodeImageForUpload(
                        pngBytes,
                        displayName,
                        options = imageOpts,
                        decodeImageError = { name ->
                            ctx.getString(R.string.commerce_upload_error_decode_image_file, name)
                        },
                    )
                }
            }
            transcodingBusy = false
            encodedResult.onSuccess { (info, preview) ->
                kind = UploadAssetKind.IMAGE
                fileName = displayName
                assetName = (localTextureDisplayName ?: displayName.substringBeforeLast('.'))
                    .ifBlank { displayName }
                    .take(63)
                rawBytes = null
                meshStage = MeshConversionStage.NO_FILE
                inspection = info
                imagePreviewBitmap = preview
                val j2cSize = info.encodedJ2cBytes?.size ?: 0
                statusNotice = ctx.getString(
                    R.string.commerce_upload_notice_encoded_j2c,
                    info.encodedWidthPx,
                    info.encodedHeightPx,
                    AssetUploadLogic.formatByteSize(j2cSize),
                )
            }.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.world_build_studio_local_texture_load_failed,
                    logTag = "MeshUploadDialog",
                )
                rawBytes = null
                inspection = null
                imagePreviewBitmap = null
            }
        }
    }

    fun ingestRecordedSoundWav(
        wavBytes: ByteArray,
        displayName: String,
    ) {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        invalidateQuote()
        kind = UploadAssetKind.SOUND
        fileName = displayName
        assetName = displayName.substringBeforeLast('.').ifBlank { displayName }.take(63)
        rawBytes = wavBytes
        imagePreviewBitmap = null
        meshStage = MeshConversionStage.NO_FILE
        scope.launch {
            runSoundTranscodeWithBusyGuard(
                ctx = ctx,
                audioTranscoder = audioTranscoder,
                bytes = wavBytes,
                fileName = displayName,
                onBusyChange = { transcodingBusy = it },
                onOutcome = { soundInspection, notice, error ->
                    inspection = soundInspection
                    rawBytes = null
                    statusNotice = notice
                    parseError = error
                },
            )
        }
    }

    LaunchedEffect(pendingInboundUpload) {
        if (pendingInboundUpload == null) return@LaunchedEffect
        val pending = host.consumePendingInboundUpload() ?: return@LaunchedEffect
        when (pending) {
            is PendingInboundUpload.StagedImage -> {
                clearBulkQueue()
                sharedBannerKind = UploadAssetKind.IMAGE
                sharedSourceLabel = pending.sourceAppLabel
                val stagedFile = java.io.File(pending.filePath)
                ingestPickedUri(
                    uri = Uri.fromFile(stagedFile),
                    preferredKind = UploadAssetKind.IMAGE,
                    overrideDisplayName = pending.displayName,
                    deleteFileAfterRead = stagedFile,
                )
            }

            is PendingInboundUpload.StagedImageBatch -> {
                clearBulkQueue()
                bulkController.batchDirPath = pending.batchDirPath
                sharedBannerKind = UploadAssetKind.IMAGE
                sharedSourceLabel = pending.sourceAppLabel
                val uris = pending.items.map { Uri.fromFile(java.io.File(it.filePath)) }
                val names = pending.items.map { it.displayName }
                val paths = pending.items.map { it.filePath }
                enqueueBulkUris(
                    uris = uris,
                    preferredKind = UploadAssetKind.IMAGE,
                    displayNames = names,
                    stagedPaths = paths,
                )
            }

            PendingInboundUpload.OpenTextureMode -> {
                clearBulkQueue()
                kind = UploadAssetKind.IMAGE
                sharedBannerKind = null
                sharedSourceLabel = null
                promotingLocalTextureId = null
                promotingLocalTextureName = null
            }

            is PendingInboundUpload.LocalTexturePromotion -> {
                val entry = host.resolveLocalTextureEntry(pending.localTextureId)
                if (entry != null) {
                    val pngBytes = withContext(Dispatchers.IO) {
                        host.readLocalTexturePngBytes(pending.localTextureId)
                    } ?: if (entry.pngBytes.isNotEmpty()) {
                        entry.pngBytes
                    } else {
                        withContext(Dispatchers.Default) {
                            val data = entry.textureData.takeIf { it.levels.isNotEmpty() }
                                ?: host.resolveLocalTextureData(pending.localTextureId)
                            if (data != null) {
                                LocalTextureBitmapHelper.encodeTextureDataToPngBytes(data)
                            } else {
                                ByteArray(0)
                            }
                        }
                    }
                    if (pngBytes.isNotEmpty()) {
                        ingestCapturedImageBytes(
                            pngBytes = pngBytes,
                            displayName = "${entry.displayName}.png",
                            localTextureId = entry.id,
                            localTextureDisplayName = entry.displayName,
                        )
                    } else {
                        clearBulkQueue()
                        kind = UploadAssetKind.IMAGE
                        promotingLocalTextureId = null
                        promotingLocalTextureName = null
                        parseError = ctx.getString(R.string.world_build_studio_local_texture_load_failed)
                    }
                } else {
                    clearBulkQueue()
                    kind = UploadAssetKind.IMAGE
                    promotingLocalTextureId = null
                    promotingLocalTextureName = null
                    parseError = ctx.getString(R.string.world_build_studio_local_texture_load_failed)
                }
            }

            is PendingInboundUpload.LocalPbrMaterialPromotion -> {
                resetBeforePbrStaging()
                transcodingBusy = true
                val encodedPack = withContext(Dispatchers.Default) {
                    runCatching { PbrPackUploadCoordinator.stageLocalPbrMaterial(host, pending.localMaterialId) }
                }
                transcodingBusy = false
                applyStagedPbrPack(encodedPack)
            }

            is PendingInboundUpload.LocalMeshPromotion -> {
                clearBulkQueue()
                kind = UploadAssetKind.MESH
                sharedBannerKind = null
                sharedSourceLabel = null
                promotingLocalTextureId = null
                promotingLocalTextureName = null
                val entry = host.session.localMeshes.get(pending.localMeshId)
                if (entry == null || entry.sourceBytes.isEmpty()) {
                    parseError = ctx.getString(R.string.world_local_mesh_load_failed)
                } else {
                    val pickedName = entry.sourceFileName.ifBlank { "${entry.displayName}.dae" }
                    val bytes = entry.sourceBytes
                    fileName = pickedName
                    assetName = entry.displayName.ifBlank {
                        pickedName.substringBeforeLast('.').ifBlank { pickedName }
                    }.take(63)
                    rawBytes = bytes
                    imagePreviewBitmap = null
                    parseError = null
                    uploadError = null
                    statusNotice = null
                    invalidateQuote()

                    val promotedOptions = entry.uploadOptions.copy(
                        includeSkinWeights = entry.isRigged || entry.uploadOptions.includeSkinWeights,
                    )
                    meshUploadOptions = promotedOptions

                    if (AssetUploadLogic.isColladaSource(pickedName, bytes)) {
                        runColladaConversion(bytes, pickedName, colladaOptions, promotedOptions)
                    } else {
                        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
                        val result = withContext(Dispatchers.Default) {
                            try {
                                Result.success(
                                    AssetUploadLogic.prepareDirectGltfMesh(
                                        bytes = bytes,
                                        fileName = pickedName,
                                        meshUploadOptions = promotedOptions,
                                    ),
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (err: Exception) {
                                Result.failure(err)
                            }
                        }
                        result.onSuccess { mesh ->
                            inspection = mesh
                            rawBytes = null
                            meshStage = MeshConversionStage.DIRECT_GLTF_READY
                            statusNotice = ctx.resources.getQuantityString(
                                R.plurals.commerce_upload_notice_packaged_mesh,
                                mesh.lodPackage.highTriangles,
                                mesh.lodPackage.highTriangles,
                                mesh.lodPackage.physicsHullVertices,
                            )
                        }.onFailure { err ->
                            inspection = null
                            rawBytes = null
                            meshStage = MeshConversionStage.CONVERSION_FAILED
                            parseError = err.toUserFacingError(
                                context = ctx,
                                fallbackResId = R.string.commerce_upload_error_parse_gltf,
                                logTag = "MeshUploadDialog",
                            )
                        }
                    }
                }
            }

            is PendingInboundUpload.SharedText -> {
                clearBulkQueue()
                kind = UploadAssetKind.TEXT
                sharedBannerKind = UploadAssetKind.TEXT
                sharedSourceLabel = null
                val bytes = pending.text.toByteArray(Charsets.UTF_8)
                val cleanTitle = (pending.subject ?: ctx.getString(R.string.commerce_upload_default_shared_note)).take(63)
                fileName = "$cleanTitle.txt"
                assetName = cleanTitle
                rawBytes = bytes
                imagePreviewBitmap = null
                parseError = null
                uploadError = null
                statusNotice = null
                meshStage = MeshConversionStage.NO_FILE
                invalidateQuote()
                inspection = withContext(Dispatchers.Default) {
                    AssetUploadLogic.inspectText(bytes, "$cleanTitle.txt")
                }
            }
        }
    }

    // Zero-permission SAF picker for custom per-LOD or custom physics mesh files (.dae/.glb/.gltf)
    val customMeshSlotPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetTier = pendingCustomLodTier
        val targetPhysics = pendingCustomPhysicsPick
        pendingCustomLodTier = null
        pendingCustomPhysicsPick = false
        if (uri == null || (targetTier == null && !targetPhysics)) return@rememberLauncherForActivityResult
        parseError = null
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val metadata = queryPickedUriMetadata(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                    )
                    val activeTier = host.deviceTierState.value
                    val maxBytes = AssetUploadLogic.maxIngestionBytes(UploadAssetKind.MESH, activeTier)
                    val reported = metadata.reportedSizeBytes
                    if (reported != null && reported > maxBytes) {
                        return@withContext Result.failure(
                            IllegalArgumentException(AssetUploadLogic.formatTooLargeError(UploadAssetKind.MESH, maxBytes)),
                        )
                    }
                    val read = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                    } ?: BoundedReadResult.Empty
                    when (read) {
                        BoundedReadResult.Empty ->
                            Result.failure(
                                IllegalArgumentException(ctx.getString(R.string.commerce_upload_error_selected_file_empty)),
                            )

                        is BoundedReadResult.TooLarge ->
                            Result.failure(
                                IllegalArgumentException(AssetUploadLogic.formatTooLargeError(UploadAssetKind.MESH, read.maxBytes)),
                            )

                        is BoundedReadResult.Success -> Result.success(metadata.displayName to read.bytes)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            loaded.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.commerce_upload_error_parse_gltf,
                    logTag = "MeshUploadDialog",
                )
            }.onSuccess { (pickedName, bytes) ->
                val parsed = withContext(Dispatchers.Default) {
                    try {
                        Result.success(
                            AssetUploadLogic.parseAndValidateCustomMeshFile(
                                bytes = bytes,
                                fileName = pickedName,
                                colladaOptions = colladaOptions,
                                deviceTier = host.deviceTierState.value,
                            ),
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        Result.failure(err)
                    }
                }
                parsed.onFailure { err ->
                    parseError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_parse_gltf,
                        logTag = "MeshUploadDialog",
                    )
                }.onSuccess { model ->
                    val nextOpts = if (targetPhysics) {
                        meshUploadOptions.copy(
                            physicsSource = MeshPhysicsSource.CUSTOM_FILE,
                            customPhysicsModel = model,
                            customPhysicsFileName = pickedName,
                        )
                    } else {
                        val tier = requireNotNull(targetTier)
                        val existing = meshUploadOptions.lodOption(tier)
                        meshUploadOptions.withLodOption(
                            tier,
                            existing.copy(
                                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                                customModel = model,
                                customFileName = pickedName,
                            ),
                        )
                    }
                    val slotLabel = if (targetPhysics) {
                        ctx.getString(R.string.commerce_upload_mesh_tab_physics)
                    } else {
                        when (requireNotNull(targetTier)) {
                            MeshLodTier.HIGH -> ctx.getString(R.string.commerce_upload_mesh_lod_high)
                            MeshLodTier.MEDIUM -> ctx.getString(R.string.commerce_upload_mesh_lod_medium)
                            MeshLodTier.LOW -> ctx.getString(R.string.commerce_upload_mesh_lod_low)
                            MeshLodTier.LOWEST -> ctx.getString(R.string.commerce_upload_mesh_lod_lowest)
                        }
                    }
                    statusNotice = ctx.getString(R.string.commerce_upload_mesh_custom_file_loaded, pickedName, slotLabel)
                    applyMeshUploadOptions(nextOpts)
                }
            }
        }
    }

    // Zero-permission SAF export for saving converted glTF 2.0 (.glb) locally
    val glbSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { uri ->
        val glb = (inspection as? AssetInspection.Mesh)?.glbBytes
        if (uri == null || glb == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                SafDocumentWriter.writeBytes(
                    context = ctx,
                    uri = uri,
                    bytes = glb,
                    openErrorMessage = ctx.getString(R.string.commerce_upload_error_open_output_stream),
                )
            }
            saved.onSuccess {
                statusNotice = ctx.getString(R.string.commerce_upload_notice_saved_glb, AssetUploadLogic.formatByteSize(glb.size))
            }.onFailure { err ->
                uploadError = ctx.getString(
                    R.string.commerce_upload_error_save_glb,
                    err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_write_failed,
                        logTag = "MeshUploadDialog",
                    ),
                )
            }
        }
    }

    val targetFolderId: UUID? = if (useCurrentFolder) initialFolderId else null
    val isDetectedScript = (inspection as? AssetInspection.Text)?.isScript == true
    val targetFolderName = remember(targetFolderId, inventory, kind, isDetectedScript, ctx) {
        if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: ctx.getString(R.string.upload_folder_current)
        } else if (kind == UploadAssetKind.TEXT && isDetectedScript) {
            inventory.personalSystemFolder(10)?.name ?: ctx.getString(R.string.commerce_upload_folder_scripts)
        } else {
            inventory.personalSystemFolder(kind.defaultFolderType)?.name
                ?: kind.defaultFolderLabelLocalized(ctx)
        }
    }

    val activePbrPack = if (kind == UploadAssetKind.MATERIAL) pbrPackSession else null
    val payloadReadyForQuote = !transcodingBusy && (
        activePbrPack?.hasAllRemainingPayloads == true ||
            AssetUploadLogic.isPayloadReadyForQuote(kind, meshStage, inspection, rawBytes, parseError)
        )

    val canConfirmUpload = !transcodingBusy && if (activePbrPack != null) {
        activePbrPack.isFullyQuoted &&
            quoteState is UploadQuoteState.Quoted &&
            (balanceLinden == null || balanceLinden!! >= activePbrPack.totalRemainingFeeLinden)
    } else {
        AssetUploadLogic.isReadyForGridUpload(kind, meshStage, inspection, rawBytes, parseError, quoteState, balanceLinden)
    }

    val requestFeeQuote: () -> Unit = {
        val currentInspection = inspection
        val currentPack = activePbrPack
        if (payloadReadyForQuote && hasUploadCap && !uploading && quoteState !is UploadQuoteState.Quoting) {
            uploadError = null
            quoteState = UploadQuoteState.Quoting
            scope.launch {
                if (balanceLinden == null) {
                    host.session.refreshBalance()
                }
                val cleanName = assetName
                    .ifBlank { ctx.getString(R.string.commerce_upload_default_asset_name) }
                    .take(63)
                val cleanDesc = assetDesc.take(127)
                val permMask = AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer)
                try {
                    if (currentPack != null) {
                        val (quotedPack, combinedQuote, notice) = PbrPackUploadCoordinator.quotePackForUi(
                            host = host,
                            session = currentPack,
                            packName = cleanName,
                            description = cleanDesc,
                            targetFolderId = targetFolderId,
                            nextOwnerMask = permMask,
                            ctx = ctx,
                        )
                        pbrPackSession = quotedPack
                        quoteState = UploadQuoteState.Quoted(combinedQuote)
                        statusNotice = notice
                    } else {
                        val quote = AssetUploadLogic.requestSingleAssetUploadQuote(
                            session = host.session,
                            kind = kind,
                            inspection = currentInspection,
                            cleanName = cleanName,
                            cleanDesc = cleanDesc,
                            targetFolderId = targetFolderId,
                            permMask = permMask,
                            meshIncompleteMsg = ctx.getString(R.string.commerce_upload_error_mesh_packaging_incomplete),
                            meshUploadOptions = meshUploadOptions,
                            textureTranscoder = { idx, raw ->
                                withContext(Dispatchers.Default) { transcodeEmbeddedTextureToJ2c(raw, index = idx) }
                            },
                            onMeshPreparedForQuote = { updatedMesh -> inspection = updatedMesh },
                        )
                        quoteState = UploadQuoteState.Quoted(quote)
                        statusNotice = ctx.getString(R.string.commerce_upload_notice_quoted, AssetUploadLogic.formatLindenOrPlaceholder(quote.uploadPrice), cleanName)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val friendlyError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_quote_failed,
                        logTag = "MeshUploadDialog",
                    )
                    quoteState = UploadQuoteState.Failed(
                        message = friendlyError,
                        reason = UploadQuoteFailureReason.QuoteFetchFailed(friendlyError),
                    )
                }
            }
        }
    }

    fun executeConfirmedUpload(
        quote: AssetUploadQuote,
        payloadBytes: ByteArray,
        currentInspection: AssetInspection?,
    ) {
        if (uploading) return
        uploadError = null
        uploading = true
        quoteState = UploadQuoteState.Uploading(quote)
        host.reportAssetUploadQuoteState(UploadQuoteState.Uploading(quote))
        scope.launch {
            try {
                val result = host.session.confirmAssetUpload(quote = quote, payload = payloadBytes)
                val wasCollada = (currentInspection as? AssetInspection.Mesh)?.isColladaSource == true
                receipts = listOf(
                    UploadedAssetReceipt(
                        kind = kind,
                        name = quote.name,
                        assetId = result.assetId,
                        convertedFromCollada = wasCollada,
                    ),
                ) + receipts.take(9)
                quoteState = UploadQuoteState.Idle
                val resolvedFolderLabel = inventory.folders[result.folderId]?.name ?: targetFolderName
                val activeLocalId = promotingLocalTextureId
                if (activeLocalId != null) {
                    val dispatch = host.completeLocalTexturePromotion(activeLocalId, result.assetId)
                    promotingLocalTextureId = null
                    promotingLocalTextureName = null
                    when (dispatch.kind) {
                        PromotionDispatchKind.FULLY_DISPATCHED -> {
                            statusNotice = ctx.resources.getQuantityString(
                                R.plurals.upload_local_texture_promoted_status,
                                dispatch.dispatchedPrims,
                                quote.name,
                                dispatch.dispatchedPrims,
                            )
                        }

                        PromotionDispatchKind.NOTHING_BOUND -> {
                            statusNotice = ctx.getString(
                                R.string.commerce_upload_notice_uploaded,
                                quote.name,
                                resolvedFolderLabel,
                            )
                        }

                        PromotionDispatchKind.PARTIALLY_DISPATCHED,
                        PromotionDispatchKind.NONE_DISPATCHED,
                        -> {
                            uploadError = ctx.resources.getQuantityString(
                                R.plurals.upload_local_texture_promotion_shortfall_status,
                                dispatch.boundPrims,
                                quote.name,
                                dispatch.dispatchedPrims,
                                dispatch.boundPrims,
                            )
                        }
                    }
                } else {
                    statusNotice = ctx.getString(R.string.commerce_upload_notice_uploaded, quote.name, resolvedFolderLabel)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val nextState = AssetUploadLogic.transitionAfterUploadFailure(e)
                quoteState = nextState
                uploadError = when (nextState) {
                    is UploadQuoteState.Expired -> nextState.reason.formatLocalized(ctx)

                    is UploadQuoteState.Failed -> nextState.reason.formatLocalized(ctx)

                    else -> e.toUserFacingError(
                        context = ctx,
                        fallbackMessage = UploadQuoteFailureReason.UploadFailed(null).formatLocalized(ctx),
                        logTag = "MeshUploadDialog",
                    )
                }
            } finally {
                uploading = false
                host.reportAssetUploadQuoteState(UploadQuoteState.Idle)
            }
        }
    }

    fun executeConfirmedPbrPackUpload(packSession: PbrPackUploadSession, combinedQuote: AssetUploadQuote) {
        if (uploading) return
        PbrPackUploadCoordinator.launchConfirmedPackUpload(
            scope = scope, host = host, packSession = packSession, combinedQuote = combinedQuote,
            ledger = ledgerNotices, guardrailConfig = spendGuardrails, description = assetDesc.take(127),
            targetFolderId = targetFolderId, targetFolderName = targetFolderName,
            nextOwnerMask = AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer),
            ctx = ctx,
            onStart = {
                uploadError = null
                uploading = true
                quoteState = UploadQuoteState.Uploading(combinedQuote)
            },
            onComplete = { ui ->
                pbrPackSession = ui.nextSession
                quoteState = UploadQuoteState.Idle
                ui.receipt?.let { receipts = listOf(it) + receipts.take(9) }
                ui.statusNotice?.let { statusNotice = it }
                ui.uploadError?.let { uploadError = it }
            },
            onFinally = { uploading = false },
        )
    }

    val confirmAndUpload: () -> Unit = {
        val currentQuote = (quoteState as? UploadQuoteState.Quoted)?.quote
        val currentInspection = inspection
        val currentPack = activePbrPack
        if (canConfirmUpload && currentQuote != null && !uploading) {
            val payloadBytes = if (currentPack == null) {
                AssetUploadLogic.resolveSingleAssetPayloadBytes(kind, currentInspection, rawBytes)
            } else {
                null
            }
            if (currentPack == null && (payloadBytes == null || payloadBytes.isEmpty())) {
                uploadError = ctx.getString(R.string.commerce_upload_error_empty_payload)
            } else {
                quoteState = UploadQuoteState.Confirming(currentQuote)
                host.openPaymentModal(
                    PaymentTarget.AssetUploadFee(
                        assetName = currentPack?.packName ?: currentQuote.name,
                        assetTypeLabel = kind.shortLabelLocalized(ctx),
                        quotedFeeLinden = currentPack?.totalRemainingFeeLinden ?: currentQuote.uploadPrice,
                        targetFolderName = targetFolderName,
                        onConfirmUpload = {
                            if (currentPack != null) {
                                executeConfirmedPbrPackUpload(currentPack, currentQuote)
                            } else {
                                executeConfirmedUpload(currentQuote, requireNotNull(payloadBytes), currentInspection)
                            }
                        },
                        onCancelUpload = {
                            quoteState = AssetUploadLogic.transitionAfterCancel(quoteState)
                            statusNotice = ctx.getString(R.string.commerce_upload_notice_cancelled)
                        },
                    ),
                )
            }
        }
    }

    fun quoteAndConfirmBulkUpload(onlyFailed: Boolean = false) {
        val resolvedDestLabel = if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: ctx.getString(R.string.upload_folder_current)
        } else {
            ctx.getString(R.string.upload_bulk_dest_default)
        }
        bulkController.quoteAndConfirm(
            onlyFailed = onlyFailed,
            hasUploadCap = hasUploadCap,
            isUploading = uploading,
            assetDesc = assetDesc,
            targetFolderId = targetFolderId,
            resolvedDestLabel = resolvedDestLabel,
            permMask = resolveBulkBatchNextOwnerMask(
                permManuallyEdited = permManuallyEdited,
                permModify = permModify,
                permCopy = permCopy,
                permTransfer = permTransfer,
            ),
            balanceLinden = balanceLinden,
            onStartUploading = { uploading = true },
            onFinishUploading = { uploading = false },
            onStatusNotice = { statusNotice = it },
            onClearUploadError = { uploadError = null },
            onReceiptAdded = { receipt -> receipts = listOf(receipt) + receipts.take(19) },
        )
    }

    val sourceAndConversionPane: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            UploadCategorySelectorSection(
                selectedKind = kind,
                onSelectKind = { assetKind ->
                    if (kind != assetKind) {
                        resetBeforePbrStaging()
                        kind = assetKind
                        fileName = ""
                        rawBytes = null
                        inspection = null
                        imagePreviewBitmap = null
                        pbrPackSession = null
                        meshUploadOptions = MeshUploadOptions()
                        meshStage = MeshConversionStage.NO_FILE
                    }
                },
            )

            ThemedSectionTitle(stringResource(R.string.world_upload_step_choose_file))
            AssetUploadFilePickerControls(
                kind = kind,
                fileName = fileName,
                onPickPhoto = {
                    val _ = photoPicker.safeLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) {
                        parseError = ctx.getString(R.string.picker_photo_unavailable)
                    }
                },
                onCaptureCamera = { requestCameraCapture() },
                onScanPbrMaterial = { requestCameraCapture { showPbrScannerDialog = true } },
                onRecordMic = { requestMicRecord() },
                onPickDocument = {
                    val filter = if (kind == UploadAssetKind.IMAGE) arrayOf("image/*", "*/*") else mimeFilterForKind(kind)
                    val _ = documentPicker.safeLaunch(filter) {
                        parseError = ctx.getString(R.string.picker_file_unavailable)
                    }
                },
            )

            if (transcodingBusy) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth(),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(R.string.upload_encoding_on_device, kind.shortLabelLocalized()),
                )
            }

            parseError?.let { err ->
                Text(
                    text = err,
                    color = cs.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_parse_error"),
                )
            }

            if (arPreviewSubject != null) {
                val activeSubject = arPreviewSubject!!
                ArSpatialInspectorSheet(
                    subject = activeSubject,
                    onDismiss = { arPreviewSubject = null },
                    deviceTier = deviceTier,
                    memoryBudgetProfile = host.memoryBudgetProfile,
                    assetCacheManager = host.caches,
                    filamentApiPreference = filamentApiPreference,
                    trimEventFlow = host.buildStudioTrimEvent,
                    registerAsActiveEngine = { engine -> host.registerActiveRenderEngine(engine) },
                    unregisterAsActiveEngine = { engine -> host.unregisterActiveRenderEngine(engine) },
                    hasRequestedCameraPermission = { host.hasRequestedCameraPermission() },
                    markCameraPermissionRequested = { host.markCameraPermissionRequested() },
                )
            }

            if (kind == UploadAssetKind.MESH) {
                ColladaToGltfPipelineCard(
                    fileName = fileName,
                    rawByteSize = rawBytes?.size ?: (inspection as? AssetInspection.Mesh)?.glbBytes?.size ?: 0,
                    stage = meshStage,
                    options = colladaOptions,
                    meshInspection = inspection as? AssetInspection.Mesh,
                    meshUploadOptions = meshUploadOptions,
                    onOptionsChanged = { nextOpts ->
                        colladaOptions = nextOpts
                        invalidateQuote()
                        if (rawBytes != null && AssetUploadLogic.isColladaSource(fileName, rawBytes!!)) {
                            meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION
                            statusNotice = ctx.getString(R.string.commerce_upload_notice_conversion_options_updated)
                        }
                    },
                    onMeshUploadOptionsChanged = { nextMeshOpts ->
                        applyMeshUploadOptions(nextMeshOpts)
                    },
                    onPickCustomLodFile = { tier ->
                        pendingCustomPhysicsPick = false
                        pendingCustomLodTier = tier
                        val _ = customMeshSlotPicker.safeLaunch(mimeFilterForKind(UploadAssetKind.MESH)) {
                            pendingCustomLodTier = null
                            parseError = ctx.getString(R.string.picker_file_unavailable)
                        }
                    },
                    onPickCustomPhysicsFile = {
                        pendingCustomLodTier = null
                        pendingCustomPhysicsPick = true
                        val _ = customMeshSlotPicker.safeLaunch(mimeFilterForKind(UploadAssetKind.MESH)) {
                            pendingCustomPhysicsPick = false
                            parseError = ctx.getString(R.string.picker_file_unavailable)
                        }
                    },
                    onRunConversion = {
                        val bytes = rawBytes
                        if (bytes != null) {
                            runColladaConversion(bytes, fileName.ifBlank { "mesh.dae" }, colladaOptions, meshUploadOptions)
                        }
                    },
                    onExportGlb = {
                        val suggested = (assetName.ifBlank { "converted_mesh" }) + ".glb"
                        val _ = glbSaver.safeLaunch(suggested) { uploadError = ctx.getString(R.string.picker_file_unavailable) }
                    },
                    onPreviewInAr = {
                        val mesh = inspection as? AssetInspection.Mesh
                        if (mesh != null && mesh.llMeshBytes.isNotEmpty()) {
                            val title = assetName.ifBlank {
                                fileName.ifBlank { "Mesh Upload" }
                            }
                            arPreviewSubject = ArSpatialSubjectAdapter.fromMeshUpload(
                                title = title,
                                llMeshBytes = mesh.llMeshBytes,
                                boundsSizeMeters = mesh.lodPackage.boundsSize,
                                highTriangles = mesh.lodPackage.highTriangles,
                                mediumTriangles = mesh.lodPackage.mediumTriangles,
                                lowTriangles = mesh.lodPackage.lowTriangles,
                                lowestTriangles = mesh.lodPackage.lowestTriangles,
                            )
                        }
                    },
                )
            } else if (activePbrPack != null) {
                PbrPackUploadSummaryCard(
                    pack = activePbrPack,
                    onToggleApplyAfterUpload = { enabled ->
                        pbrPackSession = activePbrPack.copy(applyToPreviewedFacesAfterUpload = enabled)
                    },
                )
            } else {
                inspection?.let { info ->
                    NonMeshAssetInspectionCard(
                        inspection = info,
                        imagePreviewBitmap = imagePreviewBitmap,
                        bvhOptions = bvhOptions,
                        onBvhOptionsChanged = { nextOpts ->
                            bvhOptions = nextOpts
                            val bytes = rawBytes
                            if (bytes != null && kind == UploadAssetKind.ANIMATION) {
                                runBvhEncode(bytes, fileName.ifBlank { "animation.bvh" }, nextOpts)
                            }
                        },
                    )
                }
            }
        }
    }

    val metadataAndUploadPane: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedSectionTitle(stringResource(R.string.upload_section_details))

            UploadGridCapabilityPill(
                hasUploadCap = hasUploadCap,
                connected = connState == ConnectionState.CONNECTED,
                targetFolderName = targetFolderName,
            )

            UploadStudioFolderAndMetadataFields(
                host = host,
                initialFolderId = initialFolderId,
                useCurrentFolder = useCurrentFolder,
                onUseCurrentFolderChange = { useCurrentFolder = it },
                kind = kind,
                assetName = assetName,
                onAssetNameChange = { assetName = it },
                assetDesc = assetDesc,
                onAssetDescChange = { assetDesc = it },
                invalidateQuote = { invalidateQuote() },
            )

            UploadStudioNextOwnerPermissionsRow(
                permModify = permModify,
                permCopy = permCopy,
                permTransfer = permTransfer,
                onToggleModify = {
                    permModify = !permModify
                    permManuallyEdited = true
                    invalidateQuote()
                },
                onToggleCopy = {
                    permCopy = !permCopy
                    if (!permCopy && !permTransfer) permTransfer = true
                    permManuallyEdited = true
                    invalidateQuote()
                },
                onToggleTransfer = {
                    permTransfer = !permTransfer
                    if (!permCopy && !permTransfer) permCopy = true
                    permManuallyEdited = true
                    invalidateQuote()
                },
            )

            UploadStudioStatusAndReceiptsSection(
                kind = kind,
                quoteState = quoteState,
                uploading = uploading,
                statusNotice = statusNotice,
                uploadError = uploadError,
                receipts = receipts,
                onCopyUuid = { uuid ->
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(
                        ClipData.newPlainText(
                            ctx.getString(R.string.inventory_properties_asset_uuid),
                            uuid.toString(),
                        ),
                    )
                    statusNotice = ctx.getString(R.string.commerce_upload_notice_copied_uuid, uuid.toString())
                },
            )
        }
    }

    PredictiveBackSheetContainer(
        enabled = onClose != null,
        onDismiss = { onClose?.invoke() },
        modifier = Modifier.fillMaxSize(),
    ) {
        val windowLayoutClass = LocalWindowLayoutClass.current
        val splitSelection = LocalNonWorldSplitSelection.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(LocalLinkpointDensity.current.cardPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val isWide =
                windowLayoutClass.canUseInternalTwoPaneSplit(maxWidth, splitSelection) && maxWidth >= 820.dp
            val isBulkMode = bulkController.queue.isNotEmpty()
            val currentFolderDisplayName = remember(initialFolderId, inventory) {
                initialFolderId?.let { inventory.folders[it]?.name }
            }
            ThemedToolPanel(
                title = stringResource(R.string.upload_panel_title),
                subtitle = if (isBulkMode) {
                    stringResource(R.string.upload_bulk_queue_subtitle)
                } else {
                    stringResource(R.string.upload_panel_subtitle)
                },
                onClose = onClose,
                applyReadingMeasure = !isWide,
                compactHeightScrollAdaptive = true,
                headerActions = {
                    UploadStudioHeaderBalancePill(
                        connected = connState == ConnectionState.CONNECTED,
                        balanceLinden = balanceLinden,
                        onRefresh = { host.session.refreshBalance() },
                    )
                },
                footer = if (!isBulkMode) {
                    {
                        ServerFeeQuoteTray(
                            quoteState = quoteState,
                            balanceLinden = balanceLinden,
                            payloadReadyForQuote = payloadReadyForQuote,
                            canConfirmUpload = canConfirmUpload,
                            hasUploadCap = hasUploadCap,
                            uploading = uploading,
                            onRequestQuote = requestFeeQuote,
                            onConfirmUpload = confirmAndUpload,
                            onRefreshBalance = { host.session.refreshBalance() },
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .widthIn(
                        max = effectiveResponsiveMaxWidth(
                            maxWidth = if (isWide) 1160.dp else 720.dp,
                            lookMeasure = LocalLinkpointLook.current.measure,
                            respectLookMeasure = !isWide,
                        ),
                    )
                    .fillMaxSize()
                    .testTag("asset_upload_screen"),
            ) {
                val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                Column(
                    modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    promotingLocalTextureName?.let { localName ->
                        LocalTexturePromotionBanner(localName = localName)
                    }
                    sharedBannerKind?.let { bannerKind ->
                        UploadStudioSharedSourceBanner(
                            bannerKind = bannerKind,
                            sharedSourceLabel = sharedSourceLabel,
                        )
                    }
                    if (isBulkMode) {
                        val bulkBusy = uploading || bulkController.preparing || bulkController.quoteState is BatchUploadQuoteState.Quoting
                        BulkUploadStudioPane(
                            items = bulkController.queue,
                            thumbnails = bulkController.thumbnails,
                            batchQuoteState = bulkController.quoteState,
                            balanceLinden = balanceLinden,
                            hasUploadCap = hasUploadCap,
                            bulkBusy = bulkBusy,
                            bulkPreparing = bulkController.preparing,
                            initialFolderId = initialFolderId,
                            currentFolderDisplayName = currentFolderDisplayName,
                            useCurrentFolder = useCurrentFolder,
                            permModify = permModify,
                            permCopy = permCopy,
                            permTransfer = permTransfer,
                            statusNotice = statusNotice,
                            receipts = receipts,
                            onAddPhotos = {
                                val _ = photoPicker.safeLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) {
                                    parseError = ctx.getString(R.string.picker_photo_unavailable)
                                }
                            },
                            onAddFiles = {
                                val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                                    parseError = ctx.getString(R.string.picker_file_unavailable)
                                }
                            },
                            onRenameItem = bulkController::renameItem,
                            onToggleSkipItem = bulkController::toggleSkipItem,
                            onRemoveItem = bulkController::removeItem,
                            onClearQueue = ::clearBulkQueue,
                            onUseCurrentFolderChange = {
                                useCurrentFolder = it
                                bulkController.invalidateQuotes()
                            },
                            onToggleModify = {
                                permModify = !permModify
                                permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleCopy = {
                                permCopy = !permCopy
                                if (!permCopy && !permTransfer) permTransfer = true
                                permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleTransfer = {
                                permTransfer = !permTransfer
                                if (!permCopy && !permTransfer) permCopy = true
                                permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onCopyReceiptUuid = { uuid ->
                                val cm = ctx.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        ctx.getString(R.string.inventory_properties_asset_uuid),
                                        uuid.toString(),
                                    ),
                                )
                                statusNotice = ctx.getString(R.string.commerce_upload_notice_copied_uuid, uuid.toString())
                            },
                            onQuoteOrConfirmUpload = { quoteAndConfirmBulkUpload(onlyFailed = false) },
                            onRetryFailed = { quoteAndConfirmBulkUpload(onlyFailed = true) },
                            onRefreshBalance = { host.session.refreshBalance() },
                            modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                        )
                    } else {
                        UploadStudioResponsivePanes(
                            isWide = isWide,
                            sourcePane = sourceAndConversionPane,
                            metadataPane = metadataAndUploadPane,
                            modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    AssetUploadCaptureDialogs(
        host = host,
        showCameraCaptureDialog = showCameraCaptureDialog,
        showMicRecordDialog = showMicRecordDialog,
        audioFocusCoordinator = host.audioFocusCoordinator,
        onCameraCaptured = { pngBytes, capturedName ->
            showCameraCaptureDialog = false
            ingestCapturedImageBytes(pngBytes = pngBytes, displayName = capturedName)
        },
        onDismissCamera = { showCameraCaptureDialog = false },
        onMicRecorded = { wavBytes, recordedName ->
            showMicRecordDialog = false
            ingestRecordedSoundWav(wavBytes = wavBytes, displayName = recordedName)
        },
        onDismissMic = { showMicRecordDialog = false },
    )

    PbrScannerDialogHost(
        visible = showPbrScannerDialog,
        maxDimension = host.session.localTextures.maxDimension,
        memoryTrimEvents = host.creativeToolTrimEvent,
        onDismiss = { showPbrScannerDialog = false },
        onPbrCaptured = { maps, label -> ingestSynthesizedPbrMaps(maps = maps, displayName = label) },
    )
}

@Composable
private fun UploadCategorySelectorSection(
    selectedKind: UploadAssetKind,
    onSelectKind: (UploadAssetKind) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(stringResource(R.string.world_upload_step_select_category))
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        for (assetKind in UploadAssetKind.entries) {
            ThemedHudChip(
                label = assetKind.shortLabelLocalized(),
                icon = iconForKind(assetKind),
                selected = selectedKind == assetKind,
                role = Role.Tab,
                onClick = { onSelectKind(assetKind) },
                modifier = Modifier.testTag("upload_kind_${assetKind.name.lowercase()}"),
            )
        }
    }

    Text(
        text = "${selectedKind.titleLocalized()} · ${selectedKind.extensionsLabel}",
        style = MaterialTheme.typography.labelMedium,
        color = cs.primary,
    )
    Text(
        text = selectedKind.hintLocalized(),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
    )
}

@Composable
private fun UploadStudioFolderAndMetadataFields(
    host: ViewerHost,
    initialFolderId: UUID?,
    useCurrentFolder: Boolean,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    kind: UploadAssetKind,
    assetName: String,
    onAssetNameChange: (String) -> Unit,
    assetDesc: String,
    onAssetDescChange: (String) -> Unit,
    invalidateQuote: () -> Unit,
) {
    if (initialFolderId != null) {
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
        ) {
            ThemedHudChip(
                label = stringResource(R.string.upload_folder_current),
                selected = useCurrentFolder,
                role = Role.RadioButton,
                onClick = {
                    onUseCurrentFolderChange(true)
                    invalidateQuote()
                },
                modifier = Modifier.testTag("upload_folder_current"),
            )
            ThemedHudChip(
                label = stringResource(R.string.upload_folder_default, kind.defaultFolderLabelLocalized()),
                selected = !useCurrentFolder,
                role = Role.RadioButton,
                onClick = {
                    onUseCurrentFolderChange(false)
                    invalidateQuote()
                },
                modifier = Modifier.testTag("upload_folder_default"),
            )
        }
    }

    ThemedTextField(
        value = assetName,
        onValueChange = {
            onAssetNameChange(it.take(63))
            invalidateQuote()
        },
        label = { Text(stringResource(R.string.commerce_mesh_upload_inventory_item_name)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_name_input"),
    )
    ThemedTextField(
        value = assetDesc,
        onValueChange = {
            onAssetDescChange(it.take(127))
            invalidateQuote()
        },
        label = { Text(stringResource(R.string.commerce_mesh_upload_description)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_desc_input"),
    )
}

@Composable
private fun UploadGridCapabilityPill(
    hasUploadCap: Boolean,
    connected: Boolean,
    targetFolderName: String,
) {
    ThemedStatusCard(
        tone = if (hasUploadCap) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.small,
        blendFraction = if (hasUploadCap) 0.14f else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_grid_capability_pill"),
    ) { colors ->
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointLook.current.densityTokens.rowVerticalPadding,
                vertical = LocalLinkpointLook.current.densityTokens.menuItemVerticalPadding,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = if (hasUploadCap) Icons.Filled.CheckCircle else LinkpointIcons.Status.CloudOffline,
                contentDescription = null,
                tint = colors.iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = if (hasUploadCap) {
                    stringResource(R.string.upload_grid_ready, targetFolderName)
                } else if (connected) {
                    stringResource(R.string.upload_grid_no_cap)
                } else {
                    stringResource(R.string.upload_grid_offline)
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.primaryTextColor,
            )
        }
    }
}

@Composable
private fun AssetUploadFilePickerControls(
    kind: UploadAssetKind,
    fileName: String,
    onPickPhoto: () -> Unit,
    onCaptureCamera: () -> Unit,
    onScanPbrMaterial: () -> Unit,
    onRecordMic: () -> Unit,
    onPickDocument: () -> Unit,
) {
    when (kind) {
        UploadAssetKind.IMAGE -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedButton(
                        onClick = onPickPhoto,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_pick_photo_btn"),
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.commerce_mesh_upload_photo_picker))
                    }
                    ThemedButton(
                        onClick = onCaptureCamera,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_capture_camera_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_capture_camera))
                    }
                }
                ThemedButton(
                    onClick = onPickDocument,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_pick_file_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.commerce_mesh_upload_files_tga_j2k))
                }
            }
        }

        UploadAssetKind.SOUND -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onRecordMic,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_record_mic_btn"),
                ) {
                    Icon(LinkpointIcons.Media.VoiceMic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.upload_record_mic))
                }
                ThemedButton(
                    onClick = onPickDocument,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_pick_file_btn"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (fileName.isBlank()) {
                            stringResource(R.string.upload_choose_file, kind.shortLabelLocalized())
                        } else {
                            stringResource(R.string.upload_selected_file, fileName)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        UploadAssetKind.MATERIAL -> PbrMaterialFilePickerRow(
            fileName = fileName,
            kindLabel = kind.shortLabelLocalized(),
            onScanPbrMaterial = onScanPbrMaterial,
            onPickDocument = onPickDocument,
        )

        else -> {
            ThemedButton(
                onClick = onPickDocument,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("upload_pick_file_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.itemSpacing))
                Text(
                    text = if (fileName.isBlank()) {
                        stringResource(R.string.upload_choose_file, kind.shortLabelLocalized())
                    } else {
                        stringResource(R.string.upload_selected_file, fileName)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UploadStudioNextOwnerPermissionsRow(
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
    onToggleModify: () -> Unit,
    onToggleCopy: () -> Unit,
    onToggleTransfer: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Text(
        text = stringResource(R.string.commerce_mesh_upload_next_owner_permissions),
        style = MaterialTheme.typography.labelMedium,
        color = cs.onSurfaceVariant,
    )
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        ThemedHudChip(
            label = stringResource(R.string.upload_perm_modify),
            checked = permModify,
            onClick = onToggleModify,
            modifier = Modifier.testTag("upload_perm_modify"),
        )
        ThemedHudChip(
            label = stringResource(R.string.upload_perm_copy),
            checked = permCopy,
            onClick = onToggleCopy,
            modifier = Modifier.testTag("upload_perm_copy"),
        )
        ThemedHudChip(
            label = stringResource(R.string.upload_perm_transfer),
            checked = permTransfer,
            onClick = onToggleTransfer,
            modifier = Modifier.testTag("upload_perm_transfer"),
        )
    }
}

@Composable
private fun UploadStudioHeaderBalancePill(
    connected: Boolean,
    balanceLinden: Int?,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedChip(
        onClick = onRefresh,
        enabled = connected,
        shape = MaterialTheme.shapes.small,
        leadingIcon = {
            Icon(
                imageVector = LinkpointIcons.System.Wallet,
                contentDescription = stringResource(R.string.commerce_refresh_linden_balance_cd),
                tint = cs.primary,
                modifier = Modifier.size(15.dp),
            )
        },
        label = {
            Text(
                text = stringResource(
                    R.string.commerce_upload_balance_pill,
                    AssetUploadLogic.formatLindenOrPlaceholder(balanceLinden),
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold,
                ),
                color = cs.onSurface,
            )
        },
        modifier = Modifier.testTag("upload_header_balance_pill"),
    )
}

@Composable
private fun LocalTexturePromotionBanner(localName: String) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = MaterialTheme.shapes.small,
        containerColor = cs.subtleContainerTint(ContainerTone.TERTIARY),
        border = LocalLinkpointLook.current.borderStroke(color = cs.tertiary),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_local_texture_promoted_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
                    vertical = LocalLinkpointLook.current.densityTokens.menuItemVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Inventory.Texture,
                contentDescription = null,
                tint = cs.tertiary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.upload_local_texture_promoted_banner, localName),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
        }
    }
}

@Composable
private fun UploadStudioSharedSourceBanner(
    bannerKind: UploadAssetKind,
    sharedSourceLabel: String?,
) {
    val cs = MaterialTheme.colorScheme
    val bannerLabel = when (bannerKind) {
        UploadAssetKind.TEXT -> stringResource(R.string.inbound_share_text_banner)

        else -> sharedSourceLabel?.takeIf { it.isNotBlank() }?.let { appLabel ->
            stringResource(R.string.inbound_share_banner_from_app, appLabel)
        } ?: stringResource(R.string.inbound_share_banner_generic)
    }
    ThemedSurface(
        shape = MaterialTheme.shapes.small,
        containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f),
        border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upload_shared_source_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointLook.current.densityTokens.cardPadding,
                    vertical = LocalLinkpointLook.current.densityTokens.menuItemVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = if (bannerKind == UploadAssetKind.TEXT) {
                    LinkpointIcons.Inventory.Notecard
                } else {
                    LinkpointIcons.Inventory.Texture
                },
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = bannerLabel,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal data class SoundTranscodeOutcome(
    val inspection: AssetInspection.Sound,
    val statusNotice: String?,
    val parseError: String?,
)

internal suspend fun runBvhEncodeWithBusyGuard(
    ctx: Context,
    bytes: ByteArray,
    pickedName: String,
    options: BvhEncodeOptions,
    onBusyChange: (Boolean) -> Unit,
    onSuccess: (AssetInspection.Animation, String?) -> Unit,
    onFailure: (String) -> Unit,
    inspectAnimation: suspend (ByteArray, String, BvhEncodeOptions) -> AssetInspection.Animation = { data, name, opts ->
        withContext(Dispatchers.Default) {
            AssetUploadLogic.inspectAnimation(data, name, opts)
        }
    },
) {
    onBusyChange(true)
    try {
        val info = inspectAnimation(bytes, pickedName, options)
        val encodedAnimBytes = info.encodedAnimBytes
        val notice = if (encodedAnimBytes != null && info.isBvhSource) {
            ctx.getString(
                R.string.commerce_upload_notice_encoded_bvh,
                AssetUploadLogic.formatByteSize(encodedAnimBytes.size),
                info.priority,
            )
        } else {
            null
        }
        onSuccess(info, notice)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        onFailure(
            err.toUserFacingError(
                context = ctx,
                fallbackResId = R.string.commerce_upload_error_load_selected_asset,
                logTag = "MeshUploadDialog",
            ),
        )
    } finally {
        onBusyChange(false)
    }
}

internal suspend fun runSoundTranscodeWithBusyGuard(
    ctx: Context,
    audioTranscoder: AudioUploadTranscoder,
    bytes: ByteArray,
    fileName: String,
    onBusyChange: (Boolean) -> Unit,
    onOutcome: (AssetInspection.Sound?, String?, String?) -> Unit,
    inspectSound: suspend (ByteArray, String, TranscodedAudioResult?) -> AssetInspection.Sound = { data, name, tr ->
        withContext(Dispatchers.Default) {
            AssetUploadLogic.inspectSound(data, name, transcoded = tr)
        }
    },
) {
    onBusyChange(true)
    try {
        val outcome = transcodeAndInspectSound(
            ctx = ctx,
            audioTranscoder = audioTranscoder,
            bytes = bytes,
            fileName = fileName,
            inspectSound = inspectSound,
        )
        onOutcome(outcome.inspection, outcome.statusNotice, outcome.parseError)
    } catch (ce: CancellationException) {
        throw ce
    } catch (err: Exception) {
        onOutcome(
            null,
            null,
            err.toUserFacingError(
                context = ctx,
                fallbackResId = R.string.commerce_upload_error_audio_transcode_failed,
                logTag = "MeshUploadDialog",
            ),
        )
    } finally {
        onBusyChange(false)
    }
}

internal suspend fun transcodeAndInspectSound(
    ctx: Context,
    audioTranscoder: AudioUploadTranscoder,
    bytes: ByteArray,
    fileName: String,
    inspectSound: suspend (ByteArray, String, TranscodedAudioResult?) -> AssetInspection.Sound = { data, name, tr ->
        withContext(Dispatchers.Default) {
            AssetUploadLogic.inspectSound(data, name, transcoded = tr)
        }
    },
): SoundTranscodeOutcome {
    val transcodedRes = runCatching { audioTranscoder.transcodeToVorbis(bytes, fileName) }
    val transcodeError = transcodedRes.exceptionOrNull()
    if (transcodeError is CancellationException) {
        throw transcodeError
    }
    return transcodedRes.fold(
        onSuccess = { tr ->
            val info = inspectSound(bytes, fileName, tr)
            val notice = if (tr.wasAlreadyOgg) {
                ctx.getString(
                    R.string.commerce_upload_notice_ogg_ready,
                    AssetUploadLogic.formatByteSize(tr.oggVorbisBytes.size),
                )
            } else {
                ctx.getString(
                    R.string.commerce_upload_notice_wav_transcoded,
                    LocaleFormatters.directionalArrow(),
                    AssetUploadLogic.formatByteSize(tr.oggVorbisBytes.size),
                )
            }
            SoundTranscodeOutcome(inspection = info, statusNotice = notice, parseError = null)
        },
        onFailure = { err ->
            val fallbackInfo = inspectSound(bytes, fileName, null)
            val friendlyError = err.toUserFacingError(
                context = ctx,
                fallbackResId = R.string.commerce_upload_error_audio_transcode_failed,
                logTag = "MeshUploadDialog",
            )
            SoundTranscodeOutcome(
                inspection = fallbackInfo.copy(
                    warning = friendlyError,
                    warningIssue = UploadValidationIssue.Custom(friendlyError),
                ),
                statusNotice = null,
                parseError = friendlyError,
            )
        },
    )
}

@Composable
private fun UploadStudioStatusAndReceiptsSection(
    kind: UploadAssetKind,
    quoteState: UploadQuoteState,
    uploading: Boolean,
    statusNotice: String?,
    uploadError: String?,
    receipts: List<UploadedAssetReceipt>,
    onCopyUuid: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    statusNotice?.let { notice ->
        Text(
            text = notice,
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            modifier = Modifier.linkpointPoliteStatus().testTag("upload_status_notice"),
        )
    }

    if (quoteState is UploadQuoteState.Quoting) {
        LinkpointLoadingState(
            modifier = Modifier.fillMaxWidth().testTag("upload_quoting_state"),
            layout = LinkpointLoadingLayout.Block,
            label = stringResource(R.string.upload_quoting_label, kind.shortLabelLocalized()),
        )
    }

    if (uploading) {
        LinkpointLoadingState(
            modifier = Modifier.fillMaxWidth(),
            layout = LinkpointLoadingLayout.Block,
            label = stringResource(R.string.upload_progress_label, kind.shortLabelLocalized()),
        )
    }

    uploadError?.let { err ->
        val announceUploadError = AssetUploadLogic.shouldAnnounceUploadErrorLiveRegion(
            uploadError = err,
            quoteState = quoteState,
        )
        Text(
            text = err,
            color = cs.error,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .then(if (announceUploadError) Modifier.linkpointPoliteStatus() else Modifier)
                .testTag("upload_error_text"),
        )
    }

    UploadReceiptsCard(
        receipts = receipts,
        onCopyUuid = onCopyUuid,
    )
}

@Composable
private fun UploadStudioResponsivePanes(
    isWide: Boolean,
    sourcePane: @Composable () -> Unit,
    metadataPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    Box(modifier = modifier) {
        if (isWide) {
            Row(
                modifier = (if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                    .testTag("upload_studio_two_pane_layout"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1.15f)
                        .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .shellOverlayBottomPadding(),
                ) {
                    sourcePane()
                }
                Box(
                    modifier = Modifier
                        .weight(0.85f)
                        .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                        .shellOverlayBottomPadding(),
                ) {
                    metadataPane()
                }
            }
        } else {
            Column(
                modifier = (if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                    .then(if (unifiedScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                    .shellOverlayBottomPadding()
                    .testTag("upload_studio_single_column_layout"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                sourcePane()
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                metadataPane()
            }
        }
    }
}

private fun iconForKind(kind: UploadAssetKind): ImageVector = when (kind) {
    UploadAssetKind.MESH -> Icons.Filled.ViewInAr
    UploadAssetKind.IMAGE -> LinkpointIcons.Inventory.Texture
    UploadAssetKind.ANIMATION -> Icons.Filled.Animation
    UploadAssetKind.SOUND -> Icons.Filled.AudioFile
    UploadAssetKind.MATERIAL -> LinkpointIcons.System.EffectsSparkle
    UploadAssetKind.TEXT -> LinkpointIcons.Inventory.Notecard
}

private fun mimeFilterForKind(kind: UploadAssetKind): Array<String> = when (kind) {
    UploadAssetKind.MESH -> arrayOf("model/*", "application/xml", "text/xml", "application/octet-stream", "*/*")
    UploadAssetKind.IMAGE -> arrayOf("image/*", "*/*")
    UploadAssetKind.ANIMATION -> arrayOf("application/octet-stream", "text/plain", "*/*")
    UploadAssetKind.SOUND -> arrayOf("audio/*", "*/*")
    UploadAssetKind.MATERIAL -> arrayOf("model/gltf+json", "application/json", "*/*")
    UploadAssetKind.TEXT -> arrayOf("text/plain", "text/*", "*/*")
}
