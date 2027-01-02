package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.net.WebProfileSnapshotClient
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun SnapshotPreviewInventorySection(
    host: ViewerHost,
    rawBitmap: Bitmap?,
    photoAlbumName: String,
    uploadState: SnapshotUploadState,
    onUploadStateChange: (SnapshotUploadState) -> Unit,
    hasUploadCap: Boolean,
    hasValidBitmap: Boolean,
    isConnected: Boolean,
    retaking: Boolean,
    isBusySubmitting: Boolean,
    sharingSnapshot: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    snapshotName: String,
    snapshotDescription: String,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    deviceTier: app.linkpoint.core.DeviceTier,
    snapshotMetadata: SnapshotMetadata,
    quoteProviderOverride: (suspend (String, String) -> AssetUploadQuote)?,
    onStartUploadJob: (Job) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    performHaptic: (HapticEffect) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    SnapshotPreviewFeeAndStatusSection(
        photoAlbumName = photoAlbumName,
        uploadState = uploadState,
        hasUploadCap = hasUploadCap,
        isConnected = isConnected,
        inlineStatus = inlineStatus,
        inlineStatusIsError = inlineStatusIsError,
    )

    val uploadButtonText = when (uploadState) {
        SnapshotUploadState.EncodingAndQuoting -> stringResource(FeatureSocialR.string.snapshot_preview_quoting)

        SnapshotUploadState.Uploading -> stringResource(FeatureSocialR.string.phototools_action_uploading)

        is SnapshotUploadState.Quoted -> if (uploadState.quote.uploadPrice > 0) {
            stringResource(R.string.snapshot_preview_confirm_upload_fee, uploadState.quote.uploadPrice)
        } else {
            stringResource(R.string.snapshot_preview_confirm_upload_free)
        }

        else -> stringResource(R.string.snapshot_preview_upload_sl)
    }
    val uploadButtonEnabled = hasUploadCap &&
        hasValidBitmap &&
        !retaking &&
        !isBusySubmitting &&
        !sharingSnapshot

    ThemedButton(
        onClick = {
            val bmp = rawBitmap ?: return@ThemedButton
            if (bmp.isRecycled || !hasUploadCap || isBusySubmitting) return@ThemedButton
            val unknownError = ctx.getString(FeatureSocialR.string.phototools_error_unknown)
            when (uploadState) {
                is SnapshotUploadState.Quoted -> {
                    onUploadStateChange(SnapshotUploadState.Uploading)
                    onInlineStatus(null, false)
                    onStartUploadJob(
                        scope.launch {
                            val next = confirmSnapshotUpload(
                                quoted = uploadState,
                                confirmUpload = { q, bytes -> host.session.confirmAssetUpload(q, bytes) },
                                unknownError = unknownError,
                                mapError = { err ->
                                    err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = FeatureSocialR.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                },
                            )
                            onUploadStateChange(next)
                            when (next) {
                                is SnapshotUploadState.Uploaded -> {
                                    val shortId = next.result.assetId.toString().take(8)
                                    val msg = ctx.getString(
                                        R.string.snapshot_preview_uploaded_banner,
                                        photoAlbumName,
                                        shortId,
                                    )
                                    performHaptic(HapticEffect.CONFIRM)
                                    onInlineStatus(msg, false)
                                    onStatusMessage(msg)
                                }

                                is SnapshotUploadState.Failed -> {
                                    val msg = ctx.getString(
                                        R.string.phototools_status_upload_failed,
                                        next.message,
                                    )
                                    performHaptic(HapticEffect.REJECT)
                                    onInlineStatus(msg, true)
                                    onStatusMessage(msg)
                                }

                                else -> Unit
                            }
                        },
                    )
                }

                else -> {
                    onUploadStateChange(SnapshotUploadState.EncodingAndQuoting)
                    onInlineStatus(null, false)
                    onStartUploadJob(
                        scope.launch {
                            val next = requestSnapshotQuoteAndEncode(
                                name = snapshotName,
                                description = snapshotDescription,
                                encodeJ2k = {
                                    val uploadSource = if (showPostcardBadge && !is360Panorama) {
                                        val framed = SnapshotCapture.frameBitmap(
                                            source = bmp,
                                            resolution = effectiveResolution,
                                            framingMode = framingMode,
                                            deviceTier = deviceTier,
                                            customSize = effectiveCustomSize,
                                        )
                                        val badged = SnapshotCapture.applyPostcardBadge(framed, snapshotMetadata)
                                        if (badged !== framed && framed !== bmp && !framed.isRecycled) {
                                            framed.recycle()
                                        }
                                        badged
                                    } else {
                                        bmp
                                    }
                                    try {
                                        SnapshotCapture.encodeBitmapToJ2c(
                                            bitmap = uploadSource,
                                            resolution = if (uploadSource !== bmp) SnapshotResolution.NATIVE else effectiveResolution,
                                            framingMode = framingMode,
                                            deviceTier = deviceTier,
                                            customSize = if (uploadSource !== bmp) null else effectiveCustomSize,
                                        )
                                    } finally {
                                        if (uploadSource !== bmp && !uploadSource.isRecycled) {
                                            uploadSource.recycle()
                                        }
                                    }
                                },
                                requestQuote = { cleanName, cleanDesc ->
                                    if (quoteProviderOverride != null) {
                                        quoteProviderOverride(cleanName, cleanDesc)
                                    } else {
                                        host.session.requestSnapshotUploadQuote(
                                            name = cleanName,
                                            description = cleanDesc,
                                        )
                                    }
                                },
                                unknownError = unknownError,
                                mapError = { err ->
                                    err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = FeatureSocialR.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                },
                            )
                            onUploadStateChange(next)
                            if (next is SnapshotUploadState.Failed) {
                                val msg = ctx.getString(
                                    R.string.phototools_status_upload_failed,
                                    next.message,
                                )
                                performHaptic(HapticEffect.REJECT)
                                onInlineStatus(msg, true)
                                onStatusMessage(msg)
                            }
                        },
                    )
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("snapshot_preview_upload_action"),
        variant = ThemedButtonVariant.PRIMARY,
        enabled = uploadButtonEnabled,
    ) {
        Text(text = uploadButtonText)
    }
}

@Composable
internal fun SnapshotPreviewDestinationRow(
    selectedDestination: SnapshotDestination,
    enabled: Boolean,
    onSelectDestination: (SnapshotDestination) -> Unit,
) {
    val destinationGroupLabel = stringResource(R.string.snapshot_preview_destination_group_label)
    FocusableHorizontalStrip(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = destinationGroupLabel }
            .testTag("snapshot_preview_destination_row"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnapshotDestination.entries.forEach { dest ->
            val labelRes = when (dest) {
                SnapshotDestination.PROFILE_FEED -> R.string.snapshot_preview_dest_profile_feed
                SnapshotDestination.POSTCARD -> R.string.snapshot_preview_dest_postcard
                SnapshotDestination.FLICKR -> R.string.snapshot_preview_dest_flickr
                SnapshotDestination.INVENTORY -> R.string.snapshot_preview_dest_inventory
                SnapshotDestination.DEVICE -> R.string.snapshot_preview_dest_device
            }
            ThemedChip(
                onClick = { onSelectDestination(dest) },
                label = { Text(stringResource(labelRes)) },
                modifier = Modifier
                    .stripFocusableItem()
                    .testTag("snapshot_preview_dest_${dest.name.lowercase()}"),
                selected = selectedDestination == dest,
                enabled = enabled,
            )
        }
    }
}

@Composable
internal fun SnapshotPreviewDeviceSection(
    hasValidBitmap: Boolean,
    retaking: Boolean,
    savingToDevice: Boolean,
    sharingSnapshot: Boolean,
    isBusySubmitting: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                R.string.snapshot_preview_destination,
                stringResource(R.string.snapshot_preview_dest_device_name),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.snapshot_preview_fee_free),
            style = MaterialTheme.typography.labelLarge,
            color = cs.secondary,
            modifier = Modifier.testTag("snapshot_preview_fee"),
        )
    }

    if (savingToDevice || sharingSnapshot) {
        LinkpointLoadingState(
            layout = LinkpointLoadingLayout.Inline,
            label = stringResource(
                if (savingToDevice) FeatureWorldToolsR.string.phototools_action_saving else R.string.snapshot_preview_sharing,
            ),
            modifier = Modifier.testTag("snapshot_preview_loading"),
        )
    }

    SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

    val actionSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    ThemedFlowActionRow(
        horizontalSpacing = actionSpacing,
        verticalSpacing = actionSpacing,
        modifier = Modifier.testTag("snapshot_preview_device_actions"),
    ) {
        ThemedButton(
            onClick = onSaveToDevice,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_save_device"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = hasValidBitmap && !retaking && !savingToDevice && !sharingSnapshot && !isBusySubmitting,
        ) {
            Text(
                text = stringResource(
                    if (savingToDevice) FeatureWorldToolsR.string.phototools_action_saving else R.string.snapshot_preview_save_device,
                ),
            )
        }
        ThemedButton(
            onClick = onShare,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_share"),
            variant = ThemedButtonVariant.TONAL,
            enabled = hasValidBitmap && !retaking && !sharingSnapshot && !savingToDevice && !isBusySubmitting,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Share,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(
                    if (sharingSnapshot) R.string.snapshot_preview_sharing else R.string.snapshot_preview_share,
                ),
            )
        }
    }
}

