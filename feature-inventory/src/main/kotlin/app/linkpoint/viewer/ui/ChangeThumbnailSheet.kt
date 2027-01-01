package app.linkpoint.viewer.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.UploadQuoteExpiredException
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Selects the smallest valid [TexturePixelFormat.RGBA8] mip level index in [TextureData.levels]
 * whose dimensions cover the aspect-preserving thumbnail target within [maxWidth] x [maxHeight],
 * falling back to the first valid level when no level covers the target or only mip 0 exists.
 * Returns `-1` for non-RGBA8 textures or when no valid mip level is available.
 */
fun TextureData.selectThumbnailMipLevelIndex(
    maxWidth: Int = OutfitLookbookStore.MAX_THUMB_WIDTH,
    maxHeight: Int = OutfitLookbookStore.MAX_THUMB_HEIGHT,
): Int {
    if (pixelFormat != TexturePixelFormat.RGBA8) return -1
    if (levels.isEmpty() || width <= 0 || height <= 0 || maxWidth <= 0 || maxHeight <= 0) return -1
    val targetWidth: Int
    val targetHeight: Int
    if (width <= maxWidth && height <= maxHeight) {
        targetWidth = width
        targetHeight = height
    } else {
        val scale = min(maxWidth.toFloat() / width.toFloat(), maxHeight.toFloat() / height.toFloat())
        targetWidth = (width * scale).roundToInt().coerceIn(1, maxWidth)
        targetHeight = (height * scale).roundToInt().coerceIn(1, maxHeight)
    }

    var firstValidLevel = -1
    var coveringLevel = -1
    for (levelIndex in levels.indices) {
        val raw = levels[levelIndex]
        val lw = levelWidth(levelIndex)
        val lh = levelHeight(levelIndex)
        val requiredBytes = lw.toLong() * lh.toLong() * 4L
        if (
            raw.isEmpty() ||
            requiredBytes <= 0L ||
            requiredBytes > Int.MAX_VALUE.toLong() ||
            raw.size.toLong() < requiredBytes
        ) {
            continue
        }
        if (firstValidLevel < 0) firstValidLevel = levelIndex
        if (lw >= targetWidth && lh >= targetHeight) {
            coveringLevel = levelIndex
        }
    }
    return if (coveringLevel >= 0) coveringLevel else firstValidLevel
}

/**
 * Decodes a [TextureData] ([TexturePixelFormat.RGBA8]) into a top-down [Bitmap] bounded to
 * [maxWidth] x [maxHeight] (default [OutfitLookbookStore.MAX_THUMB_WIDTH] x
 * [OutfitLookbookStore.MAX_THUMB_HEIGHT], `<= 256x320` px) by choosing the smallest covering mip
 * level and skipping row-flip allocations when [TextureData.isTopDown] is `true`.
 */
fun TextureData.toBoundedThumbnailBitmap(
    maxWidth: Int = OutfitLookbookStore.MAX_THUMB_WIDTH,
    maxHeight: Int = OutfitLookbookStore.MAX_THUMB_HEIGHT,
): Bitmap? {
    val selectedLevel = selectThumbnailMipLevelIndex(maxWidth = maxWidth, maxHeight = maxHeight)
    if (selectedLevel < 0) return null
    val raw = levels[selectedLevel]
    val lw = levelWidth(selectedLevel)
    val lh = levelHeight(selectedLevel)
    val rowBytes = lw * 4
    val totalBytes = rowBytes * lh
    val pixelBytes = if (isTopDown) {
        if (raw.size == totalBytes) raw else raw.copyOf(totalBytes)
    } else {
        ByteArray(totalBytes).also { flipped ->
            for (y in 0 until lh) {
                val srcOffset = (lh - 1 - y) * rowBytes
                raw.copyInto(
                    destination = flipped,
                    destinationOffset = y * rowBytes,
                    startIndex = srcOffset,
                    endIndex = srcOffset + rowBytes,
                )
            }
        }
    }
    val selected = runCatching {
        val bmp = createBitmap(lw, lh)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(pixelBytes))
        bmp
    }.getOrNull() ?: return null
    val bounded = OutfitLookbookStore.downscaleThumbnail(
        source = selected,
        maxWidth = maxWidth,
        maxHeight = maxHeight,
    )
    if (bounded !== selected && !selected.isRecycled) {
        selected.recycle()
    }
    return bounded
}

private const val THUMBNAIL_J2C_MAX_DIMENSION = 256
private const val THUMBNAIL_LOG_TAG = "ChangeThumbnailSheet"
private const val MAX_CAUSE_CHAIN_DEPTH = 16

/**
 * Returns `true` when [orientation] swaps image width and height (90°/270° rotations and
 * diagonal transposes).
 */
fun exifOrientationSwapsDimensions(orientation: Int): Boolean = when (orientation) {
    ExifInterface.ORIENTATION_ROTATE_90,
    ExifInterface.ORIENTATION_ROTATE_270,
    ExifInterface.ORIENTATION_TRANSPOSE,
    ExifInterface.ORIENTATION_TRANSVERSE,
    -> true

    else -> false
}

