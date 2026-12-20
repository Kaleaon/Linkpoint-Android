package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.UploadQuoteExpiredException
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Decodes a [TextureData] (bottom-up RGBA8888) into a top-down [Bitmap] bounded to
 * [OutfitLookbookStore.MAX_THUMB_WIDTH] x [OutfitLookbookStore.MAX_THUMB_HEIGHT] (`<= 256x320` px)
 * so grid and detail thumbnail previews stay lightweight in memory.
 */
internal fun TextureData.toBoundedThumbnailBitmap(): Bitmap? {
    val raw = levels.firstOrNull() ?: return null
    if (width <= 0 || height <= 0) return null
    val rowBytes = width * 4
    if (raw.size < rowBytes * height) return null
    val flipped = ByteArray(rowBytes * height)
    for (y in 0 until height) {
        val srcOffset = (height - 1 - y) * rowBytes
        System.arraycopy(raw, srcOffset, flipped, y * rowBytes, rowBytes)
    }
    val full = runCatching {
        val bmp = createBitmap(width, height)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(flipped))
        bmp
    }.getOrNull() ?: return null
    val bounded = OutfitLookbookStore.downscaleThumbnail(full)
    if (bounded !== full && !full.isRecycled) {
        full.recycle()
    }
    return bounded
}

private const val THUMBNAIL_J2C_MAX_DIMENSION = 256
private const val THUMBNAIL_LOG_TAG = "ChangeThumbnailSheet"
private const val MAX_CAUSE_CHAIN_DEPTH = 16

/**
 * Maps a thumbnail operation exception to a plain, localized user-facing reason without exposing
 * raw HTTP status codes, parser diagnostics, or UUIDs. Traverses the cause chain so wrapped
 * [UploadQuoteExpiredException] instances still map to the quote-expired message.
 */
internal fun mapThumbnailErrorMessage(context: Context, error: Throwable): String {
    val causeChain = generateSequence(error) { it.cause }
        .take(MAX_CAUSE_CHAIN_DEPTH)
        .toList()
    val resId = when {
        causeChain.any { it is UploadQuoteExpiredException } -> R.string.thumbnail_error_quote_expired
        causeChain.any { it is IOException } -> R.string.thumbnail_error_network
        causeChain.any { it is IllegalStateException } -> R.string.thumbnail_error_unavailable
        causeChain.any { it is IllegalArgumentException } -> R.string.thumbnail_error_invalid_target
        else -> R.string.thumbnail_error_unknown
    }
    return context.getString(resId)
}

/**
 * Encodes an Android [Bitmap] into a JPEG2000 (`.j2c`) codestream sized for Second Life inventory
 * thumbnails (`<= 256` px power-of-two).
 */