@Composable
internal fun SnapshotPreviewProfileFeedSection(
    host: ViewerHost,
    caption: String,
    onCaptionChange: (String) -> Unit,
    includeLocation: Boolean,
    onIncludeLocationChange: (Boolean) -> Unit,
    locationRestrictedByRlva: Boolean = false,
    hasProfileFeedSupport: Boolean,
    isConnected: Boolean,
    posting: Boolean,
    enabled: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onPost: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_profile_feed_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = caption,
            onValueChange = onCaptionChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_profile_caption"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_profile_caption_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_profile_caption_placeholder)) },
            supportingText = { Text("${caption.length}/${WebProfileSnapshotClient.MAX_PROFILE_CAPTION_LENGTH}") },
            minLines = 2,
            maxLines = 4,
        )

        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_include_location_label),
            checked = includeLocation && !locationRestrictedByRlva,
            onCheckedChange = onIncludeLocationChange,
            modifier = Modifier.testTag("snapshot_preview_profile_include_location"),
            summary = stringResource(
                if (locationRestrictedByRlva) {
                    UiComponentsR.string.core_notice_rlva_location_restricted
                } else {
                    R.string.snapshot_preview_profile_include_location_summary
                },
            ),
            enabled = enabled && !locationRestrictedByRlva,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.snapshot_preview_destination,
                    stringResource(R.string.snapshot_preview_dest_profile_feed_name),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.snapshot_preview_fee_free),
                style = MaterialTheme.typography.labelLarge,
                color = cs.secondary,
                modifier = Modifier.testTag("snapshot_preview_fee"),
            )
        }

        if (!hasProfileFeedSupport) {
            Text(
                text = stringResource(
                    if (!isConnected) {
                        R.string.snapshot_preview_profile_unavailable_disconnected
                    } else {
                        R.string.snapshot_preview_profile_unavailable_grid
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("snapshot_preview_profile_unavailable"),
            )
        }

        if (posting) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_profile_posting),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

        ThemedButton(
            onClick = onPost,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_post_profile"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = enabled && hasProfileFeedSupport && !posting,
        ) {
            Text(
                text = stringResource(
                    if (posting) R.string.snapshot_preview_profile_posting else R.string.snapshot_preview_profile_post_action,
                ),
            )
        }
    }
}