/**
 * Reads [ExifInterface.TAG_ORIENTATION] from [uri], falling back to
 * [ExifInterface.ORIENTATION_NORMAL] when the stream is absent, unreadable, or lacks EXIF data.
 */
fun readExifOrientation(
    contentResolver: ContentResolver,
    uri: Uri,
): Int = try {
    contentResolver.openInputStream(uri)?.use { stream ->
        ExifInterface(stream).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    } ?: ExifInterface.ORIENTATION_NORMAL
} catch (_: IOException) {
    ExifInterface.ORIENTATION_NORMAL
} catch (_: SecurityException) {
    ExifInterface.ORIENTATION_NORMAL
} catch (_: IllegalArgumentException) {
    ExifInterface.ORIENTATION_NORMAL
}

/**
 * Applies the [ExifInterface] [orientation] transform to [bitmap], returning [bitmap] unchanged
 * when no transformation is needed or a newly allocated transformed [Bitmap] otherwise.
 */
fun applyExifOrientation(
    bitmap: Bitmap,
    orientation: Int,
): Bitmap {
    if (bitmap.width <= 0 || bitmap.height <= 0) return bitmap
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
            val _ = matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_180 -> {
            val _ = matrix.postRotate(180f)
        }

        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            val _ = matrix.postScale(1f, -1f)
        }

        ExifInterface.ORIENTATION_TRANSPOSE -> {
            val _ = matrix.postRotate(90f)
            val _ = matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_90 -> {
            val _ = matrix.postRotate(90f)
        }

        ExifInterface.ORIENTATION_TRANSVERSE -> {
            val _ = matrix.postRotate(270f)
            val _ = matrix.postScale(-1f, 1f)
        }

        ExifInterface.ORIENTATION_ROTATE_270 -> {
            val _ = matrix.postRotate(270f)
        }

        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

/**
 * Decodes a device photo [uri], applies its EXIF orientation before downscaling to
 * [maxWidthPx] x [maxHeightPx], swaps the subsampling bounds when EXIF rotates 90°/270°, and
 * recycles every intermediate [Bitmap] on both normal completion and failure.
 */
fun decodeOrientedDeviceThumbnail(
    contentResolver: ContentResolver,
    uri: Uri,
    maxWidthPx: Int = OutfitLookbookStore.MAX_THUMB_WIDTH,
    maxHeightPx: Int = OutfitLookbookStore.MAX_THUMB_HEIGHT,
    decodeUri: (ContentResolver, Uri, Int, Int) -> Bitmap? = { resolver, targetUri, width, height ->
        BoundedBitmapDecoder.decodeUri(
            contentResolver = resolver,
            uri = targetUri,
            maxWidthPx = width,
            maxHeightPx = height,
            preserveMinimumResolution = true,
        )
    },
    downscale: (Bitmap, Int, Int) -> Bitmap = { bitmap, width, height ->
        OutfitLookbookStore.downscaleThumbnail(
            source = bitmap,
            maxWidth = width,
            maxHeight = height,
        )
    },
): Bitmap? {
    val orientation = readExifOrientation(contentResolver, uri)
    val swapsDimensions = exifOrientationSwapsDimensions(orientation)
    val decodeMaxWidth = if (swapsDimensions) maxHeightPx else maxWidthPx
    val decodeMaxHeight = if (swapsDimensions) maxWidthPx else maxHeightPx
    val sampled = decodeUri(contentResolver, uri, decodeMaxWidth, decodeMaxHeight) ?: return null
    var oriented: Bitmap? = null
    try {
        val rotated = applyExifOrientation(sampled, orientation)
        oriented = rotated
        if (rotated !== sampled && !sampled.isRecycled) {
            sampled.recycle()
        }
        val bounded = downscale(rotated, maxWidthPx, maxHeightPx)
        if (bounded !== rotated && !rotated.isRecycled) {
            rotated.recycle()
        }
        return bounded
    } catch (t: Throwable) {
        if (oriented != null && oriented !== sampled && !oriented.isRecycled) {
            oriented.recycle()
        }
        if (!sampled.isRecycled) {
            sampled.recycle()
        }
        throw t
    }
}

/**
 * Maps a thumbnail operation exception to a plain, localized user-facing reason without exposing
 * raw HTTP status codes, parser diagnostics, or UUIDs. Traverses the cause chain so wrapped
 * [UploadQuoteExpiredException] instances still map to the quote-expired message.
 */
fun mapThumbnailErrorUiText(error: Throwable): UiText {
    val causeChain = generateSequence(error) { it.cause }
        .take(MAX_CAUSE_CHAIN_DEPTH)
        .toList()
    val resId = when {
        causeChain.any { it is UploadQuoteExpiredException } -> ViewerResourceBridge.stringResByName("thumbnail_error_quote_expired", "The upload quote expired. Try capturing or selecting the image again.")
        causeChain.any { it is IOException } -> ViewerResourceBridge.stringResByName("thumbnail_error_network", "A network or server error occurred. Please try again.")
        causeChain.any { it is IllegalStateException } -> ViewerResourceBridge.stringResByName("thumbnail_error_unavailable", "Thumbnail service is currently unavailable. Please try again later.")
        causeChain.any { it is IllegalArgumentException } -> ViewerResourceBridge.stringResByName("thumbnail_error_invalid_target", "This item or folder cannot be updated right now.")
        else -> ViewerResourceBridge.stringResByName("thumbnail_error_unknown", "Something went wrong. Please try again.")
    }
    return UiText.StringResource(resId)
}

fun mapThumbnailErrorMessage(context: Context, error: Throwable): String = mapThumbnailErrorUiText(error).asString(context)

/**
 * Encodes an Android [Bitmap] into a JPEG2000 (`.j2c`) codestream sized for Second Life inventory
 * thumbnails (`<= 256` px power-of-two).
 */
fun encodeThumbnailBitmapToJ2c(bitmap: Bitmap): ByteArray {
    val bounded = OutfitLookbookStore.downscaleThumbnail(
        source = bitmap,
        maxWidth = THUMBNAIL_J2C_MAX_DIMENSION,
        maxHeight = THUMBNAIL_J2C_MAX_DIMENSION,
    )
    val argb = if (bounded.config == Bitmap.Config.ARGB_8888) {
        bounded
    } else {
        bounded.copy(Bitmap.Config.ARGB_8888, false)
    }
    try {
        val w = argb.width
        val h = argb.height
        val pixelsInt = IntArray(w * h)
        argb.getPixels(pixelsInt, 0, w, 0, 0, w, h)
        val rgb = ByteArray(w * h * 3)
        var outIdx = 0
        for (px in pixelsInt) {
            rgb[outIdx++] = ((px shr 16) and 0xFF).toByte()
            rgb[outIdx++] = ((px shr 8) and 0xFF).toByte()
            rgb[outIdx++] = (px and 0xFF).toByte()
        }
        return J2kEncoder.encode(
            width = w,
            height = h,
            components = 3,
            pixels = rgb,
            options = J2kEncodeOptions(
                maxDimension = THUMBNAIL_J2C_MAX_DIMENSION,
                resizeToPowerOfTwo = true,
            ),
        ).bytes
    } finally {
        if (argb !== bounded && !argb.isRecycled) {
            argb.recycle()
        }
        if (bounded !== bitmap && !bounded.isRecycled) {
            bounded.recycle()
        }
    }
}

/**
 * Normalizes a stored thumbnail texture id for fetch/preview: null, the nil UUID, and BoM
 * sentinels (`IMG_USE_BAKED_*`, which name no thumbnail texture -- see `parseLlsdThumbnailId`)
 * all mean "no thumbnail". Blank/invisible stay real thumbnail textures.
 */
fun normalizeThumbnailTextureId(textureId: UUID?): UUID? = textureId?.takeUnless { it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it) }

