package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Session-scoped Local Texture picker sheet for Build Studio (Firestorm Local Texture parity).
 *
 * Allows creators to pick an image via zero-permission Photo Picker or capture a square texture
 * with CameraX (requesting `CAMERA` strictly on demand), apply it to the selected prim face at
 * L$0 cost, promote any entry to Upload Studio with one tap, or remove entries to free GPU memory.
 */
@Composable
internal fun LocalTexturePickerSheet(
    host: ViewerHost,
    onApplyLocalTexture: (LocalTextureEntry) -> Unit,
    onPromoteToUpload: (UUID) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val entries by host.session.localTextures.activeEntries.collectAsState()

    val cameraCaptureFocusRequester = remember { FocusRequester() }
    var showCameraDialog by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
    )

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        statusError = null
        statusNotice = null
        scope.launch {
            val registered = withContext(Dispatchers.IO) {
                runCatching {
                    val label = "local_${System.currentTimeMillis() / 1000L}"
                    val activeMaxDim = host.session.localTextures.maxDimension
                    LocalTextureBitmapHelper.registerUri(
                        context = ctx,
                        registry = host.session.localTextures,
                        uri = uri,
                        displayName = label,
                        maxDimension = activeMaxDim,
                    )
                }.getOrNull()
            }
            if (registered != null) {
                val (entry, evicted) = registered
                host.evictLocalTextureIds(evicted)
                onApplyLocalTexture(entry)
                onDismiss()
            } else {
                statusError = ctx.getString(R.string.world_build_studio_local_texture_load_failed)
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.world_build_studio_local_texture_title),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("local_texture_picker_close"),
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
        confirmButton = {},
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag("local_texture_picker_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.world_build_studio_local_texture_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedButton(
                    onClick = {
                        statusNotice = null
                        val _ = photoPicker.safeLaunch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        ) {
                            statusError = ctx.getString(R.string.picker_photo_unavailable)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("local_texture_pick_photo_btn"),
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_build_studio_local_texture_pick_photo))
                }
                ThemedButton(
                    onClick = {
                        statusError = null
                        statusNotice = null
                        if (!hasCameraHardware(ctx)) {
                            statusError = ctx.getString(R.string.upload_camera_unavailable)
                        } else {
                            cameraPermissionRequester.request(
                                onGranted = {
                                    statusNotice = null
                                    statusError = null
                                    showCameraDialog = true
                                },
                                onDenied = {
                                    statusNotice = null
                                    statusError = ctx.getString(R.string.upload_camera_permission_denied)
                                },
                            )
                        }
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .focusRequester(cameraCaptureFocusRequester)
                        .testTag("local_texture_capture_camera_btn"),
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_build_studio_local_texture_capture_camera))
                }
            }

            statusError?.let { err ->
                Text(
                    text = err,
                    color = cs.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("local_texture_picker_error"),
                )
            }

            statusNotice?.let { notice ->
                Text(
                    text = notice,
                    color = cs.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("local_texture_picker_status"),
                )
            }

            if (entries.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_build_studio_local_texture_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .linkpointPoliteStatus()
                        .testTag("local_texture_picker_empty"),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries.reversed(), key = { it.id }) { entry ->
                        LocalTextureEntryRow(
                            entry = entry,
                            onApply = {
                                onApplyLocalTexture(entry)
                                onDismiss()
                            },
                            onUpload = {
                                onDismiss()
                                onPromoteToUpload(entry.id)
                            },
                            onRemove = {
                                host.removeLocalTexture(entry.id)
                                statusError = null
                                statusNotice = ctx.getString(
                                    R.string.world_build_studio_local_texture_removed_status,
                                    entry.displayName,
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCameraDialog) {
        val activeMaxDim = host.session.localTextures.maxDimension
        CameraTextureCaptureDialog(
            maxDimension = activeMaxDim,
            onCaptured = { bitmap, suggestedName ->
                showCameraDialog = false
                statusNotice = null
                scope.launch {
                    val registered = withContext(Dispatchers.Default) {
                        runCatching {
                            LocalTextureBitmapHelper.registerBitmap(
                                registry = host.session.localTextures,
                                bitmap = bitmap,
                                displayName = suggestedName.substringBeforeLast('.'),
                                maxDimension = host.session.localTextures.maxDimension,
                            )
                        }.getOrNull()
                    }
                    if (!bitmap.isRecycled) bitmap.recycle()
                    if (registered != null) {
                        val (entry, evicted) = registered
                        host.evictLocalTextureIds(evicted)
                        onApplyLocalTexture(entry)
                        onDismiss()
                    } else {
                        statusError = ctx.getString(R.string.world_build_studio_local_texture_load_failed)
                    }
                }
            },
            onDismiss = { showCameraDialog = false },
            restoreFocusRequester = cameraCaptureFocusRequester,
        )
    }
}

@Composable
private fun LocalTextureEntryRow(
    entry: LocalTextureEntry,
    onApply: () -> Unit,
    onUpload: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val thumb by produceState<ImageBitmap?>(initialValue = null, key1 = entry.id) {
        value = withContext(Dispatchers.IO) {
            LocalTextureBitmapHelper.decodeThumbnail(entry.pngBytes)?.asImageBitmap()
        }
    }
    ThemedSurface(
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth().testTag("local_texture_entry_${entry.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val loadedThumb = thumb
                if (loadedThumb != null) {
                    Image(
                        bitmap = loadedThumb,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .testTag("local_texture_thumb_${entry.id}"),
                    )
                } else {
                    Box(modifier = Modifier.size(44.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "${entry.width}×${entry.height} · ${stringResource(R.string.world_build_studio_local_texture_badge)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedEntityActionButton(
                    actionLabel = stringResource(R.string.world_build_studio_local_texture_apply),
                    entityName = entry.displayName,
                    onClick = onApply,
                    style = EntityActionButtonStyle.OUTLINED,
                    modifier = Modifier.testTag("local_texture_apply_btn"),
                )
                ThemedEntityIconButton(
                    icon = Icons.Filled.CloudUpload,
                    actionLabel = stringResource(R.string.world_build_studio_local_texture_upload),
                    entityName = entry.displayName,
                    onClick = onUpload,
                    tint = cs.primary,
                    modifier = Modifier.testTag("local_texture_upload_btn"),
                )
                ThemedEntityIconButton(
                    icon = Icons.Filled.DeleteOutline,
                    actionLabel = stringResource(R.string.world_build_studio_local_texture_remove),
                    entityName = entry.displayName,
                    onClick = onRemove,
                    tint = cs.error,
                    modifier = Modifier.testTag("local_texture_remove_btn"),
                )
            }
        }
    }
}