@Composable
internal fun SnapshotPreviewPostcardSection(
    host: ViewerHost,
    recipientEmail: String,
    onRecipientEmailChange: (String) -> Unit,
    recipientEmailInvalid: Boolean,
    senderName: String,
    onSenderNameChange: (String) -> Unit,
    subject: String,
    onSubjectChange: (String) -> Unit,
    message: String,
    onMessageChange: (String) -> Unit,
    hasSendPostcardCap: Boolean,
    locationRestrictedByRlva: Boolean = false,
    isConnected: Boolean,
    sending: Boolean,
    enabled: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onSend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_postcard_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = recipientEmail,
            onValueChange = onRecipientEmailChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_to"),
            enabled = enabled,
            isError = recipientEmailInvalid,
            errorMessage = if (recipientEmailInvalid) {
                stringResource(R.string.snapshot_preview_postcard_to_invalid)
            } else {
                null
            },
            label = { Text(stringResource(R.string.snapshot_preview_postcard_to_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_to_placeholder)) },
            supportingText = if (recipientEmailInvalid) {
                { Text(stringResource(R.string.snapshot_preview_postcard_to_invalid)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true,
        )

        ThemedTextField(
            value = senderName,
            onValueChange = onSenderNameChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_sender"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_sender_label)) },
            singleLine = true,
        )

        ThemedTextField(
            value = subject,
            onValueChange = onSubjectChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_subject"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_subject_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_subject_placeholder)) },
            singleLine = true,
        )

        ThemedTextField(
            value = message,
            onValueChange = onMessageChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_message"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_message_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_message_placeholder)) },
            minLines = 2,
            maxLines = 4,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.snapshot_preview_destination,
                    stringResource(R.string.snapshot_preview_dest_postcard_name),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.snapshot_preview_fee_free),
                style = MaterialTheme.typography.labelLarge,
                color = cs.secondary,
                modifier = Modifier.testTag("snapshot_preview_fee"),
            )
        }

        if (locationRestrictedByRlva) {
            Text(
                text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
                style = MaterialTheme.typography.labelMedium,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("snapshot_preview_postcard_rlva_restricted"),
            )
        }

        if (!hasSendPostcardCap) {
            Text(
                text = stringResource(
                    if (!isConnected) {
                        R.string.snapshot_preview_postcard_unavailable_disconnected
                    } else {
                        R.string.snapshot_preview_postcard_unavailable_region
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("snapshot_preview_postcard_unavailable"),
            )
        }

        if (sending) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_postcard_sending),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

        ThemedButton(
            onClick = onSend,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_send_postcard"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = enabled && hasSendPostcardCap && !locationRestrictedByRlva && !sending,
        ) {
            Text(
                text = stringResource(
                    if (sending) R.string.snapshot_preview_postcard_sending else R.string.snapshot_preview_postcard_send_action,
                ),
            )
        }
    }
}

