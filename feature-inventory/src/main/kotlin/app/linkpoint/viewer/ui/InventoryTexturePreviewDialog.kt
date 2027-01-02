package app.linkpoint.viewer.ui

import android.content.ClipData
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.evictSingleTexture
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private const val TEXTURE_PREVIEW_COMPACT_HEIGHT_FRACTION: Float = 0.34f
private val TEXTURE_PREVIEW_COMPACT_MIN_HEIGHT = 112.dp
private val TEXTURE_PREVIEW_PORTRAIT_MIN_HEIGHT = 200.dp
private val TEXTURE_PREVIEW_PORTRAIT_MAX_HEIGHT = 240.dp

/** Selectable aspect-ratio presets for inspecting non-square textures in [InventoryTexturePreviewDialog]. */
enum class TexturePreviewAspectRatio(
    val id: String,
    val ratio: Float?,
    @param:StringRes val labelRes: Int,
) {
    ORIGINAL("original", null, FeatureInventoryR.string.commerce_inv_texture_aspect_original),
    SQUARE("1_1", 1f, FeatureInventoryR.string.commerce_inv_texture_aspect_1_1),
    FOUR_THREE("4_3", 4f / 3f, FeatureInventoryR.string.commerce_inv_texture_aspect_4_3),
    THREE_TWO("3_2", 3f / 2f, FeatureInventoryR.string.commerce_inv_texture_aspect_3_2),
    SIXTEEN_NINE("16_9", 16f / 9f, FeatureInventoryR.string.commerce_inv_texture_aspect_16_9),
    THREE_FOUR("3_4", 3f / 4f, FeatureInventoryR.string.commerce_inv_texture_aspect_3_4),
    NINE_SIXTEEN("9_16", 9f / 16f, FeatureInventoryR.string.commerce_inv_texture_aspect_9_16),
}

/** Encodes compact Bundle-safe metadata for SAF texture export across Activity recreation. */
fun encodeTextureExportMetadata(
    assetId: UUID,
    format: TextureExportFormat,
): String = "$assetId:${format.name}"

/** Decodes compact SAF texture export metadata, returning `null` if missing or malformed. */
fun decodeTextureExportMetadata(metadata: String?): Pair<UUID, TextureExportFormat>? {
    val raw = metadata?.takeIf { it.isNotBlank() } ?: return null
    val separator = raw.lastIndexOf(':')
    if (separator <= 0 || separator >= raw.lastIndex) return null
    val assetId = runCatching { UUID.fromString(raw.substring(0, separator)) }.getOrNull() ?: return null
    val format = runCatching { TextureExportFormat.valueOf(raw.substring(separator + 1)) }.getOrNull() ?: return null
    return assetId to format
}

