package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WornGroupPanel(
    title: String,
    count: Int,
    testTag: String,
    expanded: Boolean = true,
    onToggle: () -> Unit = {},
    headerTrailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    ThemedAccordionSection(
        title = title,
        expanded = expanded,
        onToggle = onToggle,
        count = count,
        containerModifier = Modifier.testTag(testTag),
        modifier = Modifier.testTag("${testTag}_header"),
        headerAccessory = headerTrailing?.let { trailing ->
            { trailing() }
        },
    ) {
        content()
    }
}

@Composable
fun WornAttachmentsModeToggle(
    selectedMode: WornAttachmentsViewMode,
    onSelectMode: (WornAttachmentsViewMode) -> Unit,
) {
    val modeOptions = listOf(
        ThemedSegmentedOption(
            value = WornAttachmentsViewMode.LIST,
            label = stringResource(UiComponentsR.string.outfits_attachments_view_list),
            testTag = "worn_attachments_mode_list",
        ),
        ThemedSegmentedOption(
            value = WornAttachmentsViewMode.SLOTS,
            label = stringResource(UiComponentsR.string.outfits_attachments_view_slots),
            testTag = "worn_attachments_mode_slots",
        ),
    )
    ThemedSegmentedSelector(
        options = modeOptions,
        selectedValue = selectedMode,
        onSelect = onSelectMode,
        role = Role.Tab,
        compact = true,
        minTouchTargetHeight = 48.dp,
        containerTestTag = "worn_attachments_mode_toggle",
    )
}

@Composable
fun OutfitsWornSlotsContent(
    host: ViewerHost,
    ctx: Context,
    occupancySnapshot: AttachmentOccupancySnapshot,
    wornAttachments: List<MergedWornAttachment>,
    canMutate: Boolean,
    onOpenAttachPickerForFreeSlot: (InventoryItem) -> Unit,
    onInspectAttachmentKey: (String) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    rlvaEnabled: Boolean = false,
    rlvaRestrictions: Any? = null,
    wornAttachmentIds: Set<UUID> = emptySet(),
    selfAttachmentRevision: Long = 0L,
    activeLocaleTags: String = "",
) {
    val detachBlockReasonForItem = remember(
        host.session,
        ctx,
        rlvaEnabled,
        rlvaRestrictions,
        wornAttachmentIds,
        selfAttachmentRevision,
        activeLocaleTags,
    ) {
        { entry: app.linkpoint.core.model.OccupiedAttachmentEntry, pointName: String ->
            resolveWornAttachmentDetachBlockReason(
                session = host.session,
                rlvaEnabled = rlvaEnabled,
                detachItemId = if (entry.isTemporary) null else entry.itemId,
                liveLocalId = entry.localId,
                isTemporary = entry.isTemporary,
                resolvedPointName = pointName,
            )?.formatLocalized(ctx)
        }
    }
    AttachmentSlotsOccupancySection(
        snapshot = occupancySnapshot,
        canMutate = canMutate,
        detachBlockReasonForItem = detachBlockReasonForItem,
        onMoveItemToFreeSlot = { entry ->
            if (entry.isTemporary) return@AttachmentSlotsOccupancySection
            val invItem = host.session.inventory.value.findItem(entry.itemId)
            if (invItem != null) {
                onOpenAttachPickerForFreeSlot(invItem)
            } else {
                val matched = wornAttachments.firstOrNull {
                    it.detachItemId == entry.itemId ||
                        it.inventoryItem?.id == entry.itemId ||
                        (entry.localId != null && it.localId == entry.localId)
                }
                matched?.inventoryItem?.let(onOpenAttachPickerForFreeSlot)
            }
        },
        onDetachItem = { entry, pointName ->
            val localId = entry.localId
            val res = if (localId != null && (entry.isTemporary || host.session.inventory.value.findItem(entry.itemId) == null)) {
                host.session.detachWornObjectResult(localId, pointName)
            } else {
                host.session.detachInventoryItemResult(entry.itemId, pointName)
            }
            onStatus(
                OutfitStatusMessage(
                    text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                        ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_detached", "Detached %1\$s"), entry.name)
                    },
                    isError = !res.isSuccess,
                ),
            )
        },
        onInspectItem = { entry ->
            val matched = wornAttachments.firstOrNull {
                it.detachItemId == entry.itemId ||
                    it.inventoryItem?.id == entry.itemId ||
                    (entry.localId != null && it.localId == entry.localId)
            }
            if (matched != null) {
                onInspectAttachmentKey(matched.key)
            }
        },
    )
}