@Composable
internal fun SnapshotPreviewOptionsSection(
    showHudInSnapshot: Boolean,
    onShowHudInSnapshotChange: (Boolean) -> Unit,
    showUiInSnapshot: Boolean,
    onShowUiInSnapshotChange: (Boolean) -> Unit,
    freezeFrameEnabled: Boolean,
    onFreezeFrameEnabledChange: (Boolean) -> Unit,
    is360Panorama: Boolean,
    showPostcardBadge: Boolean,
    onShowPostcardBadgeChange: (Boolean) -> Unit,
    includeLocationMetadata: Boolean,
    onIncludeLocationMetadataChange: (Boolean) -> Unit,
    locationRestrictedByRlva: Boolean = false,
    includePhotographerAttribution: Boolean,
    onIncludePhotographerAttributionChange: (Boolean) -> Unit,
    retaking: Boolean,
    isUploadingOrQuoting: Boolean,
    savingToDevice: Boolean,
    sharingSnapshot: Boolean,
) {
    ThemedSectionTitle(title = stringResource(R.string.snapshot_preview_capture_layers_title))
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_show_hud_label),
        checked = showHudInSnapshot,
        onCheckedChange = onShowHudInSnapshotChange,
        modifier = Modifier.testTag("snapshot_preview_show_hud_toggle"),
        summary = stringResource(R.string.snapshot_preview_show_hud_summary),
        enabled = !retaking && !isUploadingOrQuoting,
    )
    val showUiSummaryRes = if (is360Panorama) R.string.snapshot_preview_show_ui_360_summary else R.string.snapshot_preview_show_ui_summary
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_show_ui_label),
        checked = !is360Panorama && showUiInSnapshot,
        onCheckedChange = onShowUiInSnapshotChange,
        modifier = Modifier.testTag("snapshot_preview_show_ui_toggle"),
        summary = stringResource(showUiSummaryRes),
        enabled = !is360Panorama && !retaking && !isUploadingOrQuoting,
    )
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_freeze_frame_label),
        checked = freezeFrameEnabled,
        onCheckedChange = onFreezeFrameEnabledChange,
        modifier = Modifier.testTag("snapshot_preview_freeze_frame_toggle"),
        summary = stringResource(R.string.snapshot_preview_freeze_frame_summary),
        enabled = !retaking && !isUploadingOrQuoting,
    )

    // Postcard attribution footer toggle (2D snapshots)
    if (!is360Panorama) {
        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_postcard_label),
            checked = showPostcardBadge,
            onCheckedChange = onShowPostcardBadgeChange,
            modifier = Modifier.testTag("snapshot_preview_postcard_toggle"),
            summary = stringResource(R.string.snapshot_preview_postcard_summary),
            enabled = !retaking && !isUploadingOrQuoting && !savingToDevice && !sharingSnapshot,
        )
    }

    // Privacy toggle: include region, parcel, and SLURL in metadata & share caption
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_location_label),
        checked = includeLocationMetadata && !locationRestrictedByRlva,
        onCheckedChange = onIncludeLocationMetadataChange,
        modifier = Modifier.testTag("snapshot_preview_include_location_toggle"),
        summary = stringResource(
            if (locationRestrictedByRlva) {
                UiComponentsR.string.core_notice_rlva_location_restricted
            } else {
                R.string.snapshot_preview_include_location_summary
            },
        ),
        enabled = !retaking && !savingToDevice && !sharingSnapshot && !locationRestrictedByRlva,
    )

    // Opt-in photographer name attribution
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_photographer_label),
        checked = includePhotographerAttribution,
        onCheckedChange = onIncludePhotographerAttributionChange,
        modifier = Modifier.testTag("snapshot_preview_include_photographer_toggle"),
        summary = stringResource(R.string.snapshot_preview_include_photographer_summary),
        enabled = !retaking && !savingToDevice && !sharingSnapshot,
    )
}