/**
 * Inline zoomable J2K Texture Preview modal for Inventory texture items (`assetType == 0`).
 * Strictly uses `MaterialTheme.colorScheme` (including the alpha checkerboard) and supports
 * 1x / 2x / 4x presets, pinch/pan zoom, transparency toggle, UUID copy, and full-permission
 * Save As PNG / TGA export via Android Storage Access Framework.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryTexturePreviewDialog(
    host: ViewerHost,
    item: InventoryItem,
    onDismiss: () -> Unit,
    loadTexture: (suspend (UUID) -> TextureData?)? = null,
    decodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    loadPreviewTexture: (suspend (UUID, Int) -> TextureData?)? = null,
    onPreviewBitmapAllocated: ((Bitmap) -> Unit)? = null,
    onEvictTexture: ((UUID) -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val previewMaxDimensionPx = remember(deviceTier) { texturePreviewMaxDimensionPx(deviceTier) }

    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewAndroidBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var texWidth by remember { mutableIntStateOf(0) }
    var texHeight by remember { mutableIntStateOf(0) }
    var hasAlpha by remember { mutableStateOf(false) }
    var showCheckerboard by remember { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var copiedNotice by remember { mutableStateOf(false) }
    var selectedFormat by rememberSaveable { mutableStateOf(TextureExportFormat.PNG) }
    var isExporting by remember { mutableStateOf(false) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var exportStatusIsError by remember { mutableStateOf(false) }

    fun clearAndRecyclePreviewBitmap() {
        val previous = previewAndroidBitmap
        previewBitmap = null
        previewAndroidBitmap = null
        if (previous != null && !previous.isRecycled) {
            previous.recycle()
        }
    }

    fun replacePreviewBitmap(next: Bitmap?) {
        val previous = previewAndroidBitmap
        previewBitmap = next?.takeIf { !it.isRecycled }?.asImageBitmap()
        previewAndroidBitmap = next
        if (next != null) {
            onPreviewBitmapAllocated?.invoke(next)
        }
        if (previous != null && previous !== next && !previous.isRecycled) {
            previous.recycle()
        }
    }

    val noAssetUuidError = stringResource(FeatureInventoryR.string.commerce_inv_texture_no_asset_uuid)
    val downloadFailedError = stringResource(FeatureInventoryR.string.commerce_inv_texture_download_failed)
    val bufferEmptyError = stringResource(FeatureInventoryR.string.commerce_inv_texture_buffer_empty)
    val loadFailedError = stringResource(FeatureInventoryR.string.commerce_inv_texture_load_failed)
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val resolved = inv.resolveItem(item)
    val assetId =
        resolved.assetId.takeUnless {
            resolved.assetType == InventoryActionLogic.ASSET_LINK || it == Messages.NULL_UUID ||
                AvatarTextureSlots.isBomSentinel(it)
        }
    val canSaveAs = InventoryTextureExportLogic.canSaveAs(inv, item)
    var selectedAspectRatio by remember(assetId) { mutableStateOf(TexturePreviewAspectRatio.ORIGINAL) }

    fun evictAndReload(targetAssetId: UUID) {
        if (onEvictTexture != null) {
            onEvictTexture(targetAssetId)
        } else {
            val _ = host.evictSingleTexture(targetAssetId)
        }
        reloadNonce++
    }

    fun performTextureExport(
        uri: Uri,
        format: TextureExportFormat,
        metadata: String?,
    ) {
        val decodedMeta = decodeTextureExportMetadata(metadata)
        val exportAssetId = decodedMeta?.takeIf { it.second == format }?.first
        if (exportAssetId == null) {
            val _ = scope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                }
                exportStatus = context.getString(FeatureInventoryR.string.commerce_inv_texture_no_asset_uuid)
                exportStatusIsError = true
            }
            return
        }
        val _ = scope.launch {
            var completed = false
            try {
                if (host.rlvaEnabled.value && !host.session.rlva.canViewTexture()) {
                    exportStatus = context.getString(ViewerResourceBridge.stringResByName("world_rlva_texture_view_locked_message", "Texture previews are currently restricted by an active RLVa session."))
                    exportStatusIsError = true
                    return@launch
                }
                val liveInv = host.session.inventory.value
                if (!InventoryTextureExportLogic.canSaveAs(liveInv, item)) {
                    exportStatus = context.getString(FeatureInventoryR.string.commerce_inv_texture_export_not_permitted)
                    exportStatusIsError = true
                    return@launch
                }
                isExporting = true
                exportStatus = null
                exportStatusIsError = false
                val encodeFailedMsg = context.getString(FeatureInventoryR.string.commerce_inv_texture_export_encode_failed)
                val result = exportFullResolutionTexture(
                    format = format,
                    loadFullResTexture = {
                        if (loadTexture != null) {
                            loadTexture(exportAssetId)
                        } else {
                            host.textures.awaitTexture(exportAssetId)
                        }
                    },
                    writeOutput = { writer ->
                        SafDocumentWriter.writeStream(
                            context = context,
                            uri = uri,
                            openErrorMessage = context.getString(FeatureInventoryR.string.commerce_inv_texture_export_open_failed),
                            writer = writer,
                        )
                    },
                    downloadFailedMessage = context.getString(FeatureInventoryR.string.commerce_inv_texture_download_failed),
                    bufferEmptyMessage = context.getString(FeatureInventoryR.string.commerce_inv_texture_buffer_empty),
                    encodeFailedMessage = encodeFailedMsg,
                    decodeDispatcher = decodeDispatcher,
                )
                result.fold(
                    onSuccess = {
                        completed = true
                        exportStatus = context.getString(FeatureInventoryR.string.commerce_inv_texture_export_saved, format.displayLabel)
                        exportStatusIsError = false
                    },
                    onFailure = { err ->
                        exportStatus = context.getString(
                            FeatureInventoryR.string.commerce_inv_texture_export_failed,
                            err.toUserFacingError(context, fallbackMessage = encodeFailedMsg),
                        )
                        exportStatusIsError = true
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (!completed) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                    }
                }
                isExporting = false
            }
        }
    }

    val savePngLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = TextureExportFormat.PNG.mimeType,
    ) { uri, _, metadata ->
        performTextureExport(uri, TextureExportFormat.PNG, metadata)
    }
    val saveTgaLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = TextureExportFormat.TGA.mimeType,
    ) { uri, _, metadata ->
        performTextureExport(uri, TextureExportFormat.TGA, metadata)
    }

    DisposableEffect(Unit) {
        onDispose {
            clearAndRecyclePreviewBitmap()
        }
    }

    LaunchedEffect(host.snapshotPreviewTrimEvent) {
        host.snapshotPreviewTrimEvent.drop(1).collect {
            clearAndRecyclePreviewBitmap()
        }
    }

    LaunchedEffect(textureViewLocked, assetId, reloadNonce, previewMaxDimensionPx) {
        clearAndRecyclePreviewBitmap()
        if (textureViewLocked) {
            loading = false
            error = null
            exportStatus = null
            exportStatusIsError = false
            return@LaunchedEffect
        }
        if (assetId == null) {
            loading = false
            error = noAssetUuidError
            exportStatus = null
            exportStatusIsError = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        exportStatus = null
        exportStatusIsError = false
        zoom = 1f
        pan = Offset.Zero
        try {
            val decoded = when {
                loadPreviewTexture != null -> loadPreviewTexture(assetId, previewMaxDimensionPx)
                loadTexture != null -> loadTexture(assetId)
                else -> host.textures.awaitTexture(assetId, targetMaxDimension = previewMaxDimensionPx)
            }
            if (decoded == null) {
                error = downloadFailedError
            } else {
                val bmp = withContext(decodeDispatcher) {
                    val candidate = decoded.toUiBitmap(maxDimensionPx = previewMaxDimensionPx)
                    if (!currentCoroutineContext().isActive) {
                        if (candidate != null && !candidate.isRecycled) {
                            candidate.recycle()
                        }
                        null
                    } else {
                        candidate
                    }
                }
                if (bmp == null) {
                    error = bufferEmptyError
                } else {
                    texWidth = decoded.width
                    texHeight = decoded.height
                    hasAlpha = decoded.hasAlpha
                    replacePreviewBitmap(bmp)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.toUserFacingError(context, fallbackMessage = loadFailedError)
        } finally {
            loading = false
        }
    }

    if (textureViewLocked) {
        RlvaTextureViewLockedModalDialog(
            host = host,
            title = item.name,
            testTag = "inventory_texture_preview_rlva_locked",
            onDismiss = onDismiss,
        )
        return
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = item.name,
        onClose = onDismiss,
        canDismiss = !isExporting,
        enableReaderTypographyToggle = true,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("inventory_texture_preview_dialog"),
        footer = {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TexturePreviewFooterCloseButton(
                    enabled = !isExporting,
                    onClick = onDismiss,
                )
                if (assetId != null && error == null) {
                    ThemedButton(
                        onClick = { evictAndReload(assetId) },
                        enabled = !loading && !isExporting,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("texture_preview_refresh"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.commerce_inv_texture_refresh))
                    }
                }
                when {
                    error != null && !loading && assetId != null -> {
                        ThemedButton(
                            onClick = { evictAndReload(assetId) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("texture_preview_retry"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.commerce_inventory_shopping_too_retry))
                        }
                    }

                    canSaveAs && previewBitmap != null -> {
                        ThemedButton(
                            onClick = {
                                if (!InventoryTextureExportLogic.canSaveAs(host.session.inventory.value, item)) {
                                    exportStatus = context.getString(FeatureInventoryR.string.commerce_inv_texture_export_not_permitted)
                                    exportStatusIsError = true
                                    return@ThemedButton
                                }
                                val currentAssetId = assetId ?: run {
                                    exportStatus = context.getString(FeatureInventoryR.string.commerce_inv_texture_no_asset_uuid)
                                    exportStatusIsError = true
                                    return@ThemedButton
                                }
                                val suggestedName = InventoryTextureExportLogic.suggestedFileName(
                                    itemName = resolved.name,
                                    format = selectedFormat,
                                )
                                val launcher = when (selectedFormat) {
                                    TextureExportFormat.PNG -> savePngLauncher
                                    TextureExportFormat.TGA -> saveTgaLauncher
                                }
                                val _ = launcher.launchWithMetadataOnly(
                                    suggestedFileName = suggestedName,
                                    metadata = encodeTextureExportMetadata(currentAssetId, selectedFormat),
                                ) {
                                    exportStatus = context.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                                    exportStatusIsError = true
                                }
                            },
                            enabled = !isExporting && assetId != null,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("texture_preview_save_as"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Save,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(
                                if (selectedFormat == TextureExportFormat.PNG) {
                                    stringResource(FeatureInventoryR.string.commerce_inv_texture_save_as_png)
                                } else {
                                    stringResource(FeatureInventoryR.string.commerce_inv_texture_save_as_tga)
                                },
                            )
                        }
                    }
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val applyZoom: (Float) -> Unit = { next ->
                val clamped = TexturePreviewAccessibility.clampZoom(next)
                zoom = clamped
                pan = TexturePreviewAccessibility.clampPan(pan, clamped)
            }
            val applyPan: (Float, Float) -> Unit = { dx, dy ->
                pan = TexturePreviewAccessibility.stepPan(pan, dx, dy, zoom)
            }
            val resetView: () -> Unit = {
                zoom = TexturePreviewAccessibility.MIN_ZOOM
                pan = Offset.Zero
            }

            val zoomStateDescription = TexturePreviewAccessibility.formatZoomState(zoom, pan).asString()
            val ambientLayout = LocalWindowLayoutClass.current
            val effectiveWindowHeightDp = if (ambientLayout != WindowLayoutClass.DEFAULT) {
                ambientLayout.heightDp.dp
            } else {
                currentLinkpointWindowClass().heightDp.dp
            }
            val compactPreviewMaxHeight = resolveViewportBoundedCanvasMaxHeight(
                windowHeightDp = effectiveWindowHeightDp,
                compactHeightFraction = TEXTURE_PREVIEW_COMPACT_HEIGHT_FRACTION,
                minHeight = TEXTURE_PREVIEW_COMPACT_MIN_HEIGHT,
            )

            ThemedSurface(
                containerColor = contentCs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .viewportBoundedHeightIn(
                        availableMaxHeight = compactPreviewMaxHeight,
                        minHeight = TEXTURE_PREVIEW_PORTRAIT_MIN_HEIGHT,
                        maxHeight = TEXTURE_PREVIEW_PORTRAIT_MAX_HEIGHT,
                    )
                    .linkpointDpadCapture(
                        shape = MaterialTheme.shapes.medium,
                        baseStateDescription = zoomStateDescription,
                        onNavigationKeyEvent = { event ->
                            TexturePreviewAccessibility.handlePreviewKeyEvent(
                                key = event.key,
                                type = event.type,
                                zoom = zoom,
                                isCaptured = false,
                                onZoomIn = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, TexturePreviewAccessibility.ZOOM_STEP)) },
                                onZoomOut = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, -TexturePreviewAccessibility.ZOOM_STEP)) },
                                onPan = applyPan,
                                onReset = resetView,
                            )
                        },
                        onCapturedKeyEvent = { event ->
                            TexturePreviewAccessibility.handlePreviewKeyEvent(
                                key = event.key,
                                type = event.type,
                                zoom = zoom,
                                isCaptured = true,
                                onZoomIn = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, TexturePreviewAccessibility.ZOOM_STEP)) },
                                onZoomOut = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, -TexturePreviewAccessibility.ZOOM_STEP)) },
                                onPan = applyPan,
                                onReset = resetView,
                            )
                        },
                    )
                    .clip(LocalLinkpointLook.current.cardShape)
                    .testTag("texture_preview_surface")
                    .semantics(
                        properties = TexturePreviewAccessibility.buildPreviewSemantics(
                            itemName = item.name,
                            zoom = zoom,
                            pan = pan,
                            onZoomIn = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, TexturePreviewAccessibility.ZOOM_STEP)) },
                            onZoomOut = { applyZoom(TexturePreviewAccessibility.stepZoom(zoom, -TexturePreviewAccessibility.ZOOM_STEP)) },
                            onPan = applyPan,
                            onReset = resetView,
                            previewDescription = stringResource(FeatureInventoryR.string.commerce_inv_texture_preview_cd, item.name),
                            zoomStateDescription = zoomStateDescription,
                            labels = TexturePreviewAccessibility.PreviewSemanticsLabels(
                                zoomIn = stringResource(ViewerResourceBridge.stringResByName("world_map_action_zoom_in", "Zoom in")),
                                zoomOut = stringResource(ViewerResourceBridge.stringResByName("world_map_action_zoom_out", "Zoom out")),
                                panLeft = stringResource(FeatureInventoryR.string.commerce_inv_pan_left_cd),
                                panRight = stringResource(FeatureInventoryR.string.commerce_inv_pan_right_cd),
                                panUp = stringResource(FeatureInventoryR.string.commerce_inv_pan_up_cd),
                                panDown = stringResource(FeatureInventoryR.string.commerce_inv_pan_down_cd),
                                resetView = stringResource(FeatureInventoryR.string.commerce_inv_reset_view_cd),
                            ),
                            performUiAudio = rememberUiAudioPerformer(),
                        ),
                    )
                    .pointerInput(previewBitmap) {
                        detectTransformGestures { _, panChange, zoomChange, _ ->
                            val nextZoom = TexturePreviewAccessibility.clampZoom(zoom * zoomChange)
                            zoom = nextZoom
                            pan = TexturePreviewAccessibility.stepPan(pan, panChange.x, panChange.y, nextZoom)
                        }
                    },
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (showCheckerboard && previewBitmap != null) {
                        val tileA = contentCs.surfaceContainerLowest
                        val tileB = contentCs.surfaceContainerHighest
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cell = 14.dp.toPx()
                            val cols = (size.width / cell).toInt() + 1
                            val rows = (size.height / cell).toInt() + 1
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    drawRect(
                                        color = if ((r + c) % 2 == 0) tileA else tileB,
                                        topLeft = Offset(c * cell, r * cell),
                                        size = Size(cell, cell),
                                    )
                                }
                            }
                        }
                    }

                    when {
                        loading -> {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Block,
                                label = stringResource(FeatureInventoryR.string.commerce_inv_decoding_j2k_texture),
                            )
                        }

                        error != null -> {
                            ThemedInlineStatusBanner(
                                message = error!!,
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .padding(LocalLinkpointDensity.current.sectionSpacing)
                                    .testTag("texture_preview_decode_error"),
                            )
                        }

                        previewBitmap != null -> {
                            val targetRatio = selectedAspectRatio.ratio
                            val imageBaseModifier = if (targetRatio != null) {
                                Modifier.widthIn(max = TEXTURE_PREVIEW_PORTRAIT_MAX_HEIGHT * targetRatio).viewportBoundedAspectRatio(ratio = targetRatio, compactHeightFraction = TEXTURE_PREVIEW_COMPACT_HEIGHT_FRACTION, minHeight = TEXTURE_PREVIEW_COMPACT_MIN_HEIGHT)
                            } else {
                                Modifier.fillMaxSize()
                            }
                            Image(
                                bitmap = previewBitmap!!,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("shell_bug_report_preview_of_cd", "Preview of %1\$s"), item.name),
                                contentScale = if (targetRatio != null) ContentScale.FillBounds else ContentScale.Fit,
                                modifier = imageBaseModifier
                                    .testTag("texture_preview_image")
                                    .graphicsLayer {
                                        scaleX = zoom
                                        scaleY = zoom
                                        translationX = pan.x
                                        translationY = pan.y
                                    },
                            )
                        }
                    }
                }
            }

            if (previewBitmap != null) {
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedFlowActionRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                        itemVerticalAlignment = Alignment.CenterVertically,
                        fillMaxWidth = false,
                    ) {
                        for (preset in listOf(1f, 2f, 4f)) {
                            ThemedChip(
                                label = "${preset.toInt()}x",
                                selected = kotlin.math.abs(zoom - preset) < 0.25f,
                                role = Role.RadioButton,
                                onClick = {
                                    zoom = preset
                                    if (preset == 1f) pan = Offset.Zero
                                },
                                modifier = Modifier.testTag("texture_preview_zoom_${preset.toInt()}x"),
                            )
                        }
                    }
                    ThemedChip(
                        label = stringResource(FeatureInventoryR.string.commerce_inv_alpha_chip),
                        icon = LinkpointIcons.World.GridNetwork,
                        checked = showCheckerboard,
                        onClick = { showCheckerboard = !showCheckerboard },
                        modifier = Modifier.testTag("texture_preview_checkerboard_toggle"),
                    )
                }
                ThemedFlowActionRow(
                    modifier = Modifier
                        .selectableGroup()
                        .testTag("texture_preview_aspect_ratio_row"),
                    horizontalSpacing = 6.dp,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    for (preset in TexturePreviewAspectRatio.entries) {
                        ThemedChip(
                            label = stringResource(preset.labelRes),
                            selected = selectedAspectRatio == preset,
                            role = Role.RadioButton,
                            onClick = { selectedAspectRatio = preset },
                            modifier = Modifier.testTag("texture_preview_aspect_${preset.id}"),
                        )
                    }
                }
                if (zoom > 1.01f) {
                    ThemedFlowActionRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.CenterHorizontally),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedIconButton(
                            onClick = { applyPan(TexturePreviewAccessibility.PAN_STEP, 0f) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("texture_preview_pan_left"),
                        ) {
                            Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_pan_left_cd))
                        }
                        ThemedIconButton(
                            onClick = { applyPan(0f, TexturePreviewAccessibility.PAN_STEP) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("texture_preview_pan_up"),
                        ) {
                            Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_pan_up_cd))
                        }
                        ThemedIconButton(
                            onClick = { applyPan(0f, -TexturePreviewAccessibility.PAN_STEP) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("texture_preview_pan_down"),
                        ) {
                            Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_pan_down_cd))
                        }
                        ThemedIconButton(
                            onClick = { applyPan(-TexturePreviewAccessibility.PAN_STEP, 0f) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("texture_preview_pan_right"),
                        ) {
                            Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_pan_right_cd))
                        }
                        ThemedIconButton(
                            onClick = resetView,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("texture_preview_pan_reset"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = stringResource(FeatureInventoryR.string.commerce_inv_reset_zoom_pan_cd))
                        }
                    }
                }
                Text(
                    text = stringResource(
                        ViewerResourceBridge.stringResByName("commerce_texture_dimensions_format", "%1\$d × %2\$dpx · %3\$s"),
                        texWidth,
                        texHeight,
                        if (hasAlpha) {
                            stringResource(FeatureInventoryR.string.commerce_texture_rgba_alpha)
                        } else {
                            stringResource(FeatureInventoryR.string.commerce_texture_rgb_opaque)
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }

            if (assetId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = assetId.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    val textureUuidClipLabel =
                        stringResource(FeatureInventoryR.string.commerce_texture_uuid_clip_label)
                    ThemedButton(
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(textureUuidClipLabel, assetId.toString())
                                        .toClipEntry(),
                                )
                                copiedNotice = true
                            }
                        },
                        modifier = Modifier.testTag("texture_preview_copy_uuid"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            if (copiedNotice) {
                                stringResource(FeatureInventoryR.string.commerce_upload_copied)
                            } else {
                                stringResource(ViewerResourceBridge.stringResByName("commerce_upload_copy_uuid", "Copy UUID"))
                            },
                        )
                    }
                }
            }

            if (previewBitmap != null) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                if (canSaveAs) {
                    AdaptiveContentActionRow(
                        actionsModifier = Modifier.selectableGroup(),
                        horizontalSpacing = 6.dp,
                        compactWidthThreshold = 300.dp,
                        content = {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("commerce_inv_texture_full_perms_badge", "Copy · Mod · Trans")),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        actions = {
                            for (format in TextureExportFormat.entries) {
                                ThemedChip(
                                    label = format.displayLabel,
                                    selected = selectedFormat == format,
                                    role = Role.RadioButton,
                                    enabled = !isExporting,
                                    onClick = { selectedFormat = format },
                                    modifier = Modifier.testTag("texture_preview_format_${format.extension}"),
                                )
                            }
                        },
                    )
                } else {
                    Text(
                        text = stringResource(FeatureInventoryR.string.commerce_inv_texture_save_requires_full_perms),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("texture_preview_save_restricted_note"),
                    )
                }

                if (isExporting) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        label = stringResource(FeatureInventoryR.string.commerce_inv_texture_export_saving, selectedFormat.displayLabel),
                        modifier = Modifier.testTag("texture_preview_export_progress"),
                    )
                } else if (exportStatus != null) {
                    ThemedInlineStatusBanner(
                        message = exportStatus!!,
                        tone = if (exportStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag("texture_preview_export_status"),
                    )
                }
            }
        }
    }
}

@Composable
private fun TexturePreviewFooterCloseButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ThemedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("texture_preview_footer_close"),
        variant = ThemedButtonVariant.TEXT,
    ) {
        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_inventory_shopping_too_close", "Close")))
    }
}