/**
 * Reusable thumbnail preview composable backed by [ViewerHost.textures] (`<= 256x320` px) with a
 * styled icon fallback when [textureId] is null or still loading.
 */
@Composable
fun InventoryThumbnailPreview(
    host: ViewerHost,
    textureId: UUID?,
    contentDescription: String,
    fallbackIcon: ImageVector,
    modifier: Modifier = Modifier,
    fallbackTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    imageTestTag: String? = null,
    placeholderTestTag: String? = null,
) {
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val validId = normalizeThumbnailTextureId(textureId)
    var imageBitmap by remember(validId, textureViewLocked) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(validId, textureViewLocked) {
        imageBitmap = null
        if (validId == null || textureViewLocked) return@LaunchedEffect
        val decoded = host.textures.awaitTexture(validId) ?: return@LaunchedEffect
        imageBitmap = withContext(Dispatchers.Default) {
            decoded.toBoundedThumbnailBitmap()?.asImageBitmap()
        }
    }

    val bmp = if (textureViewLocked) null else imageBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier.let { base -> if (imageTestTag != null) base.testTag(imageTestTag) else base },
        )
    } else {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (textureViewLocked) LinkpointIcons.System.Locked else fallbackIcon,
                contentDescription = null,
                tint = fallbackTint,
                modifier = Modifier
                    .size(24.dp)
                    .let { base -> if (placeholderTestTag != null) base.testTag(placeholderTestTag) else base },
            )
        }
    }
}

/** Target whose thumbnail is being edited in [ChangeThumbnailSheet]. */
sealed interface ChangeThumbnailTarget {
    val id: UUID
    val name: String
    val currentThumbnailId: UUID?
    val isOutfitFolder: Boolean

    data class OutfitFolder(val folder: InventoryFolder) : ChangeThumbnailTarget {
        override val id: UUID get() = folder.id
        override val name: String get() = folder.name
        override val currentThumbnailId: UUID? get() = folder.thumbnailId
        override val isOutfitFolder: Boolean get() = true
    }