@Composable
internal fun SnapshotPreviewResolutionAndFormatSection(
    host: ViewerHost,
    deviceTier: app.linkpoint.core.DeviceTier,
    allowedResolutions: List<SnapshotResolution>,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    is360Panorama: Boolean,
    isUploadingOrQuoting: Boolean,
    allowedFormats: List<SnapshotFormat>,
    effectiveFormat: SnapshotFormat,
    savingToDevice: Boolean,
    transparentCutoutActive: Boolean,
    stickerWebpActive: Boolean,
    onSelectResolution: (SnapshotResolution) -> Unit,
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit,
    onSelectFormat: (SnapshotFormat) -> Unit,
) {
    val resolutionGroupLabel = stringResource(R.string.snapshot_preview_resolution_group_label)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        ThemedSectionTitle(
            title = resolutionGroupLabel,
            modifier = Modifier.testTag("snapshot_preview_resolution_heading"),
        )
        ThemedFlowActionRow(
            modifier = Modifier
                .selectableGroup()
                .semantics { contentDescription = resolutionGroupLabel }
                .testTag("snapshot_preview_resolution_group"),
            horizontalSpacing = 6.dp,
        ) {
            allowedResolutions.forEach { res ->
                ThemedChip(
                    onClick = {
                        if (effectiveResolution != res) {
                            onSelectResolution(res)
                        }
                    },
                    label = { Text(stringResource(res.labelRes)) },
                    modifier = Modifier.testTag("snapshot_preview_res_${res.name.lowercase()}"),
                    selected = effectiveResolution == res,
                    enabled = !isUploadingOrQuoting && !stickerWebpActive,
                )
            }
        }
        if (effectiveResolution == SnapshotResolution.CUSTOM && !is360Panorama) {
            CustomSnapshotDimensionsRow(
                customSize = effectiveCustomSize,
                deviceTier = deviceTier,
                enabled = !isUploadingOrQuoting && !stickerWebpActive,
                onCustomSizeChange = onCustomSnapshotSizeChange,
                testTagPrefix = "snapshot_preview",
                host = host,
            )
        }
        SnapshotPreviewFormatChips(
            allowedFormats = allowedFormats,
            effectiveFormat = effectiveFormat,
            savingToDevice = savingToDevice,
            transparentCutoutActive = transparentCutoutActive,
            stickerWebpActive = stickerWebpActive,
            onSelectFormat = onSelectFormat,
        )
    }
}

@Composable
internal fun SnapshotPreviewMetadataFieldsSection(
    host: ViewerHost,
    snapshotName: String,
    snapshotDescription: String,
    enabled: Boolean,
    onSnapshotNameChange: (String) -> Unit,
    onSnapshotDescriptionChange: (String) -> Unit,
) {
    ThemedTextField(
        value = snapshotName,
        onValueChange = onSnapshotNameChange,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_name"),
        enabled = enabled,
        label = { Text(stringResource(R.string.snapshot_preview_name_label)) },
        supportingText = { Text("${snapshotName.length}/$SNAPSHOT_MAX_NAME_LENGTH") },
        singleLine = true,
    )

    ThemedTextField(
        value = snapshotDescription,
        onValueChange = onSnapshotDescriptionChange,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_description"),
        enabled = enabled,
        label = { Text(stringResource(R.string.snapshot_preview_description_label)) },
        supportingText = { Text("${snapshotDescription.length}/$SNAPSHOT_MAX_DESCRIPTION_LENGTH") },
        singleLine = true,
    )
}