@Composable
fun OutfitsWornAttachPickerAndConflictHost(
    host: ViewerHost,
    ctx: Context,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    rlvaEnabled: Boolean,
    rlvaRestrictions: Any?,
    wornAttachmentIds: Set<UUID>,
    selfAttachmentRevision: Long,
    activeLocaleTags: String,
    occupancySnapshot: AttachmentOccupancySnapshot,
    attachPickerItem: InventoryItem?,
    attachPickerInitialFilter: AttachmentPointFilter,
    pendingAttachConflict: AttachConflictPreview?,
    onDismissAttachPicker: () -> Unit,
    onShowAttachPickerForFreeSlot: (InventoryItem) -> Unit,
    onSetPendingAttachConflict: (AttachConflictPreview?) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    onAttachResult: (InventoryItem, OutfitActionResult) -> Unit = { _, _ -> },
) {
    attachPickerItem?.let { pendingAttach ->
        val defaultReplacePreview = remember(
            pendingAttach,
            wornAttachmentIds,
            selfAttachmentRevision,
            occupancySnapshot,
        ) {
            host.session.previewAttachConflict(
                item = pendingAttach,
                attachmentPt = 0,
                add = false,
            )
        }
        val pointBlockReason = remember(
            pendingAttach,
            rlvaEnabled,
            rlvaRestrictions,
            wornAttachmentIds,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            { ptId: Int, add: Boolean ->
                host.session.queryRlvaAttachInventoryItemBlockReason(
                    item = pendingAttach,
                    attachmentPt = ptId,
                    add = add,
                )?.formatLocalized(ctx)
            }
        }
        AttachmentPointPickerDialog(
            itemName = pendingAttach.name,
            onDismiss = onDismissAttachPicker,
            pointBlockReason = pointBlockReason,
            selectionEnabled = isConnected && !isOutfitMutationBusy,
            occupancySnapshot = occupancySnapshot,
            defaultReplacePreview = defaultReplacePreview,
            initialFilter = attachPickerInitialFilter,
            onSelect = { encodedPt, ptName, add ->
                if (!isConnected || isOutfitMutationBusy) return@AttachmentPointPickerDialog
                val basePt = encodedPt and 0x7F
                val preview = host.session.previewAttachConflict(
                    item = pendingAttach,
                    attachmentPt = basePt,
                    add = add,
                )
                if (shouldOpenPickerAttachConflictSheet(basePt, preview, defaultReplacePreview)) {
                    onDismissAttachPicker()
                    onSetPendingAttachConflict(preview)
                    return@AttachmentPointPickerDialog
                }
                val invNow = host.session.inventory.value
                val isLibraryItem = invNow.isLibraryItem(invNow.resolveItem(pendingAttach))
                val result = host.session.attachInventoryItemResult(pendingAttach, encodedPt)
                val message = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
                    ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                        ?: formatAttachToPointMessage(ctx, add, pendingAttach.name, ptName)
                }
                onStatus(OutfitStatusMessage(text = message, isError = !result.isSuccess))
                onAttachResult(pendingAttach, result)
                onDismissAttachPicker()
            },
        )
    }

    pendingAttachConflict?.let { conflict ->
        val addStackBlockReason = remember(
            conflict,
            rlvaEnabled,
            rlvaRestrictions,
            wornAttachmentIds,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            host.session.queryRlvaAttachInventoryItemBlockReason(
                item = conflict.item,
                attachmentPt = conflict.targetPointId,
                add = true,
            )?.formatLocalized(ctx)
        }
        val replaceBlockReason = remember(
            conflict,
            rlvaEnabled,
            rlvaRestrictions,
            wornAttachmentIds,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            host.session.queryRlvaAttachInventoryItemBlockReason(
                item = conflict.item,
                attachmentPt = conflict.targetPointId,
                add = false,
            )?.formatLocalized(ctx)
        }
        val detachBlockReasonForItem = remember(
            rlvaEnabled,
            rlvaRestrictions,
            wornAttachmentIds,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            { itemId: UUID, pointName: String ->
                host.session.queryRlvaDetachBlockReason(
                    itemId = itemId,
                    rawPointName = pointName,
                )?.formatLocalized(ctx)
            }
        }
        fun performConflictAttach(add: Boolean) {
            onSetPendingAttachConflict(null)
            val invNow = host.session.inventory.value
            val isLibraryItem = invNow.isLibraryItem(invNow.resolveItem(conflict.item))
            val res = host.session.attachInventoryItemResult(
                item = conflict.item,
                attachmentPt = conflict.targetPointId,
                add = add,
            )
            val ptLabel = if (conflict.targetPointId > 0) {
                attachmentPointLabelUiText(conflict.targetPointId).asString(ctx)
            } else {
                conflict.targetPointName.orEmpty()
            }
            val message = InventoryActionLogic.formatOutfitActionResult(ctx, res) { ok ->
                ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                    ?: formatAttachToPointMessage(ctx, add = add, itemName = conflict.item.name, ptName = ptLabel)
            }
            onStatus(OutfitStatusMessage(text = message, isError = !res.isSuccess))
            onAttachResult(conflict.item, res)
        }
        AttachmentConflictResolverSheet(
            preview = conflict,
            currentSnapshot = occupancySnapshot,
            canMutate = isConnected && !isOutfitMutationBusy,
            addStackBlockReason = addStackBlockReason,
            replaceBlockReason = replaceBlockReason,
            detachBlockReasonForItem = detachBlockReasonForItem,
            onDismiss = { onSetPendingAttachConflict(null) },
            onAddStack = { performConflictAttach(add = true) },
            onPickFreeSlot = {
                onSetPendingAttachConflict(null)
                onShowAttachPickerForFreeSlot(conflict.item)
            },
            onConfirmReplace = { performConflictAttach(add = false) },
            onDetachWornItem = { entry, pointName ->
                val localId = entry.localId
                val res = if (localId != null && (entry.isTemporary || host.session.inventory.value.findItem(entry.itemId) == null)) {
                    host.session.detachWornObjectResult(localId, pointName)
                } else {
                    host.session.detachInventoryItemResult(entry.itemId, pointName)
                }
                onStatus(
                    OutfitStatusMessage(
                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                            ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_detached", "Detached %1\$s"), entry.name)
                        },
                        isError = !res.isSuccess,
                    ),
                )
            },
            onRetryAttach = { performConflictAttach(add = conflict.add) },
        )
    }
}
