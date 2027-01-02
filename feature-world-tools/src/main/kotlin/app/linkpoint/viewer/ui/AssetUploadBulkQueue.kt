package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.shouldSuppressTonalSurfaceBorder
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Dual picker action bar matching the Bulk Upload Studio layout. */
@Composable
fun BulkUploadActionBar(
    busy: Boolean,
    onAddPhotos: () -> Unit,
    onAddFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    AdaptiveCardActionBar(
        actions = listOf(
            AdaptiveCardButtonAction(
                label = stringResource(FeatureWorldToolsR.string.upload_bulk_add_photos),
                onClick = onAddPhotos,
                enabled = !busy,
                variant = ThemedButtonVariant.OUTLINED,
                icon = LinkpointIcons.Media.PhotoLibrary,
                testTag = "bulk_add_photos_btn",
            ),
            AdaptiveCardButtonAction(
                label = stringResource(FeatureWorldToolsR.string.upload_bulk_add_files),
                onClick = onAddFiles,
                enabled = !busy,
                variant = ThemedButtonVariant.OUTLINED,
                icon = LinkpointIcons.Inventory.FolderOpen,
                testTag = "bulk_add_files_btn",
            ),
        ),
        modifier = modifier,
        strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
    )
}

/** Compact vertical list of typed bulk upload items with thumbnails, inline rename, skip toggle, and warning rows. */
@Composable
fun BulkUploadQueueSection(
    items: List<BulkUploadItem>,
    thumbnails: Map<Int, Bitmap>,
    busy: Boolean,
    onRenameItem: (itemId: Int, newName: String) -> Unit,
    onToggleSkipItem: (itemId: Int) -> Unit,
    onRemoveItem: (itemId: Int) -> Unit,
    onClearQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val summary = remember(items) { AssetUploadLogic.summarizeBulkQueue(items) }
    var editingItemId by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val summaryText = if (summary.skippedCount > 0) {
                stringResource(
                    FeatureWorldToolsR.string.upload_bulk_queue_summary,
                    summary.compatibleCount,
                    summary.skippedCount,
                )
            } else {
                stringResource(
                    FeatureWorldToolsR.string.upload_bulk_queue_summary_compatible_only,
                    summary.compatibleCount,
                )
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .testTag("bulk_queue_summary"),
            )
            ThemedButton(
                onClick = {
                    editingItemId = null
                    onClearQueue()
                },
                enabled = !busy && items.isNotEmpty(),
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bulk_queue_clear_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.upload_bulk_clear))
            }
        }

        ThemedSurface(
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("bulk_queue_list"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(LocalLinkpointDensity.current.controlHorizontalPadding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.upload_bulk_empty_queue),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        BulkUploadQueueRow(
                            item = item,
                            thumbnail = thumbnails[item.id],
                            isEditing = editingItemId == item.id,
                            busy = busy,
                            onStartEdit = {
                                editingItemId = if (editingItemId == item.id) null else item.id
                            },
                            onFinishEdit = { editingItemId = null },
                            onRename = { onRenameItem(item.id, it) },
                            onToggleSkip = { onToggleSkipItem(item.id) },
                            onRemove = {
                                if (editingItemId == item.id) editingItemId = null
                                onRemoveItem(item.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BulkUploadQueueRow(
    item: BulkUploadItem,
    thumbnail: Bitmap?,
    isEditing: Boolean,
    busy: Boolean,
    onStartEdit: () -> Unit,
    onFinishEdit: () -> Unit,
    onRename: (String) -> Unit,
    onToggleSkip: () -> Unit,
    onRemove: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val isSkipped = item.status == BulkUploadItemStatus.SKIPPED || item.skipReason != null || item.userSkipped
    val isFailed = item.status == BulkUploadItemStatus.FAILED
    val isUploaded = item.status == BulkUploadItemStatus.UPLOADED
    val canEdit = !busy && !isUploaded && item.skipReason == null && item.kind != null && item.kind != UploadAssetKind.MESH

    val rowBackground = when {
        isSkipped -> cs.themedSubtleContainerTint(ContainerTone.TERTIARY, alpha = 0.16f)
        isFailed -> cs.themedSubtleContainerTint(ContainerTone.ERROR, alpha = 0.18f)
        isUploaded -> cs.themedSubtleContainerTint(ContainerTone.SECONDARY, alpha = 0.10f)
        else -> cs.surfaceContainerLow
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
            .testTag("bulk_queue_row_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            BulkQueueItemThumbnail(
                item = item,
                thumbnail = thumbnail,
                isSkipped = isSkipped,
                isFailed = isFailed,
                isUploaded = isUploaded,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
            ) {
                Text(
                    text = item.assetName.ifBlank { item.fileName },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = formatBulkItemSubtitle(ctx, item)
                val subtitleColor = when {
                    isSkipped -> cs.tertiary
                    isFailed -> cs.error
                    isUploaded -> lp.ok
                    else -> cs.onSurfaceVariant
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = subtitleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("bulk_queue_row_subtitle_${item.id}"),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canEdit) {
                    ThemedIconButton(
                        onClick = onStartEdit,
                        enabled = !busy,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("bulk_item_edit_${item.id}"),
                    ) {
                        Icon(
                            imageVector = if (isEditing) LinkpointIcons.Status.Confirm else LinkpointIcons.Action.Edit,
                            contentDescription = stringResource(FeatureWorldToolsR.string.upload_bulk_edit_cd, item.assetName),
                            tint = if (isEditing) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onRemove,
                    enabled = !busy,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("bulk_item_remove_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureWorldToolsR.string.upload_bulk_remove_cd, item.assetName),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (isEditing && canEdit) {
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                content = {
                    ThemedTextField(
                        value = item.assetName,
                        onValueChange = { onRename(it.take(63)) },
                        label = { Text(stringResource(FeatureWorldToolsR.string.upload_bulk_edit_name_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bulk_item_name_input_${item.id}"),
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = onToggleSkip,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_item_skip_toggle_${item.id}"),
                    ) {
                        Text(
                            if (item.userSkipped) {
                                stringResource(FeatureWorldToolsR.string.upload_bulk_include_item)
                            } else {
                                stringResource(FeatureWorldToolsR.string.upload_bulk_skip_item)
                            },
                        )
                    }
                    ThemedButton(
                        onClick = onFinishEdit,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_item_edit_done_${item.id}"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.upload_bulk_edit_done))
                    }
                },
            )
        }
    }
}

/** Resolves the thumbnail border for [BulkQueueItemThumbnail], suppressing it in normal-contrast tonal packs. */
fun resolveBulkQueueItemThumbnailBorder(
    look: ResolvedLook,
    borderColor: Color,
): BorderStroke? = if (shouldSuppressTonalSurfaceBorder(look = look, useDefaultBorder = true, border = null)) {
    null
} else {
    look.borderStroke(borderColor, 1.dp)
}

@Composable
private fun BulkQueueItemThumbnail(
    item: BulkUploadItem,
    thumbnail: Bitmap?,
    isSkipped: Boolean,
    isFailed: Boolean,
    isUploaded: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val borderColor = when {
        isSkipped -> cs.tertiary
        isFailed -> cs.error
        isUploaded -> lp.ok
        else -> cs.outlineVariant
    }
    val boxBg = when {
        isSkipped -> cs.themedSubtleContainerTint(ContainerTone.TERTIARY)
        isFailed -> cs.themedSubtleContainerTint(ContainerTone.ERROR)
        else -> cs.surfaceContainerHigh
    }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = boxBg,
        border = resolveBulkQueueItemThumbnailBorder(look = look, borderColor = borderColor),
        useDefaultBorder = false,
        applySurfaceTreatment = false,
        modifier = Modifier.size(44.dp),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isSkipped -> Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = contentCs.tertiary,
                    modifier = Modifier.size(22.dp),
                )

                isFailed -> Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = contentCs.error,
                    modifier = Modifier.size(22.dp),
                )

                thumbnail != null && !thumbnail.isRecycled -> {
                    Image(
                        bitmap = thumbnail.asImageBitmap(),
                        contentDescription = item.assetName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isUploaded) {
                        Icon(
                            imageVector = LinkpointIcons.Status.CheckCircle,
                            contentDescription = stringResource(FeatureWorldToolsR.string.upload_bulk_status_uploaded),
                            tint = lp.ok,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(2.dp)
                                .size(16.dp),
                        )
                    }
                }

                else -> {
                    Icon(
                        imageVector = if (isUploaded) LinkpointIcons.Status.CheckCircle else bulkIconForKind(item.kind),
                        contentDescription = null,
                        tint = if (isUploaded) lp.ok else contentCs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun bulkIconForKind(kind: UploadAssetKind?): ImageVector = when (kind) {
    UploadAssetKind.IMAGE -> LinkpointIcons.Inventory.Texture
    UploadAssetKind.SOUND -> LinkpointIcons.Media.AudioEqualizer
    UploadAssetKind.ANIMATION -> LinkpointIcons.Avatar.Walk
    UploadAssetKind.MATERIAL -> LinkpointIcons.System.EffectsSparkle
    UploadAssetKind.TEXT -> LinkpointIcons.Inventory.Notecard
    UploadAssetKind.MESH, null -> LinkpointIcons.Status.Warning
}

fun formatBulkItemSubtitle(ctx: Context, item: BulkUploadItem): String {
    if (item.status == BulkUploadItemStatus.PREPARING) {
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_preparing)
    }
    if (item.skipReason != null) {
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_skipped_prefix, item.skipReason)
    }
    if (item.userSkipped || item.status == BulkUploadItemStatus.SKIPPED) {
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_skipped_prefix, ctx.getString(FeatureWorldToolsR.string.upload_bulk_user_skipped))
    }
    if (item.status == BulkUploadItemStatus.UPLOADING) {
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_status_uploading)
    }
    if (item.status == BulkUploadItemStatus.UPLOADED) {
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_status_uploaded)
    }
    if (item.status == BulkUploadItemStatus.FAILED) {
        val reason = item.errorMessage?.takeIf { it.isNotBlank() } ?: ctx.getString(ViewerResourceBridge.stringResByName("commerce_upload_error_quote_failed", "Could not obtain upload fee quote from grid."))
        return ctx.getString(FeatureWorldToolsR.string.upload_bulk_status_failed, reason)
    }

    val kindLabel = item.kind?.shortLabelLocalized(ctx) ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER
    val detail = when (val info = item.inspection) {
        is AssetInspection.Image -> ctx.getString(
            ViewerResourceBridge.stringResByName("upload_bulk_detail_image_j2c", "%1\$d×%2\$d J2C"),
            info.encodedWidthPx,
            info.encodedHeightPx,
        )

        is AssetInspection.Sound -> {
            val dur = info.durationSec?.let { LocaleFormatters.formatDurationSeconds(it, decimals = 1) }
            if (dur != null) {
                ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_sound_ogg_duration", "Ogg %1\$s"), dur)
            } else {
                ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_sound_ogg", "Ogg"))
            }
        }

        is AssetInspection.Animation -> {
            val dur = info.durationSec?.let { LocaleFormatters.formatDurationSeconds(it, decimals = 1) }
            if (dur != null) {
                ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_animation_duration", ".anim %1\$s"), dur)
            } else {
                ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_animation", ".anim"))
            }
        }

        is AssetInspection.Material -> ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_material_gltf_pbr", "glTF PBR"))

        is AssetInspection.Text -> when {
            info.isSluaScript -> ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_text_slua", "SLua"))
            info.isLslScript -> ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_text_lsl", "LSL"))
            else -> ctx.getString(ViewerResourceBridge.stringResByName("upload_bulk_detail_text_notecard", "Notecard"))
        }

        else -> AssetUploadLogic.UNKNOWN_PLACEHOLDER
    }
    val feeText = AssetUploadLogic.formatLindenOrPlaceholder(item.quote?.uploadPrice)
    return "$kindLabel · $detail · $feeText"
}

/** Shared Destination & Next Owner permissions card matching the approved Material 3 design. */
@Composable
fun BulkUploadSharedSettingsCard(
    initialFolderId: UUID?,
    currentFolderName: String?,
    useCurrentFolder: Boolean,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
    onToggleModify: () -> Unit,
    onToggleCopy: () -> Unit,
    onToggleTransfer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_shared_settings_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("upload_bulk_dest_label", "Destination")),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalSpacing = 8.dp,
                ) {
                    if (initialFolderId != null) {
                        val folderLabel = currentFolderName?.takeIf { it.isNotBlank() }
                            ?: stringResource(ViewerResourceBridge.stringResByName("upload_folder_current", "Current Folder"))
                        ThemedChip(
                            label = stringResource(FeatureWorldToolsR.string.upload_bulk_dest_current, folderLabel),
                            selected = useCurrentFolder,
                            role = Role.RadioButton,
                            onClick = { onUseCurrentFolderChange(true) },
                            modifier = Modifier.testTag("bulk_dest_current"),
                        )
                    }
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("upload_bulk_dest_default", "Default Folders")),
                        selected = !useCurrentFolder || initialFolderId == null,
                        role = Role.RadioButton,
                        onClick = { onUseCurrentFolderChange(false) },
                        modifier = Modifier.testTag("bulk_dest_default"),
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.upload_bulk_next_owner_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("upload_perm_modify", "Modify")),
                        checked = permModify,
                        onClick = onToggleModify,
                        modifier = Modifier.testTag("bulk_perm_modify"),
                    )
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("upload_perm_copy", "Copy")),
                        checked = permCopy,
                        onClick = onToggleCopy,
                        modifier = Modifier.testTag("bulk_perm_copy"),
                    )
                    ThemedChip(
                        label = stringResource(ViewerResourceBridge.stringResByName("upload_perm_transfer", "Transfer")),
                        checked = permTransfer,
                        onClick = onToggleTransfer,
                        modifier = Modifier.testTag("bulk_perm_transfer"),
                    )
                }
            }
        }
    }
}