@Composable
private fun SnapshotPreviewFormatChips(
    allowedFormats: List<SnapshotFormat>,
    effectiveFormat: SnapshotFormat,
    savingToDevice: Boolean,
    transparentCutoutActive: Boolean = false,
    stickerWebpActive: Boolean = false,
    onSelectFormat: (SnapshotFormat) -> Unit,
) {
    val formatGroupLabel = stringResource(R.string.snapshot_preview_format_group_label)
    ThemedSectionTitle(
        title = formatGroupLabel,
        modifier = Modifier.testTag("snapshot_preview_format_heading"),
    )
    ThemedFlowActionRow(
        modifier = Modifier
            .selectableGroup()
            .semantics { contentDescription = formatGroupLabel }
            .testTag("snapshot_preview_format_group"),
        horizontalSpacing = 6.dp,
    ) {
        allowedFormats.forEach { fmt ->
            val compatibleWithCutout = !transparentCutoutActive || fmt == SnapshotFormat.PNG
            ThemedChip(
                onClick = { onSelectFormat(fmt) },
                label = { Text(stringResource(fmt.labelRes)) },
                modifier = Modifier.testTag("snapshot_preview_fmt_${fmt.name.lowercase()}"),
                selected = !stickerWebpActive && effectiveFormat == fmt,
                enabled = !savingToDevice && compatibleWithCutout && !stickerWebpActive,
            )
        }
    }
}

@Composable
internal fun SnapshotPreviewCutoutSection(
    transparentCutoutEnabled: Boolean,
    onTransparentCutoutEnabledChange: (Boolean) -> Unit,
    exportStickerWebp: Boolean,
    onExportStickerWebpChange: (Boolean) -> Unit,
    tolerance: Float,
    onToleranceChange: (Float) -> Unit,
    enabled: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_cutout_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_cutout_label),
            checked = transparentCutoutEnabled,
            onCheckedChange = onTransparentCutoutEnabledChange,
            modifier = Modifier.testTag("snapshot_preview_cutout_toggle"),
            summary = stringResource(R.string.snapshot_preview_cutout_summary),
            enabled = enabled,
        )
        if (transparentCutoutEnabled) {
            ThemedSwitchRow(
                title = stringResource(R.string.snapshot_preview_sticker_webp_label),
                checked = exportStickerWebp,
                onCheckedChange = onExportStickerWebpChange,
                modifier = Modifier.testTag("snapshot_preview_sticker_webp_toggle"),
                summary = stringResource(R.string.snapshot_preview_sticker_webp_summary),
                enabled = enabled,
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.snapshot_preview_cutout_tolerance_label),
                value = tolerance,
                onValueChange = onToleranceChange,
                valueRange = SnapshotCapture.MIN_CHROMA_KEY_TOLERANCE..SnapshotCapture.MAX_CHROMA_KEY_TOLERANCE,
                enabled = enabled,
                summary = stringResource(R.string.snapshot_preview_cutout_tolerance_summary),
                defaultValue = SnapshotCapture.DEFAULT_CHROMA_KEY_TOLERANCE,
                sliderModifier = Modifier.testTag("snapshot_preview_cutout_tolerance_slider"),
            )
        }
    }
}

