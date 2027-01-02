package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.InboundShareParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCircularProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Modifiable prim face target captured when an external image is dropped onto the 3D viewport. */
data class ExternalTexturePrimTarget(
    val localId: Long,
    val objectId: UUID?,
    val targetName: String,
    val faceIndex: Int,
)

/** Staged external image awaiting inline upload/apply confirmation over the 3D viewport. */
data class PendingExternalTextureDrop(
    val stagedFilePath: String,
    val displayName: String,
    val byteSize: Long,
    val primTarget: ExternalTexturePrimTarget? = null,
)

/** User-selectable upload destination in [ExternalTextureDropConfirmationSheet]. */
enum class ExternalTextureDropDestination {
    PRIM_FACE,
    INVENTORY_ONLY,
}

/**
 * Compact inline modal bottom sheet displayed over the 3D viewport after dropping an external
 * image from another Android app. Lets the resident preview the staged thumbnail, inspect the
 * upload fee, switch between applying to the picked prim face or uploading to Inventory only,
 * and confirm without leaving the world view.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExternalTextureDropConfirmationSheet(
    drop: PendingExternalTextureDrop,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onFeedback: (message: String, isError: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val hasUploadCap = isConnected && !caps["NewFileAgentInventory"].isNullOrBlank()

    var destination by remember(drop.stagedFilePath) {
        mutableStateOf(
            if (drop.primTarget != null) {
                ExternalTextureDropDestination.PRIM_FACE
            } else {
                ExternalTextureDropDestination.INVENTORY_ONLY
            },
        )
    }
    var thumbnailBitmap by remember(drop.stagedFilePath) { mutableStateOf<Bitmap?>(null) }
    var quote by remember(drop.stagedFilePath) { mutableStateOf<AssetUploadQuote?>(null) }
    var quoting by remember(drop.stagedFilePath) { mutableStateOf(false) }
    var uploading by remember(drop.stagedFilePath) { mutableStateOf(false) }
    var errorMessage by remember(drop.stagedFilePath) { mutableStateOf<String?>(null) }

    val cleanAssetName = remember(drop.displayName) {
        drop.displayName
            .substringBeforeLast('.')
            .trim()
            .ifBlank { "Dropped Texture" }
            .take(63)
    }

    DisposableEffect(drop.stagedFilePath) {
        onDispose {
            thumbnailBitmap?.recycle()
            thumbnailBitmap = null
        }
    }

    LaunchedEffect(drop.stagedFilePath) {
        thumbnailBitmap = withContext(Dispatchers.IO) {
            decodeBoundedThumbnail(File(drop.stagedFilePath), targetSizePx = 168)
        }
    }

    LaunchedEffect(drop.stagedFilePath, isConnected, hasUploadCap) {
        if (!isConnected || !hasUploadCap) {
            quote = null
            quoting = false
            return@LaunchedEffect
        }
        quoting = true
        try {
            quote = host.session.requestTextureUploadQuote(name = cleanAssetName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            quote = null
        } finally {
            quoting = false
        }
    }

    val feeDisplay = when {
        quoting -> stringResource(UiComponentsR.string.world_drop_sheet_quoting_fee)

        quote != null -> stringResource(
            UiComponentsR.string.world_drop_sheet_fee_suffix,
            AssetUploadLogic.formatLindenOrPlaceholder(quote?.uploadPrice),
        )

        else -> "—"
    }

    val sizeDisplay = remember(drop.byteSize) {
        AssetUploadLogic.formatByteSize(drop.byteSize.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }

    ExternalTextureDropConfirmationSheetContent(
        displayName = drop.displayName,
        sizeDisplay = sizeDisplay,
        feeDisplay = feeDisplay,
        thumbnailBitmap = thumbnailBitmap,
        primTarget = drop.primTarget,
        destination = destination,
        onDestinationChange = { next ->
            if (!uploading) {
                destination = next
                errorMessage = null
            }
        },
        uploading = uploading,
        uploadEnabled = hasUploadCap && !quoting && !uploading,
        errorMessage = errorMessage ?: if (!hasUploadCap) {
            stringResource(UiComponentsR.string.world_drop_sheet_upload_cap_unavailable)
        } else {
            null
        },
        onCancel = {
            if (!uploading) {
                onDismiss()
            }
        },
        onConfirm = {
            if (uploading || !hasUploadCap) return@ExternalTextureDropConfirmationSheetContent
            uploading = true
            errorMessage = null
            scope.launch {
                val stagedFile = File(drop.stagedFilePath)
                try {
                    val j2cBytes = withContext(Dispatchers.IO) {
                        encodeStagedFileToJ2c(
                            ctx = ctx,
                            stagedFile = stagedFile,
                            displayName = drop.displayName,
                            maxDimension = host.session.localTextures.maxDimension,
                        )
                    }
                    val uploaded = host.session.uploadTexture(
                        name = cleanAssetName,
                        imageBytes = j2cBytes,
                        quote = quote,
                    )
                    val target = drop.primTarget
                    val feedbackMessage = if (destination == ExternalTextureDropDestination.PRIM_FACE && target != null) {
                        val rlvaBlocked = host.rlvaEnabled.value && !host.session.canEditObjectByRlva(
                            localId = target.localId,
                            objectId = target.objectId,
                            rlvaEnabled = true,
                        )
                        val liveObj = host.session.scene.get(target.localId)
                        if (rlvaBlocked) {
                            ctx.getString(UiComponentsR.string.world_drop_sheet_uploaded_inventory_feedback, cleanAssetName)
                        } else if (liveObj == null) {
                            ctx.getString(UiComponentsR.string.world_drop_sheet_uploaded_inventory_feedback, cleanAssetName)
                        } else {
                            applyTextureAssetToPrimFace(
                                host = host,
                                liveObj = liveObj,
                                faceIndex = target.faceIndex,
                                textureAssetId = uploaded.assetId,
                            )
                            if (target.faceIndex >= 0) {
                                ctx.getString(
                                    UiComponentsR.string.world_drop_sheet_applied_face_feedback,
                                    target.targetName,
                                    target.faceIndex,
                                )
                            } else {
                                ctx.getString(
                                    UiComponentsR.string.world_drop_sheet_applied_feedback,
                                    target.targetName,
                                )
                            }
                        }
                    } else {
                        ctx.getString(UiComponentsR.string.world_drop_sheet_uploaded_inventory_feedback, cleanAssetName)
                    }
                    val _ = runCatching { stagedFile.delete() }
                    uploading = false
                    onDismiss()
                    onFeedback(feedbackMessage, false)
                } catch (ce: CancellationException) {
                    uploading = false
                    throw ce
                } catch (err: Exception) {
                    uploading = false
                    val fallbackRes = ViewerResourceBridge.stringResByName(
                        "commerce_upload_error_load_selected_asset",
                        "Could not upload texture.",
                    )
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: ctx.getString(fallbackRes)
                    errorMessage = msg
                    onFeedback(msg, true)
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExternalTextureDropConfirmationSheetContent(
    displayName: String,
    sizeDisplay: String,
    feeDisplay: String,
    thumbnailBitmap: Bitmap?,
    primTarget: ExternalTexturePrimTarget?,
    destination: ExternalTextureDropDestination,
    onDestinationChange: (ExternalTextureDropDestination) -> Unit,
    uploading: Boolean,
    uploadEnabled: Boolean,
    errorMessage: String?,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val applyingToPrim = destination == ExternalTextureDropDestination.PRIM_FACE && primTarget != null
    val titleText = stringResource(
        if (applyingToPrim) {
            UiComponentsR.string.world_drop_sheet_title_upload_apply
        } else {
            UiComponentsR.string.world_drop_sheet_title_upload
        },
    )
    val subtitleText = "$displayName · $sizeDisplay · $feeDisplay"
    val confirmLabel = when {
        uploading -> stringResource(UiComponentsR.string.world_drop_sheet_uploading)
        applyingToPrim -> stringResource(UiComponentsR.string.world_drop_sheet_upload_apply)
        else -> stringResource(UiComponentsR.string.world_drop_sheet_upload)
    }

    ThemedBottomSheet(
        onDismissRequest = onCancel,
        title = titleText,
        subtitle = subtitleText,
        titleTestTag = "external_texture_drop_sheet_title",
        subtitleTestTag = "external_texture_drop_sheet_subtitle",
        onClose = null,
        canDismiss = !uploading,
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        leadingHeaderContent = {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(look.cardShape)
                    .background(cs.surfaceContainerLow)
                    .testTag("external_texture_drop_thumbnail"),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnailBitmap != null && !thumbnailBitmap.isRecycled) {
                    Image(
                        bitmap = thumbnailBitmap.asImageBitmap(),
                        contentDescription = displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Texture,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        },
        footer = {
            AdaptiveCompactActionRow(
                spacing = densityTokens.listSpacing,
                primaryAction = { btnModifier ->
                    ThemedButton(
                        onClick = onCancel,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = !uploading,
                        shape = look.chipShape,
                        modifier = btnModifier.testTag("external_texture_drop_cancel"),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.world_drop_sheet_cancel),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                secondaryAction = { btnModifier ->
                    ThemedButton(
                        onClick = onConfirm,
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = uploadEnabled,
                        shape = look.chipShape,
                        modifier = btnModifier.testTag("external_texture_drop_confirm"),
                    ) {
                        if (uploading) {
                            ThemedCircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = cs.onPrimary,
                            )
                            Spacer(modifier = Modifier.width(densityTokens.listSpacing))
                        }
                        Text(
                            text = confirmLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
            )
        },
        modifier = Modifier.testTag("external_texture_drop_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            if (primTarget != null) {
                val primLabel = if (primTarget.faceIndex >= 0) {
                    stringResource(UiComponentsR.string.world_drop_sheet_apply_face, primTarget.faceIndex)
                } else {
                    stringResource(UiComponentsR.string.world_drop_sheet_apply_all_faces)
                }
                val inventoryLabel = stringResource(UiComponentsR.string.world_drop_sheet_inventory_only)
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.chipShape,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("external_texture_drop_destination_toggle"),
                ) {
                    val primSelected = destination == ExternalTextureDropDestination.PRIM_FACE
                    val invSelected = destination == ExternalTextureDropDestination.INVENTORY_ONLY
                    AdaptiveCompactActionRow(
                        modifier = Modifier
                            .padding(densityTokens.listSpacing)
                            .selectableGroup(),
                        spacing = densityTokens.listSpacing,
                        primaryAction = { btnModifier ->
                            ThemedButton(
                                onClick = { onDestinationChange(ExternalTextureDropDestination.PRIM_FACE) },
                                variant = if (primSelected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TEXT,
                                enabled = !uploading,
                                selected = primSelected,
                                semanticsRole = Role.RadioButton,
                                shape = look.chipShape,
                                modifier = btnModifier.testTag("external_texture_drop_dest_prim"),
                            ) {
                                Text(
                                    text = primLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (primSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        },
                        secondaryAction = { btnModifier ->
                            ThemedButton(
                                onClick = { onDestinationChange(ExternalTextureDropDestination.INVENTORY_ONLY) },
                                variant = if (invSelected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TEXT,
                                enabled = !uploading,
                                selected = invSelected,
                                semanticsRole = Role.RadioButton,
                                shape = look.chipShape,
                                modifier = btnModifier.testTag("external_texture_drop_dest_inventory"),
                            ) {
                                Text(
                                    text = inventoryLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (invSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        },
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.testTag("external_texture_drop_error"),
                )
            }
        }
    }
}

internal fun applyTextureAssetToPrimFace(
    host: ViewerHost,
    liveObj: SimObject,
    faceIndex: Int,
    textureAssetId: UUID,
) {
    val te = liveObj.textures ?: TextureEntry(
        FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        ),
        emptyMap(),
    )
    val baseFace = if (faceIndex >= 0) {
        te.face(faceIndex)
    } else {
        te.default
    }
    val updatedFace = baseFace.copy(textureId = textureAssetId)
    val updatedTe = if (faceIndex >= 0) {
        te.withFace(faceIndex, updatedFace)
    } else {
        te.copyWithDefault(updatedFace, clearExplicit = true)
    }
    host.session.updateObjectTextureEntry(liveObj.localId, updatedTe)
}

private fun decodeBoundedThumbnail(file: File, targetSizePx: Int): Bitmap? {
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetSizePx && bounds.outHeight / (sample * 2) >= targetSizePx) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeFile(file.absolutePath, decodeOpts) }.getOrNull()
}

private fun encodeStagedFileToJ2c(
    ctx: Context,
    stagedFile: File,
    displayName: String,
    maxDimension: Int,
): ByteArray {
    val uri = Uri.fromFile(stagedFile)
    val headerBytes = stagedFile.inputStream().use { stream ->
        AssetUploadLogic.readHeaderBytes(stream, maxHeaderBytes = 16)
    }
    val (inspection, preview) = decodePickedImage(
        ctx = ctx,
        uri = uri,
        fileName = displayName,
        headerBytes = headerBytes,
        reportedSize = stagedFile.length(),
        maxBytes = InboundShareParser.MAX_SHARED_IMAGE_BYTES,
        options = J2kEncodeOptions(maxDimension = maxDimension),
    )
    preview?.recycle()
    return inspection.encodedJ2cBytes
        ?: throw IllegalStateException("Encoded texture bytes unavailable for $displayName")
}
