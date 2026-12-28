package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.TranscodedAudioResult
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal sealed class PickedUriIngestion {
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

@Composable
internal fun UploadCategorySelectorSection(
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
            ThemedChip(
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
internal fun UploadStudioFolderAndMetadataFields(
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
            ThemedChip(
                label = stringResource(R.string.upload_folder_current),
                selected = useCurrentFolder,
                role = Role.RadioButton,
                onClick = {
                    onUseCurrentFolderChange(true)
                    invalidateQuote()
                },
                modifier = Modifier.testTag("upload_folder_current"),
            )
            ThemedChip(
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
internal fun UploadGridCapabilityPill(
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
                imageVector = if (hasUploadCap) LinkpointIcons.Status.CheckCircle else LinkpointIcons.Status.CloudOffline,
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
internal fun AssetUploadFilePickerControls(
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
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = onPickPhoto,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_pick_photo_btn"),
                    ) {
                        Icon(LinkpointIcons.Media.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.commerce_mesh_upload_photo_picker))
                    }
                    ThemedButton(
                        onClick = onCaptureCamera,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_capture_camera_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(18.dp))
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
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.upload_record_mic),
                        onClick = onRecordMic,
                        icon = LinkpointIcons.Media.VoiceMic,
                        testTag = "upload_record_mic_btn",
                    ),
                    AdaptiveCardButtonAction(
                        label = if (fileName.isBlank()) {
                            stringResource(R.string.upload_choose_file, kind.shortLabelLocalized())
                        } else {
                            stringResource(R.string.upload_selected_file, fileName)
                        },
                        onClick = onPickDocument,
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.Inventory.FolderOpen,
                        testTag = "upload_pick_file_btn",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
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
internal fun UploadStudioNextOwnerPermissionsRow(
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
        ThemedChip(
            label = stringResource(R.string.upload_perm_modify),
            checked = permModify,
            onClick = onToggleModify,
            modifier = Modifier.testTag("upload_perm_modify"),
        )
        ThemedChip(
            label = stringResource(R.string.upload_perm_copy),
            checked = permCopy,
            onClick = onToggleCopy,
            modifier = Modifier.testTag("upload_perm_copy"),
        )
        ThemedChip(
            label = stringResource(R.string.upload_perm_transfer),
            checked = permTransfer,
            onClick = onToggleTransfer,
            modifier = Modifier.testTag("upload_perm_transfer"),
        )
    }
}

@Composable
internal fun UploadStudioHeaderBalancePill(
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
internal fun LocalTexturePromotionBanner(localName: String) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = MaterialTheme.shapes.small,
        containerColor = cs.themedSubtleContainerTint(ContainerTone.TERTIARY),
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
internal fun UploadStudioSharedSourceBanner(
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
        containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f),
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
internal fun UploadStudioStatusAndReceiptsSection(
    kind: UploadAssetKind,
    quoteState: UploadQuoteState,
    uploading: Boolean,
    statusNotice: String?,
    uploadError: String?,
    receipts: List<UploadedAssetReceipt>,
    onCopyUuid: (UUID) -> Unit,
) {
    statusNotice?.let { notice ->
        ThemedInlineStatusBanner(
            message = notice,
            tone = StatusBadgeTone.PRIMARY,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("upload_status_notice"),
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
        ThemedInlineStatusBanner(
            message = err,
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = if (announceUploadError) {
                LiveRegionMode.Polite
            } else {
                LiveRegionMode.Off
            },
            modifier = Modifier.testTag("upload_error_text"),
        )
    }

    UploadReceiptsCard(
        receipts = receipts,
        onCopyUuid = onCopyUuid,
    )
}

private fun iconForKind(kind: UploadAssetKind): ImageVector = when (kind) {
    UploadAssetKind.MESH -> LinkpointIcons.World.Object3d
    UploadAssetKind.IMAGE -> LinkpointIcons.Inventory.Texture
    UploadAssetKind.ANIMATION -> LinkpointIcons.Avatar.Animation
    UploadAssetKind.SOUND -> Icons.Filled.AudioFile
    UploadAssetKind.MATERIAL -> LinkpointIcons.System.EffectsSparkle
    UploadAssetKind.TEXT -> LinkpointIcons.Inventory.Notecard
}

internal fun mimeFilterForKind(kind: UploadAssetKind): Array<String> = when (kind) {
    UploadAssetKind.MESH -> arrayOf("model/*", "application/xml", "text/xml", "application/octet-stream", "*/*")
    UploadAssetKind.IMAGE -> arrayOf("image/*", "*/*")
    UploadAssetKind.ANIMATION -> arrayOf("application/octet-stream", "text/plain", "*/*")
    UploadAssetKind.SOUND -> arrayOf("audio/*", "*/*")
    UploadAssetKind.MATERIAL -> arrayOf("model/gltf+json", "application/json", "*/*")
    UploadAssetKind.TEXT -> arrayOf("text/plain", "text/*", "*/*")
}