@Composable
private fun SnapshotPreviewFeeAndStatusSection(
    photoAlbumName: String,
    uploadState: SnapshotUploadState,
    hasUploadCap: Boolean,
    isConnected: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.snapshot_preview_destination, photoAlbumName),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val feeText = when (uploadState) {
            is SnapshotUploadState.Quoted -> if (uploadState.quote.uploadPrice > 0) {
                stringResource(R.string.snapshot_preview_fee_quoted, uploadState.quote.uploadPrice)
            } else {
                stringResource(R.string.snapshot_preview_fee_free)
            }

            is SnapshotUploadState.Uploaded -> stringResource(
                R.string.snapshot_preview_fee_paid,
                uploadState.result.uploadPrice,
            )

            else -> stringResource(R.string.snapshot_preview_fee_pending)
        }
        Text(
            text = feeText,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = cs.secondary,
            modifier = Modifier
                .linkpointPoliteStatus(mergeDescendants = true)
                .testTag("snapshot_preview_fee"),
        )
    }

    if (!hasUploadCap) {
        Text(
            text = stringResource(
                if (!isConnected) {
                    R.string.snapshot_preview_unavailable_disconnected
                } else {
                    R.string.snapshot_preview_unavailable_region
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = cs.error,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus(mergeDescendants = true)
                .testTag("snapshot_preview_upload_unavailable"),
        )
    }

    when (uploadState) {
        SnapshotUploadState.EncodingAndQuoting -> {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_encoding_quote),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotUploadState.Uploading -> {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_uploading),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        else -> Unit
    }
    if (!inlineStatus.isNullOrBlank()) {
        // Mirror c1190 (Apple s2130 parity): snapshot upload-success
        // status -> ThemedInline NEUTRAL polite (explicitly not
        // positive/primary); errors ERROR assertive. Incumbent
        // bodySmall + snapshot_preview_status tag kept, no bottom action.
        ThemedInlineStatusBanner(
            message = inlineStatus,
            tone = if (inlineStatusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.NEUTRAL,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = if (inlineStatusIsError) LiveRegionMode.Assertive else LiveRegionMode.Polite,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("snapshot_preview_status"),
        )
    }
}

@Composable
internal fun SnapshotPreviewImageCard(
    displayBmp: Bitmap?,
    beforeBmp: Bitmap? = null,
    beforeBmpKey: Any? = beforeBmp,
    beforeLabel: String? = null,
    splitCurtainEnabled: Boolean = beforeBmp != null && !beforeBmp.isRecycled,
    onSplitCurtainEnabledChange: (Boolean) -> Unit = {},
    retaking: Boolean,
    framingMode: SnapshotFramingMode,
    isUploadingOrQuoting: Boolean,
    showMotionBadge: Boolean,
    isAnimatedLoop: Boolean,
    showTransparencyCheckerboard: Boolean,
    j2kW: Int,
    j2kH: Int,
    localW: Int,
    localH: Int,
    formatLabel: String,
    onFramingModeChange: (SnapshotFramingMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val validBeforeBmp = beforeBmp?.takeUnless { it.isRecycled }
    var splitRatio by remember(beforeBmpKey) {
        mutableFloatStateOf(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO)
    }
    val splitCurtainActive =
        !retaking && displayBmp != null && !displayBmp.isRecycled && validBeforeBmp != null && splitCurtainEnabled
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .viewportBoundedAspectRatio(
                    ratio = 16f / 9f,
                    compactHeightFraction = 0.42f,
                    minHeight = 140.dp,
                )
                .clip(LocalLinkpointLook.current.cardShape)
                .background(cs.surfaceContainerLowest)
                .themedBorder(shape = LocalLinkpointLook.current.cardShape),
            contentAlignment = Alignment.Center,
        ) {
            if (showTransparencyCheckerboard) {
                val tileLight = cs.surfaceContainerHighest
                val tileDark = cs.surfaceContainerLowest
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("snapshot_preview_checkerboard"),
                ) {
                    val tilePx = 10.dp.toPx().coerceAtLeast(8f)
                    var row = 0
                    var y = 0f
                    while (y < size.height) {
                        var col = 0
                        var x = 0f
                        while (x < size.width) {
                            drawRect(
                                color = if ((row + col) % 2 == 0) tileLight else tileDark,
                                topLeft = Offset(x, y),
                                size = Size(tilePx, tilePx),
                            )
                            x += tilePx
                            col++
                        }
                        y += tilePx
                        row++
                    }
                }
            }
            if (retaking || displayBmp == null || displayBmp.isRecycled) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    label = stringResource(FeatureWorldToolsR.string.snapshot_preview_capturing),
                )
            } else {
                SnapshotPreviewBeforeAfterImage(
                    displayBmp = displayBmp,
                    beforeBmp = beforeBmp,
                    beforeLabel = beforeLabel,
                    retaking = retaking,
                    framingMode = framingMode,
                    splitCurtainEnabled = splitCurtainEnabled,
                    splitRatio = splitRatio,
                    onSplitCurtainEnabledChange = onSplitCurtainEnabledChange,
                    onSplitRatioChange = { splitRatio = it },
                )
            }

            if (showMotionBadge) {
                SnapshotPreviewMotionBadge(
                    isAnimatedLoop = isAnimatedLoop,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            top = if (splitCurtainActive) {
                                LocalLinkpointLook.current.densityTokens.listSpacing * 4
                            } else {
                                LocalLinkpointDensity.current.menuItemVerticalPadding
                            },
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                )
            }

            // Segmented Crop / Fit toggle in bottom-right corner. Hidden while
            // capturing / before a bitmap exists: there is no frame to crop yet,
            // and the toggle overlapped the centered capturing label.
            if (!retaking && displayBmp != null && !displayBmp.isRecycled) {
                val framingGroupLabel = stringResource(R.string.snapshot_preview_framing_group_label)
                val framingOptions = SnapshotFramingMode.entries.map { mode ->
                    ThemedSegmentedOption(
                        value = mode,
                        label = stringResource(mode.labelRes),
                        enabled = !isUploadingOrQuoting,
                        testTag = "snapshot_preview_frame_${mode.name.lowercase()}",
                    )
                }
                ThemedSegmentedSelector(
                    options = framingOptions,
                    selectedValue = framingMode,
                    onSelect = onFramingModeChange,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .semantics { contentDescription = framingGroupLabel }
                        .testTag("snapshot_preview_framing_group"),
                    role = Role.RadioButton,
                    fillMaxWidth = false,
                    scrollable = false,
                    compact = true,
                    useHudScrim = true,
                    minTouchTargetHeight = 48.dp,
                )
            }
        }

        Text(
            text = stringResource(
                R.string.snapshot_preview_dimensions_summary,
                j2kW,
                j2kH,
                localW,
                localH,
                formatLabel,
            ),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .testTag("snapshot_preview_resolution_caption"),
        )
    }
}