/** Pinned sticky bottom tray displaying combined L$ fee, balance validation, progress, and single-tap bulk action. */
@Composable
fun BulkUploadBottomTray(
    items: List<BulkUploadItem>,
    batchQuoteState: BatchUploadQuoteState,
    balanceLinden: Int?,
    hasUploadCap: Boolean,
    preparing: Boolean,
    onQuoteOrConfirmUpload: () -> Unit,
    onRetryFailed: () -> Unit,
    onRefreshBalance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val summary = remember(items) { AssetUploadLogic.summarizeBulkQueue(items) }
    val quotedTotalFee: Int? = when (batchQuoteState) {
        is BatchUploadQuoteState.Quoted -> batchQuoteState.totalPriceLinden
        is BatchUploadQuoteState.Confirming -> batchQuoteState.totalPriceLinden
        else -> summary.totalQuotedFeeLinden
    }
    val shortfall = AssetUploadLogic.balanceShortfallForBatch(balanceLinden, quotedTotalFee)
    val needsBalanceForPaidBatch = quotedTotalFee != null && quotedTotalFee > 0 && balanceLinden == null
    val isBusy = preparing || batchQuoteState is BatchUploadQuoteState.Quoting || batchQuoteState is BatchUploadQuoteState.Uploading
    val canConfirmQuoted = quotedTotalFee != null &&
        AssetUploadLogic.validateUploadFeeBalance(quotedTotalFee, balanceLinden) is PaymentValidationResult.Valid

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("bulk_upload_bottom_tray"),
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        borderColor = when {
            shortfall > 0 || batchQuoteState is BatchUploadQuoteState.Failed -> cs.error
            quotedTotalFee != null -> lp.ok
            else -> null
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                verticalAlignment = Alignment.Bottom,
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.upload_bulk_total_fee_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        Text(
                            text = AssetUploadLogic.formatLindenOrPlaceholder(quotedTotalFee),
                            style =
                            MaterialTheme.typography.titleLarge.copy(
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                fontFeatureSettings = "tnum",
                                fontWeight = FontWeight.Bold,
                            ),
                            color = if (shortfall > 0) contentCs.error else contentCs.onSurface,
                            modifier = Modifier.testTag("bulk_total_fee_text"),
                        )
                    }
                },
                trailing = {
                    Text(
                        text =
                        pluralStringResource(
                            FeatureWorldToolsR.plurals.upload_bulk_fee_subtext,
                            summary.compatibleCount,
                            summary.compatibleCount,
                            AssetUploadLogic.formatLindenOrPlaceholder(balanceLinden),
                        ),
                        style =
                        MaterialTheme.typography.bodySmall.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("bulk_fee_subtext"),
                    )
                },
            )

            if (batchQuoteState is BatchUploadQuoteState.Quoting) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth().testTag("bulk_quoting_progress"),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(
                        FeatureWorldToolsR.string.upload_bulk_quoting_progress,
                        batchQuoteState.completed,
                        batchQuoteState.total,
                    ),
                )
            } else if (batchQuoteState is BatchUploadQuoteState.Uploading) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth().testTag("bulk_uploading_progress"),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(
                        FeatureWorldToolsR.string.upload_bulk_uploading_progress,
                        batchQuoteState.completed,
                        batchQuoteState.total,
                        batchQuoteState.currentItemName.orEmpty(),
                    ),
                )
            }

            if (batchQuoteState is BatchUploadQuoteState.Failed) {
                Text(
                    text = batchQuoteState.reason.formatLocalized(),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("bulk_quote_error_text"),
                )
            }

            if (shortfall > 0 || needsBalanceForPaidBatch) {
                val msg = if (shortfall > 0) {
                    stringResource(
                        FeatureWorldToolsR.string.upload_quote_insufficient_balance,
                        AssetUploadLogic.formatLindenOrPlaceholder(shortfall),
                    )
                } else {
                    stringResource(FeatureWorldToolsR.string.upload_quote_balance_unavailable)
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    icon = null,
                    textStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("bulk_insufficient_balance_banner"),
                    trailingAction = {
                        ThemedButton(
                            onClick = onRefreshBalance,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bulk_refresh_balance_btn"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.commerce_upload_refresh_balance))
                        }
                    },
                )
            }

            if (summary.failedCount > 0 && !isBusy) {
                ThemedButton(
                    onClick = onRetryFailed,
                    enabled = hasUploadCap,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bulk_retry_failed_btn"),
                ) {
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        pluralStringResource(
                            FeatureWorldToolsR.plurals.upload_bulk_retry_failed,
                            summary.failedCount,
                            summary.failedCount,
                        ),
                    )
                }
            }

            val ctaLabel = when {
                quotedTotalFee != null && quotedTotalFee == 0 -> pluralStringResource(
                    FeatureWorldToolsR.plurals.upload_bulk_confirm_free,
                    summary.compatibleCount,
                    summary.compatibleCount,
                )

                quotedTotalFee != null -> pluralStringResource(
                    FeatureWorldToolsR.plurals.upload_bulk_confirm_paid,
                    summary.compatibleCount,
                    summary.compatibleCount,
                    AssetUploadLogic.formatLindenOrPlaceholder(quotedTotalFee),
                )

                else -> pluralStringResource(
                    FeatureWorldToolsR.plurals.upload_bulk_quote_and_upload,
                    summary.compatibleCount,
                    summary.compatibleCount,
                )
            }
            val primaryEnabled = !isBusy &&
                hasUploadCap &&
                summary.compatibleCount > 0 &&
                (quotedTotalFee == null || canConfirmQuoted)

            ThemedButton(
                onClick = onQuoteOrConfirmUpload,
                enabled = primaryEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bulk_confirm_upload_btn"),
            ) {
                Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = ctaLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Full bulk upload studio body (dual picker bar, scrollable queue + shared settings + receipts)
 * extracted out of [AssetUploadScreen] to keep composables modular and within size ceilings.
 * The sticky combined fee bottom tray ([BulkUploadBottomTray]) is hosted in `ThemedToolPanel.footer`.
 */
@Composable
fun BulkUploadStudioPane(
    items: List<BulkUploadItem>,
    thumbnails: Map<Int, Bitmap>,
    bulkBusy: Boolean,
    initialFolderId: UUID?,
    currentFolderDisplayName: String?,
    useCurrentFolder: Boolean,
    permModify: Boolean,
    permCopy: Boolean,
    permTransfer: Boolean,
    statusNotice: String?,
    receipts: List<UploadedAssetReceipt>,
    onAddPhotos: () -> Unit,
    onAddFiles: () -> Unit,
    onRenameItem: (Int, String) -> Unit,
    onToggleSkipItem: (Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onClearQueue: () -> Unit,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    onToggleModify: () -> Unit,
    onToggleCopy: () -> Unit,
    onToggleTransfer: () -> Unit,
    onCopyReceiptUuid: (UUID) -> Unit,
    modifier: Modifier = Modifier,
    companionLslBanner: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    Column(
        modifier = if (unifiedScroll) modifier.fillMaxWidth() else modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        BulkUploadActionBar(
            busy = bulkBusy,
            onAddPhotos = onAddPhotos,
            onAddFiles = onAddFiles,
        )

        Column(
            modifier = if (unifiedScroll) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            },
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            companionLslBanner?.invoke()

            BulkUploadQueueSection(
                items = items,
                thumbnails = thumbnails,
                busy = bulkBusy,
                onRenameItem = onRenameItem,
                onToggleSkipItem = onToggleSkipItem,
                onRemoveItem = onRemoveItem,
                onClearQueue = onClearQueue,
            )

            BulkUploadSharedSettingsCard(
                initialFolderId = initialFolderId,
                currentFolderName = currentFolderDisplayName,
                useCurrentFolder = useCurrentFolder,
                onUseCurrentFolderChange = onUseCurrentFolderChange,
                permModify = permModify,
                permCopy = permCopy,
                permTransfer = permTransfer,
                onToggleModify = onToggleModify,
                onToggleCopy = onToggleCopy,
                onToggleTransfer = onToggleTransfer,
            )

            statusNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_status_notice"),
                )
            }

            if (receipts.isNotEmpty()) {
                UploadReceiptsCard(
                    receipts = receipts,
                    onCopyUuid = onCopyReceiptUuid,
                )
            }
        }
    }
}