    data class GeneralFolder(val folder: InventoryFolder) : ChangeThumbnailTarget {
        override val id: UUID get() = folder.id
        override val name: String get() = folder.name
        override val currentThumbnailId: UUID? get() = folder.thumbnailId
        override val isOutfitFolder: Boolean get() = folder.typeDefault == 47
    }

    data class Item(val item: InventoryItem) : ChangeThumbnailTarget {
        override val id: UUID get() = item.id
        override val name: String get() = item.name
        override val currentThumbnailId: UUID? get() = item.thumbnailId
        override val isOutfitFolder: Boolean get() = false
    }
}

internal data class PendingThumbnailUpload(
    val previewBitmap: Bitmap,
    val j2cBytes: ByteArray,
    val quote: AssetUploadQuote,
)

/**
 * Dark Material 3 modal bottom sheet for changing or clearing a synced AISv3 thumbnail on an
 * outfit folder, general inventory folder, or inventory item.
 *
 * Strictly enforces the two-step `NewFileAgentInventory` fee quote confirmation dialog before
 * charging any Linden Dollar upload fee.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeThumbnailSheet(
    host: ViewerHost,
    target: ChangeThumbnailTarget,
    onDismiss: () -> Unit,
    onStatusMessage: (text: String, isError: Boolean) -> Unit,
    aisSupportedOverride: Boolean? = null,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)? = null,
    onRequestUploadQuote: (suspend (name: String) -> AssetUploadQuote)? = null,
    onConfirmUpload: (suspend (quote: AssetUploadQuote, j2cBytes: ByteArray) -> AssetUploadResult)? = null,
    onUpdateThumbnail: (suspend (UUID?) -> Boolean)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val balanceLinden by host.session.balance.collectAsStateWithLifecycle()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val aisSupported = aisSupportedOverride ?: (isConnected && host.session.isAisThumbnailSupported)
    val hasUploadCap = onRequestUploadQuote != null ||
        (isConnected && !caps["NewFileAgentInventory"].isNullOrBlank())

    var busy by remember { mutableStateOf(false) }
    var inlineStatus by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var inlineIsError by rememberSaveable { mutableStateOf(false) }
    var showTexturePicker by rememberSaveable { mutableStateOf(false) }
    var showSnapshotSourceChooser by rememberSaveable { mutableStateOf(false) }
    var showClearConfirmation by rememberSaveable { mutableStateOf(false) }
    var quotingUpload by remember { mutableStateOf(false) }
    var pendingUpload by remember { mutableStateOf<PendingThumbnailUpload?>(null) }

    fun reportThumbnailError(action: String, error: Exception) {
        Log.w(THUMBNAIL_LOG_TAG, "Thumbnail $action failed for ${target.id}", error)
        val reason = mapThumbnailErrorUiText(error)
        inlineStatus = UiText.StringResource(
            ViewerResourceBridge.stringResByName("thumbnail_status_update_failed", "Could not update thumbnail for %1\$s: %2\$s"),
            target.name,
            reason,
        )
        inlineIsError = true
    }

    DisposableEffect(pendingUpload) {
        val current = pendingUpload
        onDispose {
            val bmp = current?.previewBitmap
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    val accountScope = host.activeAccountKey()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val outfitFolder = when (target) {
        is ChangeThumbnailTarget.OutfitFolder -> target.folder
        is ChangeThumbnailTarget.GeneralFolder -> if (target.isOutfitFolder) target.folder else null
        is ChangeThumbnailTarget.Item -> null
    }
    val remoteTextureId = remember(target.id, target.currentThumbnailId, outfitFolder, inv.items) {
        if (outfitFolder != null) {
            resolveOutfitRemoteTextureId(outfitFolder, inv)
        } else {
            normalizeThumbnailTextureId(target.currentThumbnailId)
        }
    }

    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    // Resolve current preview bitmap (synced texture or local WebP cache for outfits).
    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = Pair(target.id, textureViewLocked),
        key3 = Triple(remoteTextureId, thumbnailRevision, target.isOutfitFolder),
    ) {
        value = if (textureViewLocked) {
            null
        } else if (target.isOutfitFolder) {
            resolveOutfitThumbnailBitmap(
                store = host.outfitLookbookStore,
                accountScope = accountScope,
                folderId = target.id,
                remoteTextureId = remoteTextureId,
                fetchRemoteTexture = { id -> host.textures.awaitTexture(id) },
            )
        } else if (remoteTextureId != null) {
            val decoded = host.textures.awaitTexture(remoteTextureId)
            decoded?.let {
                withContext(Dispatchers.Default) { it.toBoundedThumbnailBitmap() }
            }
        } else {
            null
        }
    }
    DisposableEffect(previewBitmap) {
        val current = previewBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    suspend fun persistSyncedThumbnail(assetId: UUID?, localBitmap: Bitmap? = null): Boolean {
        val synced = if (onUpdateThumbnail != null) {
            onUpdateThumbnail(assetId)
        } else {
            when (target) {
                is ChangeThumbnailTarget.OutfitFolder ->
                    host.session.updateInventoryFolderThumbnailAsync(target.folder.id, assetId)

                is ChangeThumbnailTarget.GeneralFolder ->
                    host.session.updateInventoryFolderThumbnailAsync(target.folder.id, assetId)

                is ChangeThumbnailTarget.Item ->
                    host.session.updateInventoryItemThumbnailAsync(target.item.id, assetId)
            }
        }
        if (synced && target.isOutfitFolder) {
            if (assetId != null && localBitmap != null && !localBitmap.isRecycled) {
                withContext(Dispatchers.IO) {
                    val _ = host.saveSyncedOutfitThumbnail(target.id, assetId, localBitmap)
                }
            } else if (assetId == null) {
                withContext(Dispatchers.IO) {
                    val _ = host.deleteOutfitThumbnail(target.id)
                }
            }
        }
        return synced
    }

    fun startQuoteForBitmap(captured: Bitmap) {
        if (!hasUploadCap) {
            if (!captured.isRecycled) {
                captured.recycle()
            }
            inlineStatus = UiText.StringResource(
                ViewerResourceBridge.stringResByName("thumbnail_status_upload_cap_unavailable", "Texture upload capability is unavailable on this region."),
            )
            inlineIsError = true
            return
        }
        quotingUpload = true
        inlineStatus = UiText.StringResource(FeatureInventoryR.string.thumbnail_upload_quoting)
        inlineIsError = false
        scope.launch {
            try {
                val uploadName = ctx.getString(
                    FeatureInventoryR.string.thumbnail_upload_asset_name,
                    target.name.take(48),
                )
                val j2cBytes = withContext(Dispatchers.Default) {
                    encodeThumbnailBitmapToJ2c(captured)
                }
                val quote = if (onRequestUploadQuote != null) {
                    onRequestUploadQuote(uploadName)
                } else {
                    host.session.requestTextureUploadQuote(
                        name = uploadName,
                        description = ctx.getString(
                            FeatureInventoryR.string.thumbnail_upload_asset_description,
                            target.name,
                        ),
                    )
                }
                inlineStatus = null
                pendingUpload = PendingThumbnailUpload(
                    previewBitmap = captured,
                    j2cBytes = j2cBytes,
                    quote = quote,
                )
            } catch (e: CancellationException) {
                if (!captured.isRecycled) {
                    captured.recycle()
                }
                throw e
            } catch (e: Exception) {
                if (!captured.isRecycled) {
                    captured.recycle()
                }
                reportThumbnailError("quote request", e)
            } finally {
                quotingUpload = false
            }
        }
    }

    val deviceImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            var decoded: Bitmap? = null
            try {
                decoded = withContext(Dispatchers.IO) {
                    val bitmap = decodeOrientedDeviceThumbnail(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                    )
                    if (bitmap != null && !isActive) {
                        if (!bitmap.isRecycled) {
                            bitmap.recycle()
                        }
                        null
                    } else {
                        bitmap
                    }
                }
                val ready = decoded
                if (ready != null) {
                    decoded = null
                    startQuoteForBitmap(ready)
                } else {
                    inlineStatus = UiText.StringResource(FeatureInventoryR.string.world_outfit_lookbook_thumb_unavailable)
                    inlineIsError = true
                }
            } catch (e: CancellationException) {
                if (decoded != null && !decoded.isRecycled) {
                    decoded.recycle()
                }
                throw e
            } catch (e: Exception) {
                if (decoded != null && !decoded.isRecycled) {
                    decoded.recycle()
                }
                Log.w(THUMBNAIL_LOG_TAG, "Failed to decode device photo thumbnail", e)
                inlineStatus = UiText.StringResource(FeatureInventoryR.string.world_outfit_lookbook_thumb_unavailable)
                inlineIsError = true
            }
        }
    }

    val isSheetBusy = busy || quotingUpload
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(FeatureInventoryR.string.thumbnail_sheet_title, target.name),
        canDismiss = !isSheetBusy,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("change_thumbnail_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.thumbnail_sheet_title, target.name),
                    style = MaterialTheme.typography.titleLarge,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading()
                        .testTag("change_thumbnail_title"),
                )
                ThemedIconButton(
                    onClick = {
                        if (!isSheetBusy) {
                            emitModalCloseAudio?.invoke()
                            onDismiss()
                        }
                    },
                    enabled = !isSheetBusy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("change_thumbnail_close"),
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.thumbnail_sheet_close_cd),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }

            // Centered 4:3 Preview
            ChangeThumbnailPreviewHeader(
                target = target,
                previewBitmap = if (textureViewLocked) null else previewBitmap,
                aisSupported = aisSupported,
                textureViewLocked = textureViewLocked,
            )

            // Inline status / progress banner
            inlineStatus?.asString()?.let { statusText ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .then(
                            if (inlineIsError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        )
                        .testTag("change_thumbnail_inline_status"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    if (busy || quotingUpload) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (inlineIsError) contentCs.error else contentCs.primary,
                    )
                }
            }

            // Action Rows
            val canSync = aisSupported || onUpdateThumbnail != null
            ChangeThumbnailActionRow(
                icon = LinkpointIcons.Media.PhotoLibrary,
                title = stringResource(FeatureInventoryR.string.thumbnail_sheet_pick_inventory_title),
                subtitle = stringResource(FeatureInventoryR.string.thumbnail_sheet_pick_inventory_subtitle),
                enabled = !busy && !quotingUpload && canSync,
                onClick = { showTexturePicker = true },
                modifier = Modifier.testTag("change_thumbnail_pick_inventory"),
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ChangeThumbnailActionRow(
                icon = LinkpointIcons.Media.Camera,
                title = stringResource(FeatureInventoryR.string.thumbnail_sheet_capture_upload_title),
                subtitle = stringResource(
                    if (canSync && !hasUploadCap) {
                        ViewerResourceBridge.stringResByName("thumbnail_status_upload_cap_unavailable", "Texture upload capability is unavailable on this region.")
                    } else {
                        FeatureInventoryR.string.thumbnail_sheet_capture_upload_subtitle
                    },
                ),
                enabled = !busy && !quotingUpload && canSync && hasUploadCap,
                onClick = { showSnapshotSourceChooser = true },
                modifier = Modifier.testTag("change_thumbnail_capture_upload"),
            )

            if (target.isOutfitFolder) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                ChangeThumbnailActionRow(
                    icon = LinkpointIcons.System.Smartphone,
                    title = stringResource(FeatureInventoryR.string.thumbnail_sheet_save_local_title),
                    subtitle = stringResource(FeatureInventoryR.string.thumbnail_sheet_save_local_subtitle),
                    enabled = !busy && !quotingUpload,
                    onClick = {
                        busy = true
                        inlineStatus = null
                        scope.launch {
                            try {
                                val captured = try {
                                    onCaptureViewportBitmap?.invoke() ?: host.captureOutfitCandidateBitmap()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                                if (captured != null) {
                                    val ok = withContext(Dispatchers.IO) {
                                        host.saveOutfitThumbnail(
                                            folderId = target.id,
                                            bitmap = captured,
                                            overriddenRemoteAssetId = remoteTextureId,
                                        )
                                    }
                                    if (ok) {
                                        onStatusMessage(
                                            ctx.getString(FeatureInventoryR.string.world_outfit_lookbook_thumb_updated, target.name),
                                            false,
                                        )
                                        onDismiss()
                                    } else {
                                        inlineStatus = UiText.StringResource(FeatureInventoryR.string.world_outfit_lookbook_thumb_unavailable)
                                        inlineIsError = true
                                    }
                                } else {
                                    inlineStatus = UiText.StringResource(FeatureInventoryR.string.world_outfit_lookbook_thumb_unavailable)
                                    inlineIsError = true
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.testTag("change_thumbnail_save_local"),
                )
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))

            // Destructive Clear Thumbnail button
            val hasThumbnail = normalizeThumbnailTextureId(target.currentThumbnailId) != null ||
                previewBitmap?.takeIf { !it.isRecycled } != null
            val clearEnabled = !busy && !quotingUpload && hasThumbnail
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    enabled = clearEnabled,
                    onClick = { showClearConfirmation = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("change_thumbnail_clear"),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.thumbnail_sheet_clear_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (clearEnabled) contentCs.error else contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // 1. Inventory Texture Picker Dialog (Free)
    if (showTexturePicker) {
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(FeatureInventoryR.string.thumbnail_picker_dialog_title),
            onSelectTexture = { selectedAssetId ->
                showTexturePicker = false
                if (selectedAssetId == null) return@InventoryTexturePickerDialog
                busy = true
                inlineStatus = null
                scope.launch {
                    try {
                        val synced = persistSyncedThumbnail(selectedAssetId)
                        if (synced) {
                            onStatusMessage(
                                ctx.getString(FeatureInventoryR.string.thumbnail_status_synced, target.name),
                                false,
                            )
                            onDismiss()
                        } else {
                            inlineStatus = UiText.StringResource(FeatureInventoryR.string.thumbnail_status_ais_unavailable)
                            inlineIsError = true
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportThumbnailError("inventory selection", e)
                    } finally {
                        busy = false
                    }
                }
            },
            onDismiss = { showTexturePicker = false },
        )
    }

    // 2. Snapshot source chooser (3D Viewport vs Device Photo)
    if (showSnapshotSourceChooser) {
        ChangeThumbnailSourceChooserDialog(
            onDismiss = { showSnapshotSourceChooser = false },
            onCaptureViewport = {
                showSnapshotSourceChooser = false
                scope.launch {
                    val captured = runCatchingCancellable {
                        onCaptureViewportBitmap?.invoke() ?: host.captureOutfitCandidateBitmap()
                    }.getOrNull()
                    if (captured != null) {
                        startQuoteForBitmap(captured)
                    } else {
                        inlineStatus = UiText.StringResource(FeatureInventoryR.string.world_outfit_lookbook_thumb_unavailable)
                        inlineIsError = true
                    }
                }
            },
            onChooseDevicePhoto = {
                showSnapshotSourceChooser = false
                val _ = deviceImagePicker.safeLaunch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                ) {
                    inlineStatus = UiText.StringResource(
                        ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."),
                    )
                    inlineIsError = true
                }
            },
        )
    }

    // 3. Explicit Two-Step NewFileAgentInventory Fee Confirmation Dialog
    pendingUpload?.let { upload ->
        ChangeThumbnailFeeConfirmDialog(
            targetName = target.name,
            upload = upload,
            balanceLinden = balanceLinden,
            busy = busy,
            onDismiss = {
                if (!busy) pendingUpload = null
            },
            onConfirm = {
                busy = true
                inlineStatus = UiText.StringResource(FeatureInventoryR.string.thumbnail_upload_uploading)
                inlineIsError = false
                scope.launch {
                    try {
                        val uploaded = if (onConfirmUpload != null) {
                            onConfirmUpload(upload.quote, upload.j2cBytes)
                        } else {
                            host.session.confirmAssetUpload(upload.quote, upload.j2cBytes)
                        }
                        val synced = persistSyncedThumbnail(uploaded.assetId, upload.previewBitmap)
                        pendingUpload = null
                        if (synced) {
                            onStatusMessage(
                                ctx.getString(FeatureInventoryR.string.thumbnail_status_synced, target.name),
                                false,
                            )
                            onDismiss()
                        } else {
                            inlineStatus = UiText.StringResource(FeatureInventoryR.string.thumbnail_status_ais_unavailable)
                            inlineIsError = true
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        pendingUpload = null
                        reportThumbnailError("upload confirmation", e)
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }

    // 4. Destructive Clear Thumbnail Confirmation Dialog
    if (showClearConfirmation) {
        ChangeThumbnailClearConfirmDialog(
            target = target,
            host = host,
            aisSupported = aisSupported,
            hasCustomUpdateHandler = onUpdateThumbnail != null,
            persistSyncedThumbnail = { assetId -> persistSyncedThumbnail(assetId) },
            onSetBusy = { busy = it },
            onSetInlineStatus = { status, isErr ->
                inlineStatus = status
                inlineIsError = isErr
            },
            onReportError = { action, err -> reportThumbnailError(action, err) },
            onStatusMessage = onStatusMessage,
            onDismissDialog = { showClearConfirmation = false },
            onDismissSheet = onDismiss,
        )
    }
}

@Composable
private fun ChangeThumbnailClearConfirmDialog(
    target: ChangeThumbnailTarget,
    host: ViewerHost,
    aisSupported: Boolean,
    hasCustomUpdateHandler: Boolean,
    persistSyncedThumbnail: suspend (UUID?) -> Boolean,
    onSetBusy: (Boolean) -> Unit,
    onSetInlineStatus: (UiText?, Boolean) -> Unit,
    onReportError: (String, Exception) -> Unit,
    onStatusMessage: (String, Boolean) -> Unit,
    onDismissDialog: () -> Unit,
    onDismissSheet: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    ConfirmDestructiveDialog(
        title = stringResource(FeatureInventoryR.string.thumbnail_clear_confirm_title),
        message = stringResource(FeatureInventoryR.string.thumbnail_clear_confirm_body, target.name),
        confirmLabel = stringResource(FeatureInventoryR.string.thumbnail_clear_confirm_action),
        confirmTestTag = "change_thumbnail_clear_confirm",
        dismissTestTag = "change_thumbnail_clear_cancel",
        onDismiss = onDismissDialog,
        onConfirm = {
            onDismissDialog()
            onSetBusy(true)
            onSetInlineStatus(null, false)
            scope.launch {
                try {
                    val synced = if (aisSupported || hasCustomUpdateHandler) {
                        persistSyncedThumbnail(null)
                    } else {
                        false
                    }
                    if (!synced && target.isOutfitFolder) {
                        withContext(Dispatchers.IO) {
                            val _ = host.deleteOutfitThumbnail(target.id)
                        }
                        onStatusMessage(
                            ctx.getString(FeatureInventoryR.string.thumbnail_status_cleared_local_only, target.name),
                            false,
                        )
                        onDismissSheet()
                    } else if (synced) {
                        onStatusMessage(
                            ctx.getString(ViewerResourceBridge.stringResByName("thumbnail_status_cleared", "Cleared thumbnail for %1\$s."), target.name),
                            false,
                        )
                        onDismissSheet()
                    } else {
                        onSetInlineStatus(
                            UiText.StringResource(FeatureInventoryR.string.thumbnail_status_ais_unavailable),
                            true,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onReportError("clear", e)
                } finally {
                    onSetBusy(false)
                }
            }
        },
    )
}

@Composable
private fun ChangeThumbnailPreviewHeader(
    target: ChangeThumbnailTarget,
    previewBitmap: Bitmap?,
    aisSupported: Boolean,
    textureViewLocked: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemedSurface(
            containerColor = cs.surfaceContainer,
            modifier = Modifier
                .widthIn(max = 176.dp)
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .testTag("change_thumbnail_preview"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            val bmp = if (textureViewLocked) null else previewBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = target.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("change_thumbnail_preview_image"),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (textureViewLocked) {
                            LinkpointIcons.System.Locked
                        } else {
                            when (target) {
                                is ChangeThumbnailTarget.OutfitFolder -> LinkpointIcons.Avatar.Outfit
                                is ChangeThumbnailTarget.GeneralFolder -> LinkpointIcons.Inventory.Folder
                                is ChangeThumbnailTarget.Item -> LinkpointIcons.Inventory.Object
                            }
                        },
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("change_thumbnail_preview_placeholder"),
                    )
                }
            }
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        Text(
            text = stringResource(
                if (aisSupported) {
                    FeatureInventoryR.string.thumbnail_sheet_synced_caption
                } else {
                    FeatureInventoryR.string.thumbnail_sheet_ais_unavailable_caption
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (aisSupported) cs.onSurfaceVariant else cs.error,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("change_thumbnail_sync_caption"),
        )
    }
}

@Composable
private fun ChangeThumbnailSourceChooserDialog(
    onDismiss: () -> Unit,
    onCaptureViewport: () -> Unit,
    onChooseDevicePhoto: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.thumbnail_upload_source_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("change_thumbnail_source_dialog"),
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            ThemedButton(
                onClick = onCaptureViewport,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("change_thumbnail_source_viewport"),
            ) {
                Text(stringResource(FeatureInventoryR.string.thumbnail_upload_source_viewport))
            }
            ThemedButton(
                onClick = onChooseDevicePhoto,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("change_thumbnail_source_device"),
            ) {
                Text(stringResource(FeatureInventoryR.string.thumbnail_upload_source_device))
            }
        }
    }
}

@Composable
internal fun ChangeThumbnailFeeConfirmDialog(
    targetName: String,
    upload: PendingThumbnailUpload,
    balanceLinden: Int?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val fee = upload.quote.uploadPrice
    val shortfall = AssetUploadLogic.balanceShortfall(balanceLinden, upload.quote)
    val remaining = AssetUploadLogic.remainingBalance(balanceLinden, upload.quote)
    val canConfirm = !busy && shortfall == 0
    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.thumbnail_upload_confirm_title),
        onDismissRequest = onDismiss,
        canDismiss = !busy,
        modifier = Modifier.testTag("change_thumbnail_fee_confirm_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            val preview = remember(upload.previewBitmap) {
                upload.previewBitmap.takeIf { !it.isRecycled }?.asImageBitmap()
            }
            if (preview != null) {
                Image(
                    bitmap = preview,
                    contentDescription = targetName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .widthIn(max = 160.dp)
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(LocalLinkpointLook.current.cardShape),
                )
            }
            Text(
                text = if (fee > 0) {
                    stringResource(FeatureInventoryR.string.thumbnail_upload_confirm_body_fee, fee)
                } else {
                    stringResource(FeatureInventoryR.string.thumbnail_upload_confirm_body_free)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
            )
            if (balanceLinden != null && remaining != null) {
                Text(
                    text = if (shortfall > 0) {
                        stringResource(ViewerResourceBridge.stringResByName("thumbnail_upload_confirm_insufficient", "Insufficient L\$ balance (short L\$%1\$d)."), shortfall)
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("thumbnail_upload_confirm_balance", "Balance: L\$%1\$d · Remaining: L\$%2\$d"), balanceLinden, remaining)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shortfall > 0) contentCs.error else contentCs.onSurfaceVariant,
                )
            }
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                verticalSpacing = density.listSpacing,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("change_thumbnail_fee_cancel"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
                ThemedButton(
                    onClick = onConfirm,
                    enabled = canConfirm,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("change_thumbnail_fee_confirm"),
                ) {
                    Text(
                        text = if (fee > 0) {
                            stringResource(ViewerResourceBridge.stringResByName("thumbnail_upload_confirm_btn_fee", "Upload for L\$%1\$d"), fee)
                        } else {
                            stringResource(ViewerResourceBridge.stringResByName("thumbnail_upload_confirm_btn_free", "Upload (Free)"))
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ChangeThumbnailActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(LocalLinkpointLook.current.cardShape)
            .themedEnabledState(enabled)
            .themedAudioClickable(shape = LocalLinkpointLook.current.cardShape, drawBorder = false, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = density.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        // guardrail-allow-unforwarded-enabled: parent Row applies Modifier.themedEnabledState(enabled); forwarding would double-dim
        ThemedSurface(
            shape = look.badgeShape,
            containerColor = cs.surfaceContainer,
            modifier = Modifier.size(40.dp),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = LinkpointIcons.Nav.ChevronRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