@Composable
private fun SnapshotPreviewMotionBadge(
    isAnimatedLoop: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = LocalLinkpointLook.current.segShape
    Box(
        modifier = modifier
            .clip(shape)
            .background(cs.opaqueContainerColors(ContainerTone.PRIMARY).container)
            .themedBorder(shape = shape)
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointLook.current.densityTokens.microSpacing)
            .testTag("snapshot_preview_motion_badge"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(
                if (isAnimatedLoop) {
                    R.string.snapshot_preview_loop_badge
                } else {
                    R.string.snapshot_preview_motion_badge
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onPrimaryContainer,
        )
    }
}

@StringRes
internal fun resolveMotionPhotoSummaryRes(
    exportAnimatedWebp: Boolean,
    effectiveFormat: SnapshotFormat,
): Int = when {
    exportAnimatedWebp -> R.string.snapshot_preview_motion_photo_disabled_animated_webp
    effectiveFormat == SnapshotFormat.PNG -> R.string.snapshot_preview_motion_photo_disabled_png
    else -> R.string.snapshot_preview_motion_photo_summary
}

@Composable
internal fun SnapshotPreviewMotionSection(
    includeMotionPhoto: Boolean,
    onIncludeMotionPhotoChange: (Boolean) -> Unit,
    exportAnimatedWebp: Boolean,
    onExportAnimatedWebpChange: (Boolean) -> Unit,
    effectiveFormat: SnapshotFormat,
    enabled: Boolean,
) {
    val motionPhotoSummaryRes = resolveMotionPhotoSummaryRes(
        exportAnimatedWebp = exportAnimatedWebp,
        effectiveFormat = effectiveFormat,
    )
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_motion_photo_label),
        checked = includeMotionPhoto && !exportAnimatedWebp && effectiveFormat != SnapshotFormat.PNG,
        onCheckedChange = onIncludeMotionPhotoChange,
        modifier = Modifier.testTag("snapshot_preview_motion_photo_toggle"),
        summary = stringResource(motionPhotoSummaryRes),
        enabled = enabled && !exportAnimatedWebp && effectiveFormat != SnapshotFormat.PNG,
    )

    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_animated_webp_label),
        checked = exportAnimatedWebp,
        onCheckedChange = onExportAnimatedWebpChange,
        modifier = Modifier.testTag("snapshot_preview_animated_webp_toggle"),
        summary = stringResource(R.string.snapshot_preview_animated_webp_summary),
        enabled = enabled,
    )
}

internal const val SNAPSHOT_PREVIEW_MAX_LONG_EDGE_CONSTRAINED_PX = 1080