internal fun encodeThumbnailBitmapToJ2c(bitmap: Bitmap): ByteArray {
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
 * Reusable thumbnail preview composable backed by [ViewerHost.textures] (`<= 256x320` px) with a
 * styled icon fallback when [textureId] is null or still loading.
 */
@Composable
internal fun InventoryThumbnailPreview(
    host: ViewerHost,
    textureId: UUID?,
    contentDescription: String,
    fallbackIcon: ImageVector,
    modifier: Modifier = Modifier,
    fallbackTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val validId = textureId?.takeUnless { it == Messages.NULL_UUID }
    var imageBitmap by remember(validId) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(validId) {
        imageBitmap = null
        if (validId == null) return@LaunchedEffect
        val decoded = host.textures.awaitTexture(validId) ?: return@LaunchedEffect
        imageBitmap = withContext(Dispatchers.Default) {
            decoded.toBoundedThumbnailBitmap()?.asImageBitmap()
        }
    }

    val bmp = imageBitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = null,
                tint = fallbackTint,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/** Target whose thumbnail is being edited in [ChangeThumbnailSheet]. */
internal sealed interface ChangeThumbnailTarget {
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

private data class PendingThumbnailUpload(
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
internal fun ChangeThumbnailSheet(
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
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsState()
    val isConnected = connState == ConnectionState.CONNECTED
    val caps by host.session.capabilities.collectAsState()
    val balanceLinden by host.session.balance.collectAsState()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsState()
    val aisSupported = aisSupportedOverride ?: (isConnected && host.session.isAisThumbnailSupported)
    val hasUploadCap = onRequestUploadQuote != null ||
        (isConnected && !caps["NewFileAgentInventory"].isNullOrBlank())

    var busy by remember { mutableStateOf(false) }
    var inlineStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var inlineIsError by rememberSaveable { mutableStateOf(false) }
    var showTexturePicker by rememberSaveable { mutableStateOf(false) }
    var showSnapshotSourceChooser by rememberSaveable { mutableStateOf(false) }
    var showClearConfirmation by rememberSaveable { mutableStateOf(false) }
    var quotingUpload by remember { mutableStateOf(false) }
    var pendingUpload by remember { mutableStateOf<PendingThumbnailUpload?>(null) }

    fun reportThumbnailError(action: String, error: Exception) {
        Log.w(THUMBNAIL_LOG_TAG, "Thumbnail $action failed for ${target.id}", error)
        val reason = mapThumbnailErrorMessage(ctx, error)
        inlineStatus = ctx.getString(R.string.thumbnail_status_update_failed, target.name, reason)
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

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accountScope = host.activeAccountKey()
    val inv by host.session.inventory.collectAsState()
    val outfitFolder = when (target) {
        is ChangeThumbnailTarget.OutfitFolder -> target.folder
        is ChangeThumbnailTarget.GeneralFolder -> if (target.isOutfitFolder) target.folder else null
        is ChangeThumbnailTarget.Item -> null
    }
    val remoteTextureId = remember(target.id, target.currentThumbnailId, outfitFolder, inv.items) {
        if (outfitFolder != null) {
            resolveOutfitRemoteTextureId(outfitFolder, inv)
        } else {
            target.currentThumbnailId?.takeUnless { it == Messages.NULL_UUID }
        }
    }

    // Resolve current preview bitmap (synced texture or local WebP cache for outfits).
    val previewBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = target.id,
        key3 = Triple(remoteTextureId, thumbnailRevision, target.isOutfitFolder),
    ) {
        value = if (target.isOutfitFolder) {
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
            inlineStatus = ctx.getString(R.string.thumbnail_status_upload_cap_unavailable)
            inlineIsError = true
            return
        }
        quotingUpload = true
        inlineStatus = ctx.getString(R.string.thumbnail_upload_quoting)
        inlineIsError = false
        scope.launch {
            try {
                val uploadName = "${target.name.take(48)} Thumbnail"
                val j2cBytes = withContext(Dispatchers.Default) {
                    encodeThumbnailBitmapToJ2c(captured)
                }
                val quote = if (onRequestUploadQuote != null) {
                    onRequestUploadQuote(uploadName)
                } else {
                    host.session.requestTextureUploadQuote(
                        name = uploadName,
                        description = "Thumbnail for ${target.name}",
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
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val decoded = withContext(Dispatchers.IO) {
                val sampled = BoundedBitmapDecoder.decodeUri(
                    contentResolver = ctx.contentResolver,
                    uri = uri,
                    maxWidthPx = OutfitLookbookStore.MAX_THUMB_WIDTH,
                    maxHeightPx = OutfitLookbookStore.MAX_THUMB_HEIGHT,
                    preserveMinimumResolution = true,
                ) ?: return@withContext null
                val bounded = OutfitLookbookStore.downscaleThumbnail(sampled)
                if (bounded !== sampled && !sampled.isRecycled) {
                    sampled.recycle()
                }
                bounded
            }
            if (decoded != null) {
                startQuoteForBitmap(decoded)
            } else {
                inlineStatus = ctx.getString(R.string.world_outfit_lookbook_thumb_unavailable)
                inlineIsError = true
            }
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(R.string.thumbnail_sheet_title, target.name),
        sheetState = sheetState,
        modifier = Modifier.testTag("change_thumbnail_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 20.dp),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.thumbnail_sheet_title, target.name),
                    style = MaterialTheme.typography.titleLarge,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading()
                        .testTag("change_thumbnail_title"),
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("change_thumbnail_close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.thumbnail_sheet_close_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            // Centered 4:3 Preview
            ChangeThumbnailPreviewHeader(
                target = target,
                previewBitmap = previewBitmap,
                aisSupported = aisSupported,
            )

            // Inline status / progress banner
            inlineStatus?.let { statusText ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .then(
                            if (inlineIsError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        )
                        .testTag("change_thumbnail_inline_status"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        color = if (inlineIsError) cs.error else cs.primary,
                    )
                }
            }

            // Action Rows
            val canSync = aisSupported || onUpdateThumbnail != null
            ChangeThumbnailActionRow(
                icon = Icons.Filled.PhotoLibrary,
                title = stringResource(R.string.thumbnail_sheet_pick_inventory_title),
                subtitle = stringResource(R.string.thumbnail_sheet_pick_inventory_subtitle),
                enabled = !busy && !quotingUpload && canSync,
                onClick = { showTexturePicker = true },
                modifier = Modifier.testTag("change_thumbnail_pick_inventory"),
            )

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))

            ChangeThumbnailActionRow(
                icon = Icons.Filled.PhotoCamera,
                title = stringResource(R.string.thumbnail_sheet_capture_upload_title),
                subtitle = stringResource(
                    if (canSync && !hasUploadCap) {
                        R.string.thumbnail_status_upload_cap_unavailable
                    } else {
                        R.string.thumbnail_sheet_capture_upload_subtitle
                    },
                ),
                enabled = !busy && !quotingUpload && canSync && hasUploadCap,
                onClick = { showSnapshotSourceChooser = true },
                modifier = Modifier.testTag("change_thumbnail_capture_upload"),
            )

            if (target.isOutfitFolder) {
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))

                ChangeThumbnailActionRow(
                    icon = Icons.Filled.Smartphone,
                    title = stringResource(R.string.thumbnail_sheet_save_local_title),
                    subtitle = stringResource(R.string.thumbnail_sheet_save_local_subtitle),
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
                                            ctx.getString(R.string.world_outfit_lookbook_thumb_updated, target.name),
                                            false,
                                        )
                                        onDismiss()
                                    } else {
                                        inlineStatus = ctx.getString(R.string.world_outfit_lookbook_thumb_unavailable)
                                        inlineIsError = true
                                    }
                                } else {
                                    inlineStatus = ctx.getString(R.string.world_outfit_lookbook_thumb_unavailable)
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

            Spacer(Modifier.height(8.dp))

            // Destructive Clear Thumbnail button
            val hasThumbnail = target.currentThumbnailId?.takeUnless { it == Messages.NULL_UUID } != null ||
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
                        text = stringResource(R.string.thumbnail_sheet_clear_action),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (clearEnabled) cs.error else cs.onSurfaceVariant,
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
            titleOverride = stringResource(R.string.thumbnail_picker_dialog_title),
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
                                ctx.getString(R.string.thumbnail_status_synced, target.name),
                                false,
                            )
                            onDismiss()
                        } else {
                            inlineStatus = ctx.getString(R.string.thumbnail_status_ais_unavailable)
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
                    val captured = runCatching {
                        onCaptureViewportBitmap?.invoke() ?: host.captureOutfitCandidateBitmap()
                    }.getOrNull()
                    if (captured != null) {
                        startQuoteForBitmap(captured)
                    } else {
                        inlineStatus = ctx.getString(R.string.world_outfit_lookbook_thumb_unavailable)
                        inlineIsError = true
                    }
                }
            },
            onChooseDevicePhoto = {
                showSnapshotSourceChooser = false
                val _ = deviceImagePicker.safeLaunch("image/*") {
                    inlineStatus = ctx.getString(R.string.picker_photo_unavailable)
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
                inlineStatus = ctx.getString(R.string.thumbnail_upload_uploading)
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
                                ctx.getString(R.string.thumbnail_status_synced, target.name),
                                false,
                            )
                            onDismiss()
                        } else {
                            inlineStatus = ctx.getString(R.string.thumbnail_status_ais_unavailable)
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
        ConfirmDestructiveDialog(
            title = stringResource(R.string.thumbnail_clear_confirm_title),
            message = stringResource(R.string.thumbnail_clear_confirm_body, target.name),
            confirmLabel = stringResource(R.string.thumbnail_clear_confirm_action),
            confirmTestTag = "change_thumbnail_clear_confirm",
            dismissTestTag = "change_thumbnail_clear_cancel",
            onDismiss = { showClearConfirmation = false },
            onConfirm = {
                showClearConfirmation = false
                busy = true
                inlineStatus = null
                scope.launch {
                    try {
                        val synced = if (aisSupported || onUpdateThumbnail != null) {
                            persistSyncedThumbnail(null)
                        } else {
                            false
                        }
                        if (!synced && target.isOutfitFolder) {
                            withContext(Dispatchers.IO) {
                                val _ = host.deleteOutfitThumbnail(target.id)
                            }
                            onStatusMessage(
                                ctx.getString(R.string.thumbnail_status_cleared_local_only, target.name),
                                false,
                            )
                            onDismiss()
                        } else if (synced) {
                            onStatusMessage(
                                ctx.getString(R.string.thumbnail_status_cleared, target.name),
                                false,
                            )
                            onDismiss()
                        } else {
                            inlineStatus = ctx.getString(R.string.thumbnail_status_ais_unavailable)
                            inlineIsError = true
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reportThumbnailError("clear", e)
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun ChangeThumbnailPreviewHeader(
    target: ChangeThumbnailTarget,
    previewBitmap: Bitmap?,
    aisSupported: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = cs.surfaceContainer,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .width(176.dp)
                .aspectRatio(4f / 3f)
                .testTag("change_thumbnail_preview"),
        ) {
            val bmp = previewBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = target.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when (target) {
                            is ChangeThumbnailTarget.OutfitFolder -> Icons.Filled.Checkroom
                            is ChangeThumbnailTarget.GeneralFolder -> Icons.Filled.Folder
                            is ChangeThumbnailTarget.Item -> Icons.Filled.Inventory2
                        },
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(36.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (aisSupported) {
                    R.string.thumbnail_sheet_synced_caption
                } else {
                    R.string.thumbnail_sheet_ais_unavailable_caption
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (aisSupported) cs.onSurfaceVariant else cs.error,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("change_thumbnail_sync_caption"),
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
        title = stringResource(R.string.thumbnail_upload_source_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("change_thumbnail_source_dialog"),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemedButton(
                onClick = onCaptureViewport,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("change_thumbnail_source_viewport"),
            ) {
                Text(stringResource(R.string.thumbnail_upload_source_viewport))
            }
            ThemedButton(
                onClick = onChooseDevicePhoto,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("change_thumbnail_source_device"),
            ) {
                Text(stringResource(R.string.thumbnail_upload_source_device))
            }
        }
    }
}

@Composable
private fun ChangeThumbnailFeeConfirmDialog(
    targetName: String,
    upload: PendingThumbnailUpload,
    balanceLinden: Int?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val fee = upload.quote.uploadPrice
    val shortfall = AssetUploadLogic.balanceShortfall(balanceLinden, upload.quote)
    val remaining = AssetUploadLogic.remainingBalance(balanceLinden, upload.quote)
    val canConfirm = !busy && shortfall == 0
    ThemedDialog(
        title = stringResource(R.string.thumbnail_upload_confirm_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("change_thumbnail_fee_confirm_dialog"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                        .width(160.dp)
                        .aspectRatio(4f / 3f)
                        .clip(MaterialTheme.shapes.medium),
                )
            }
            Text(
                text = if (fee > 0) {
                    stringResource(R.string.thumbnail_upload_confirm_body_fee, fee)
                } else {
                    stringResource(R.string.thumbnail_upload_confirm_body_free)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
            )
            if (balanceLinden != null && remaining != null) {
                Text(
                    text = if (shortfall > 0) {
                        stringResource(R.string.thumbnail_upload_confirm_insufficient, shortfall)
                    } else {
                        stringResource(R.string.thumbnail_upload_confirm_balance, balanceLinden, remaining)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (shortfall > 0) cs.error else cs.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("change_thumbnail_fee_cancel"),
                ) {
                    Text(stringResource(R.string.action_cancel))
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
                            stringResource(R.string.thumbnail_upload_confirm_btn_fee, fee)
                        } else {
                            stringResource(R.string.thumbnail_upload_confirm_btn_free)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChangeThumbnailActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .themedEnabledState(enabled)
            .audioClickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = look.badgeShape,
            color = cs.surfaceContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = cs.primary,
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
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
