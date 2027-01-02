package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.launch
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun OutfitsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
    attachConflictCoordinator: AttachmentConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = { status ->
            actionCoordinator.showOutcome(
                message = status.text,
                isError = status.isError,
            )
        },
    ),
) {
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    LaunchedEffect(inventoryLocked, attachConflictCoordinator) {
        if (inventoryLocked) {
            attachConflictCoordinator.dismissPendingAttachConflict()
            attachConflictCoordinator.dismissAttachPicker()
        }
    }
    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits")),
            testTag = "detail_outfits_rlva_locked",
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val outfitsSnapshot by host.session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    var isLocalOutfitActionBusy by remember { mutableStateOf(false) }
    val isConnected = connState == ConnectionState.CONNECTED
    val isSyncActive = syncState.isActive
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy || isLocalOutfitActionBusy,
    )

    LaunchedEffect(inv) {
        if (inv.rootId != null || inv.folders.isNotEmpty()) {
            selectionState.pruneStaleInventory(inv)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_outfits"),
    ) {
        if (selectionState.isDetailHydrating) {
            DetailHydratingSkeleton()
            return@Column
        }

        when (selectionState.activeOutfitsSubView) {
            OutfitsDetailSubView.WORN -> OutfitsWornDetailContent(
                host = host,
                inv = inv,
                outfitsSnapshot = outfitsSnapshot,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                selection = selectionState.selectedOutfitsDetail,
                canMutateOutfit = canMutateOutfit,
                actionCoordinator = actionCoordinator,
            )

            OutfitsDetailSubView.SAVED -> {
                val folderId = (selectionState.selectedOutfitsDetail as? OutfitsDetailSelection.SavedOutfit)?.folderId
                    ?: selectionState.selectedOutfitFolderId
                val folder = remember(inv, folderId) { folderId?.let { inv.folders[it] } }
                if (folderId != null && folder == null) {
                    DetailHydratingSkeleton()
                    return@Column
                }
                if (folder == null) {
                    val wornCount = remember(wornWearables, wornAttachmentIds) {
                        wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
                    }
                    val myOutfitsId = host.session.myOutfitsFolderId()
                    val savedCount = remember(inv, myOutfitsId) {
                        inv.collectPersonalOutfitsTree(myOutfitsId).wearableOutfitFolders.size
                    }
                    DetailEmptySummaryCard(
                        message = stringResource(ViewerResourceBridge.stringResByName("split_detail_empty_outfits")),
                        metrics = listOf(
                            stringResource(ViewerResourceBridge.stringResByName("tab_outfits")) to LocaleFormatters.formatInteger(savedCount),
                            stringResource(FeatureInventoryR.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                        ),
                    )
                    return@Column
                }
                OutfitsFolderDetailContent(
                    host = host,
                    inv = inv,
                    folder = folder,
                    categoryLabel = null,
                    isReadOnlyStarter = false,
                    isConnected = isConnected,
                    canMutateOutfit = canMutateOutfit,
                    onLocalBusyChange = { isLocalOutfitActionBusy = it },
                    actionCoordinator = actionCoordinator,
                )
            }

            OutfitsDetailSubView.STARTERS -> {
                val folderId = (selectionState.selectedOutfitsDetail as? OutfitsDetailSelection.StarterOutfit)?.folderId
                val folder = remember(inv, folderId) { folderId?.let { inv.folders[it] } }
                if (folderId != null && folder == null) {
                    DetailHydratingSkeleton()
                    return@Column
                }
                if (folder == null) {
                    val wornCount = remember(wornWearables, wornAttachmentIds) {
                        wornWearables.values.sumOf { it.size } + wornAttachmentIds.size
                    }
                    val starterCount = outfitsSnapshot.starterOutfitFolders.size
                    DetailEmptySummaryCard(
                        message = stringResource(FeatureInventoryR.string.outfits_starters_helper_subtitle),
                        metrics = listOf(
                            stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_starters")) to LocaleFormatters.formatInteger(starterCount),
                            stringResource(FeatureInventoryR.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornCount),
                        ),
                        modifier = Modifier.testTag("detail_outfit_starters_summary"),
                    )
                    return@Column
                }
                val starterEntry = remember(outfitsSnapshot.starterOutfitFolders, folder.id) {
                    outfitsSnapshot.starterOutfitFolders.firstOrNull { it.folder.id == folder.id }
                }
                val categoryDisplay = starterEntry?.let { starterCategoryDisplayLabel(it) }
                OutfitsFolderDetailContent(
                    host = host,
                    inv = inv,
                    folder = folder,
                    categoryLabel = categoryDisplay,
                    isReadOnlyStarter = true,
                    isConnected = isConnected,
                    canMutateOutfit = canMutateOutfit,
                    onLocalBusyChange = { isLocalOutfitActionBusy = it },
                    actionCoordinator = actionCoordinator,
                )
            }

            OutfitsDetailSubView.FAVORITES -> OutfitsFavoritesDetailContent(
                host = host,
                inv = inv,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                selection = selectionState.selectedOutfitsDetail as? OutfitsDetailSelection.FavoriteWearable,
                canMutateOutfit = canMutateOutfit,
                actionCoordinator = actionCoordinator,
                attachConflictCoordinator = attachConflictCoordinator,
            )

            OutfitsDetailSubView.APPEARANCE -> OutfitsAppearanceDetailContent(
                host = host,
                inv = inv,
                wornWearables = wornWearables,
                selection = selectionState.selectedOutfitsDetail as? OutfitsDetailSelection.AppearanceSlot,
                isConnected = isConnected,
                canMutateOutfit = canMutateOutfit,
                isSyncActive = isSyncActive,
                actionCoordinator = actionCoordinator,
            )

            OutfitsDetailSubView.BOM_LAYERS -> OutfitsBomDetailContent(
                host = host,
                inv = inv,
                wornWearables = wornWearables,
                selection = selectionState.selectedOutfitsDetail as? OutfitsDetailSelection.BomChannel,
                isConnected = isConnected,
                canMutateOutfit = canMutateOutfit,
                isSyncActive = isSyncActive,
                actionCoordinator = actionCoordinator,
            )
        }
    }
}

@Composable
private fun OutfitsFolderDetailContent(
    host: ViewerHost,
    inv: InventoryState,
    folder: InventoryFolder,
    categoryLabel: String?,
    isReadOnlyStarter: Boolean,
    isConnected: Boolean,
    canMutateOutfit: Boolean,
    onLocalBusyChange: (Boolean) -> Unit,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val folderHydration = rememberDetailFolderHydration(
        host = host,
        folderId = folder.id,
        fallbackErrorMessage = stringResource(ViewerResourceBridge.stringResByName("outfits_load_contents_failed")),
    )

    val items = remember(inv, folder.id) {
        inv.items[folder.id].orEmpty().filter { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
    }
    val isPinned = !isReadOnlyStarter && folder.id in pinnedIds
    val tags = if (isReadOnlyStarter) emptyList() else outfitTagsByFolder[folder.id].orEmpty()
    val itemCountText = if (items.isEmpty() && !folderHydration.isLoaded && (folderHydration.isLoading || folderHydration.errorMessage != null)) {
        "—"
    } else {
        LocaleFormatters.formatInteger(items.size)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            val cs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = folder.name.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_outfit_name"),
                )
                if (categoryLabel != null) {
                    DetailMetadataRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_type")),
                        value = categoryLabel,
                    )
                }
                DetailMetadataRow(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_items")),
                    value = itemCountText,
                )
                if (tags.isNotEmpty()) {
                    ThemedFlowActionRow(
                        horizontalSpacing = densityTokens.listSpacing,
                        verticalSpacing = densityTokens.listSpacing,
                    ) {
                        tags.forEach { tag ->
                            ThemedStatusBadge(
                                label = tag.formatted,
                                tone = StatusBadgeTone.PRIMARY,
                            )
                        }
                    }
                }
                if (items.isNotEmpty()) {
                    var contentsExpanded by remember(folder.id) {
                        mutableStateOf(
                            AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                                sectionId = AppearanceEditorsDeclutterLogic.SECTION_DETAIL_CONTENTS,
                            ),
                        )
                    }
                    ThemedAccordionSection(
                        title = stringResource(
                            ViewerResourceBridge.stringResByName("inventory_properties_sale_contents", "Contents"),
                        ),
                        expanded = contentsExpanded,
                        onToggle = { contentsExpanded = !contentsExpanded },
                        count = items.size,
                        containerModifier = Modifier.testTag("detail_outfit_contents_section"),
                        modifier = Modifier.testTag("detail_outfit_contents_accordion"),
                    ) {
                        items.take(8).forEach { entry ->
                            val resolved = inv.resolveItem(entry)
                            Text(
                                text = resolved.name.ifBlank { entry.name.ifBlank { "—" } },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else if (folderHydration.isLoading) {
                    ThemedHorizontalDivider()
                    SkeletonDetail(modifier = Modifier.fillMaxWidth())
                } else if (folderHydration.errorMessage != null) {
                    val hydrationErrorMessage = folderHydration.errorMessage.orEmpty()
                    ThemedHorizontalDivider()
                    Text(
                        text = hydrationErrorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error,
                        modifier = Modifier.testTag("detail_outfit_hydration_error"),
                    )
                    ThemedButton(
                        onClick = folderHydration.retry,
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_outfit_retry"),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("action_retry")))
                    }
                }
            }
        }

        val overflowActions = if (!isReadOnlyStarter) {
            listOf(
                OutfitsInspectorOverflowAction(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_outfit_action_add")),
                    testTag = "detail_outfit_action_add",
                    enabled = canMutateOutfit,
                    onClick = {
                        if (!canMutateOutfit) return@OutfitsInspectorOverflowAction
                        onLocalBusyChange(true)
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitWearAction(folder.name, replace = false) {
                                    val res = host.session.wearOutfitFolderResult(folder.id, replace = false)
                                    if (res.isSuccess) {
                                        host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                    }
                                    res
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                onLocalBusyChange(false)
                            }
                        }
                    },
                ),
                OutfitsInspectorOverflowAction(
                    label = stringResource(
                        if (isPinned) FeatureInventoryR.string.split_detail_action_unpin else FeatureInventoryR.string.split_detail_action_pin,
                    ),
                    testTag = "detail_outfit_action_pin",
                    onClick = { val _ = host.togglePinnedOutfit(folder.id) },
                ),
                OutfitsInspectorOverflowAction(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_outfit_action_remove")),
                    testTag = "detail_outfit_action_remove",
                    enabled = canMutateOutfit,
                    isDestructive = true,
                    onClick = {
                        if (!canMutateOutfit) return@OutfitsInspectorOverflowAction
                        onLocalBusyChange(true)
                        scope.launch {
                            try {
                                val status = ctx.executeOutfitRemoveAction(
                                    folderName = folder.name,
                                    fallbackSuccess = ctx.getString(
                                        ViewerResourceBridge.stringResByName("outfits_remove_folder_success_fallback"),
                                        folder.name,
                                    ),
                                    fallbackError = ctx.getString(
                                        ViewerResourceBridge.stringResByName("outfits_remove_folder_failed_fallback"),
                                        folder.name,
                                    ),
                                ) {
                                    host.session.removeOutfitFolderResult(folder.id)
                                }
                                actionCoordinator.showOutcome(status.text, isError = status.isError)
                            } finally {
                                onLocalBusyChange(false)
                            }
                        }
                    },
                ),
            )
        } else {
            emptyList()
        }
        OutfitsInspectorActionRow(
            primaryLabel = stringResource(ViewerResourceBridge.stringResByName("split_detail_outfit_action_wear")),
            primaryTestTag = "detail_outfit_action_wear",
            primaryEnabled = canMutateOutfit,
            onPrimaryClick = {
                if (!canMutateOutfit) return@OutfitsInspectorActionRow
                onLocalBusyChange(true)
                scope.launch {
                    try {
                        val status = ctx.executeOutfitWearAction(folder.name, replace = true) {
                            val res = host.session.wearOutfitFolderResult(folder.id, replace = true)
                            if (res.isSuccess) {
                                host.recordOutfitWear(folder.id, fallbackName = folder.name)
                            }
                            res
                        }
                        actionCoordinator.showOutcome(status.text, isError = status.isError)
                    } finally {
                        onLocalBusyChange(false)
                    }
                }
            },
            overflowActions = overflowActions,
            overflowButtonTestTag = "detail_outfit_action_overflow",
            overflowMenuTestTag = "detail_outfit_overflow_menu",
        )
    }
}

@Composable
private fun OutfitsWornDetailContent(
    host: ViewerHost,
    inv: InventoryState,
    outfitsSnapshot: OutfitsInventorySnapshot,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<java.util.UUID>,
    selection: OutfitsDetailSelection?,
    canMutateOutfit: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val attachmentFallbackLabel = stringResource(FeatureInventoryR.string.settings_outfits_appearance_attachment)
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()

    val wornWearablesList = remember(wornWearables) {
        wornWearables.entries
            .sortedBy { it.key.code }
            .flatMap { it.value }
    }
    val wornWearableItemIds = remember(wornWearablesList) {
        wornWearablesList.map { it.itemId }.toSet()
    }
    val selfId = host.session.selfId
    val meObj = remember(selfId, selfAttachmentRevision) {
        selfId?.let { host.session.scene.findByFullId(it) }
    }
    val selfSceneObjects = remember(meObj, selfAttachmentRevision) {
        meObj?.let {
            host.session.scene.bodyAttachmentsOf(it.localId) +
                host.session.scene.wornHudCandidates(it.localId)
        }.orEmpty()
    }
    val wornAttachments = remember(
        outfitsSnapshot.cofItems,
        outfitsSnapshot.linkTargetRevision,
        wornWearableItemIds,
        wornAttachmentIds,
        selfSceneObjects,
        localAttachmentProps,
        meObj,
        attachmentFallbackLabel,
        selfAttachmentRevision,
        activeLocaleTags,
    ) {
        mergeWornAttachments(
            cofItems = outfitsSnapshot.cofItems,
            inv = inv,
            wornWearableItemIds = wornWearableItemIds,
            wornAttachmentIds = wornAttachmentIds,
            sceneObjects = selfSceneObjects,
            objectProperties = localAttachmentProps,
            selfLocalId = meObj?.localId,
            attachmentFallbackLabel = attachmentFallbackLabel,
            isWearableItem = host.session::isWearableItem,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
            pointFallbackNameFormatter = { ptLabel -> ctx.getString(ViewerResourceBridge.stringResByName("world_attachment_point_fallback"), ptLabel) },
        )
    }

    val selectedWearable = remember(selection, wornWearablesList) {
        val target = selection as? OutfitsDetailSelection.WornWearableItem ?: return@remember null
        wornWearablesList.firstOrNull { it.itemId == target.itemId }
    }
    val selectedAttachment = remember(selection, wornAttachments) {
        val target = selection as? OutfitsDetailSelection.WornAttachmentItem ?: return@remember null
        wornAttachments.firstOrNull { it.key == target.attachmentKey }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        when {
            selectedWearable != null -> {
                val slotLabel = stringResource(selectedWearable.wearableType.labelRes())
                val displayName = selectedWearable.name.ifBlank { slotLabel }
                val slotLayers = wornWearables[selectedWearable.wearableType].orEmpty()
                val layerIndex = slotLayers.indexOfFirst { it.itemId == selectedWearable.itemId }
                val slotDetail = when {
                    selectedWearable.isMandatoryBodyPart ->
                        stringResource(FeatureInventoryR.string.outfits_worn_required_body_part, slotLabel)

                    slotLayers.size > 1 && layerIndex >= 0 ->
                        stringResource(FeatureInventoryR.string.outfits_worn_layer, slotLabel, layerIndex + 1)

                    else -> slotLabel
                }
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_outfit_worn_wearable"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("detail_outfit_name"),
                        )
                        DetailMetadataRow(
                            label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_type")),
                            value = slotDetail,
                        )
                    }
                }
                OutfitsInspectorActionRow(
                    primaryLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_edit")),
                    primaryTestTag = "detail_worn_action_edit",
                    primaryEnabled = true,
                    onPrimaryClick = { host.requestWearableEdit(selectedWearable.wearableType, selectedWearable.itemId) },
                    overflowActions = listOf(
                        OutfitsInspectorOverflowAction(
                            label = stringResource(ViewerResourceBridge.stringResByName("inventory_action_find_original")),
                            testTag = "detail_worn_action_find_original",
                            onClick = { host.requestInventoryReveal(selectedWearable.itemId, fallbackName = displayName) },
                        ),
                        OutfitsInspectorOverflowAction(
                            label = stringResource(FeatureInventoryR.string.social_info_take_off),
                            testTag = "detail_worn_action_take_off",
                            enabled = canMutateOutfit && !selectedWearable.isMandatoryBodyPart,
                            isDestructive = true,
                            onClick = {
                                if (!canMutateOutfit || selectedWearable.isMandatoryBodyPart) return@OutfitsInspectorOverflowAction
                                val res = host.session.takeOffWearableItemResult(selectedWearable.itemId)
                                val msg = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_took_off"), displayName)
                                }
                                actionCoordinator.showOutcome(msg, isError = !res.isSuccess)
                            },
                        ),
                    ),
                    overflowButtonTestTag = "detail_worn_action_overflow",
                    overflowMenuTestTag = "detail_worn_overflow_menu",
                )
            }

            selectedAttachment != null -> {
                OutfitsWornAttachmentDetailSection(
                    host = host,
                    inv = inv,
                    wornAttachmentIds = wornAttachmentIds,
                    selectedAttachment = selectedAttachment,
                    meObj = meObj,
                    selfAttachmentRevision = selfAttachmentRevision,
                    rlvaEnabled = rlvaEnabled,
                    rlvaRestrictions = rlvaRestrictions,
                    attachmentFallbackLabel = attachmentFallbackLabel,
                    activeLocaleTags = activeLocaleTags,
                    canMutateOutfit = canMutateOutfit,
                    actionCoordinator = actionCoordinator,
                )
            }

            else -> {
                val activeBaseFolder = outfitsSnapshot.activeBaseOutfitId?.let { inv.folders[it] }
                val activeOutfitTitle = activeBaseFolder?.name?.takeIf { it.isNotBlank() }
                    ?: stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_worn"))
                val occupancySnapshot = remember(
                    outfitsSnapshot.cofItems,
                    outfitsSnapshot.linkTargetRevision,
                    wornAttachmentIds,
                    selfAttachmentRevision,
                    meObj,
                ) {
                    host.session.attachmentOccupancySnapshot()
                }
                val totalWorn = wornWearablesList.size + wornAttachments.size
                val wornPreviewNames = remember(wornWearablesList, wornAttachments) {
                    (wornWearablesList.map { it.name } + wornAttachments.map { it.name })
                        .filter { it.isNotBlank() }
                        .take(8)
                }
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("detail_outfit_worn_summary"),
                ) {
                    val cs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Text(
                            text = activeOutfitTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("detail_outfit_name"),
                        )
                        DetailMetadataRow(
                            label = stringResource(FeatureInventoryR.string.split_detail_label_worn),
                            value = LocaleFormatters.formatInteger(totalWorn),
                        )
                        DetailMetadataRow(
                            label = stringResource(FeatureInventoryR.string.bom_layer_cat_attachments),
                            value = "${LocaleFormatters.formatInteger(occupancySnapshot.totalWorn)} / ${LocaleFormatters.formatInteger(occupancySnapshot.maxAttachments)}",
                        )
                        if (wornPreviewNames.isNotEmpty()) {
                            var wornContentsExpanded by remember(activeBaseFolder?.id) {
                                mutableStateOf(
                                    AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                                        sectionId = AppearanceEditorsDeclutterLogic.SECTION_DETAIL_CONTENTS,
                                    ),
                                )
                            }
                            ThemedAccordionSection(
                                title = stringResource(
                                    ViewerResourceBridge.stringResByName("inventory_properties_sale_contents", "Contents"),
                                ),
                                expanded = wornContentsExpanded,
                                onToggle = { wornContentsExpanded = !wornContentsExpanded },
                                count = totalWorn,
                                containerModifier = Modifier.testTag("detail_worn_contents_section"),
                                modifier = Modifier.testTag("detail_worn_contents_accordion"),
                            ) {
                                wornPreviewNames.forEach { name ->
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutfitsFavoritesDetailContent(
    host: ViewerHost,
    inv: InventoryState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<java.util.UUID>,
    selection: OutfitsDetailSelection.FavoriteWearable?,
    canMutateOutfit: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
    attachConflictCoordinator: AttachmentConflictCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val snapshot by host.session.favoriteWearablesSnapshot.collectAsStateWithLifecycle()
    val wornWearableByTargetId = remember(wornWearables) {
        val map = LinkedHashMap<java.util.UUID, WornWearable>()
        for (list in wornWearables.values) {
            for (worn in list) {
                map[worn.itemId] = worn
            }
        }
        map
    }
    val selectedEntry = remember(selection, snapshot.entries) {
        val linkId = selection?.linkItemId ?: return@remember null
        snapshot.entries.firstOrNull { it.linkItem.id == linkId }
    }

    if (selectedEntry == null) {
        val wornFavoritesCount = remember(snapshot.entries, wornWearableByTargetId, wornAttachmentIds) {
            snapshot.entries.count { entry ->
                !entry.isBroken && (
                    entry.targetItemId in wornWearableByTargetId ||
                        entry.linkItem.id in wornWearableByTargetId ||
                        entry.targetItemId in wornAttachmentIds ||
                        entry.linkItem.id in wornAttachmentIds
                    )
            }
        }
        DetailEmptySummaryCard(
            message = stringResource(FeatureInventoryR.string.outfits_favorites_empty_body),
            metrics = listOf(
                stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_favorites")) to LocaleFormatters.formatInteger(snapshot.entries.size),
                stringResource(FeatureInventoryR.string.split_detail_label_worn) to LocaleFormatters.formatInteger(wornFavoritesCount),
                stringResource(FeatureInventoryR.string.split_detail_label_folders) to LocaleFormatters.formatInteger(snapshot.subfolders.size),
            ),
            modifier = Modifier.testTag("detail_outfit_favorites_summary"),
        )
        return
    }

    val wornEntry = wornWearableByTargetId[selectedEntry.targetItemId]
        ?: wornWearableByTargetId[selectedEntry.linkItem.id]
    val isAttached = selectedEntry.targetItemId in wornAttachmentIds || selectedEntry.linkItem.id in wornAttachmentIds
    val isWorn = !selectedEntry.isBroken && (wornEntry != null || isAttached)
    val wearableType = remember(selectedEntry, inv, wornEntry) {
        if (selectedEntry.isBroken || selectedEntry.isAttachment) {
            null
        } else {
            wornEntry?.wearableType ?: selectedEntry.resolvedItem?.let { inv.resolveWearableType(it) }
        }
    }
    val typeSummary = when {
        selectedEntry.isBroken -> stringResource(FeatureInventoryR.string.outfits_favorites_broken_subtitle)

        selectedEntry.isAttachment -> stringResource(FeatureInventoryR.string.outfits_favorites_type_attachment)

        wearableType != null -> stringResource(wearableType.labelRes())

        selectedEntry.effectiveAssetType == InventoryActionLogic.ASSET_BODY_PART ->
            stringResource(FeatureInventoryR.string.outfits_favorites_type_body_part)

        else -> stringResource(FeatureInventoryR.string.outfits_favorites_type_clothing)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("detail_outfit_favorite_item"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = selectedEntry.displayName.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_outfit_name"),
                )
                if (selectedEntry.isBroken) {
                    ThemedStatusBadge(
                        label = stringResource(FeatureInventoryR.string.outfits_favorites_badge_broken),
                        tone = StatusBadgeTone.ERROR,
                    )
                } else if (isWorn) {
                    ThemedStatusBadge(
                        label = stringResource(FeatureInventoryR.string.outfits_favorites_badge_worn),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
                DetailMetadataRow(
                    label = stringResource(ViewerResourceBridge.stringResByName("split_detail_label_type")),
                    value = typeSummary,
                )
            }
        }

        if (!selectedEntry.isBroken) {
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = densityTokens.listSpacing,
                verticalSpacing = densityTokens.listSpacing,
            ) {
                when {
                    isWorn && isAttached -> {
                        ThemedButton(
                            onClick = {
                                if (!canMutateOutfit) return@ThemedButton
                                val pointName = host.session.resolveAttachmentPointName(selectedEntry.targetItemId).orEmpty()
                                val res = host.session.detachInventoryItemResult(selectedEntry.targetItemId, pointName)
                                val formatted = formatFavoriteWearableOutfitResult(
                                    ctx,
                                    res,
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_detached"), selectedEntry.displayName),
                                )
                                actionCoordinator.showOutcome(formatted.text, isError = formatted.isError)
                            },
                            enabled = canMutateOutfit,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_favorite_action_detach"),
                        ) {
                            Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_detach))
                        }
                    }

                    isWorn -> {
                        val canTakeOff = wearableType == null || !wearableType.isBodyPart
                        if (canTakeOff) {
                            ThemedButton(
                                onClick = {
                                    if (!canMutateOutfit) return@ThemedButton
                                    val idToTakeOff = wornEntry?.itemId ?: selectedEntry.targetItemId
                                    val res = host.session.takeOffWearableItemResult(idToTakeOff)
                                    val formatted = formatFavoriteWearableOutfitResult(
                                        ctx,
                                        res,
                                        ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_took_off"), selectedEntry.displayName),
                                    )
                                    actionCoordinator.showOutcome(formatted.text, isError = formatted.isError)
                                },
                                enabled = canMutateOutfit,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("detail_favorite_action_take_off"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_take_off))
                            }
                        }
                    }

                    selectedEntry.isAttachment -> {
                        ThemedButton(
                            onClick = {
                                if (!canMutateOutfit) return@ThemedButton
                                val target = selectedEntry.resolvedItem ?: selectedEntry.linkItem
                                attachConflictCoordinator.attachItem(
                                    item = target,
                                    add = true,
                                    displayName = selectedEntry.displayName,
                                )
                            },
                            enabled = canMutateOutfit,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_favorite_action_attach"),
                        ) {
                            Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_attach))
                        }
                    }

                    else -> {
                        ThemedButton(
                            onClick = {
                                if (!canMutateOutfit) return@ThemedButton
                                val target = selectedEntry.resolvedItem ?: selectedEntry.linkItem
                                val res = host.session.wearItemResult(target, replace = true)
                                val formatted = formatFavoriteWearableOutfitResult(
                                    ctx,
                                    res,
                                    ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_wearing"), selectedEntry.displayName),
                                )
                                actionCoordinator.showOutcome(formatted.text, isError = formatted.isError)
                            },
                            enabled = canMutateOutfit,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("detail_favorite_action_wear"),
                        ) {
                            Text(stringResource(FeatureInventoryR.string.outfits_favorites_action_wear))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OutfitsAppearanceDetailContent(
    host: ViewerHost,
    inv: InventoryState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    selection: OutfitsDetailSelection.AppearanceSlot?,
    isConnected: Boolean,
    canMutateOutfit: Boolean,
    isSyncActive: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val editorState by host.appearanceDraft.state.collectAsStateWithLifecycle()
    val slot = selection?.wearableType ?: WearableType.SHAPE
    val slotLayers = wornWearables[slot].orEmpty()
    val wornEntry = selection?.itemId?.let { targetId ->
        slotLayers.firstOrNull { it.itemId == targetId }
    } ?: slotLayers.lastOrNull()
    val slotLabel = stringResource(slot.labelRes())
    val wornName = wornEntry?.name?.takeIf { it.isNotBlank() }
        ?: selection?.itemId?.let { inv.findItem(it)?.name?.takeIf { name -> name.isNotBlank() } }
        ?: slotLabel
    val isDirty = editorState.isSlotDirty(slot, wornEntry?.itemId)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("detail_outfit_appearance_slot"),
        ) {
            val cs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = slotLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_outfit_name"),
                )
                DetailMetadataRow(
                    label = stringResource(FeatureInventoryR.string.split_detail_label_worn),
                    value = wornName,
                )
                DetailMetadataRow(
                    label = stringResource(FeatureInventoryR.string.settings_outfits_appearance_layers_header),
                    value = LocaleFormatters.formatInteger(slotLayers.size),
                )
                if (isDirty) {
                    ThemedStatusBadge(
                        label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_compare_inactive_state")),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_shape_subtitle")),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }

        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
        ) {
            ThemedButton(
                onClick = {
                    triggerOutfitsInspectorRebake(
                        host = host,
                        ctx = ctx,
                        isConnected = isConnected,
                        canMutateOutfit = canMutateOutfit,
                        isSyncActive = isSyncActive,
                        actionCoordinator = actionCoordinator,
                    )
                },
                enabled = isConnected && canMutateOutfit && !isSyncActive,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_outfit_action_rebake"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfit_bom_dialogs_rebake")))
            }
        }
    }
}

@Composable
private fun OutfitsBomDetailContent(
    host: ViewerHost,
    inv: InventoryState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    selection: OutfitsDetailSelection.BomChannel?,
    isConnected: Boolean,
    canMutateOutfit: Boolean,
    isSyncActive: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val materialRevision by host.materials.completionRevision.collectAsStateWithLifecycle()
    val meshDecodeRevision by host.meshes.decodeCompletionRevision.collectAsStateWithLifecycle()
    val activeBomBindings by host.session.localTextures.activeBomBindings.collectAsStateWithLifecycle()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()

    val cofId = host.session.currentOutfitFolderId()
    val cofItems = cofId?.let { inv.items[it] }.orEmpty()
    val selfId = host.session.selfId
    val meObj = remember(selfId, selfAttachmentRevision, appearanceRevision) {
        selfId?.let { host.session.scene.findByFullId(it) }
    }
    val selfAttachments = remember(meObj, selfAttachmentRevision, appearanceRevision) {
        meObj?.let { host.session.scene.bodyAttachmentsOf(it.localId) }.orEmpty()
    }
    val appearanceState = remember(selfId, appearanceRevision) {
        selfId?.let { host.session.scene.avatarAppearance(it) }
    }
    val hiddenClassicSlots = remember(selfAttachments, selfAttachmentRevision, materialRevision, meshDecodeRevision) {
        resolveBomHiddenClassicSlots(
            attachments = selfAttachments,
            scene = host.session.scene,
            materials = host.materials,
            meshes = host.meshes,
        )
    }
    val mergedLayers = remember(wornWearables, cofItems, inv, activeLocaleTags) {
        BomLayerManagerLogic.mergeWornLayers(
            liveMap = wornWearables,
            cofItems = cofItems,
            inv = inv,
            resolveSlot = host.session::resolveWearableSlot,
            isWearable = host.session::isWearableItem,
            slotLabelResolver = { slot -> ctx.getString(slot.labelRes()) },
        )
    }
    val localBomOverrides = remember(activeBomBindings) {
        activeBomBindings.associate { it.bakedSlot to it.localTextureId }
    }
    val bomDiagnostics = remember(mergedLayers, appearanceState, meObj, selfAttachments, hiddenClassicSlots, localBomOverrides) {
        BomLayerManagerLogic.buildBomDiagnostics(
            wornLayers = mergedLayers,
            appearanceState = appearanceState,
            avatarObjectTextures = meObj?.textures,
            selfAttachments = selfAttachments,
            hiddenClassicSlotsOverride = hiddenClassicSlots,
            localBomOverrides = localBomOverrides,
        )
    }
    val selectedChannelDiag = remember(bomDiagnostics, selection) {
        val bakedSlot = selection?.bakedSlot ?: return@remember null
        bomDiagnostics.firstOrNull { it.spec.bakedSlot == bakedSlot }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        if (selectedChannelDiag != null) {
            val channelLabel = bomChannelShortLabel(ctx, selectedChannelDiag.spec.bakedSlot)
                ?: selectedChannelDiag.spec.label
            val compositeText = if (selectedChannelDiag.contributingLayers.isEmpty()) {
                stringResource(FeatureInventoryR.string.bom_layer_channel_composite_none)
            } else {
                stringResource(
                    FeatureInventoryR.string.bom_layer_channel_composite_stack,
                    selectedChannelDiag.contributingLayers.joinToString(" → ") { it.name },
                )
            }
            val bakedTextureText = selectedChannelDiag.resolvedTextureId?.let { texId ->
                stringResource(FeatureInventoryR.string.bom_layer_channel_baked_texture, texId.toString().take(8))
            } ?: stringResource(FeatureInventoryR.string.bom_layer_channel_baked_texture_pending)

            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_outfit_bom_channel"),
            ) {
                val cs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = channelLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_outfit_name"),
                    )
                    ThemedStatusBadge(
                        label = stringResource(
                            if (selectedChannelDiag.isHiddenClassic) {
                                FeatureInventoryR.string.bom_layer_channel_mesh_active
                            } else {
                                FeatureInventoryR.string.bom_layer_channel_no_mesh_bound
                            },
                        ),
                        tone = if (selectedChannelDiag.isHiddenClassic) StatusBadgeTone.PRIMARY else StatusBadgeTone.NEUTRAL,
                    )
                    Text(
                        text = bakedTextureText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = compositeText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else {
            val bomLayerCount = remember(mergedLayers) { mergedLayers.count { it.wearableType.isBomLayer } }
            val activeBomChannelCount = remember(bomDiagnostics) { bomDiagnostics.count { it.isHiddenClassic } }
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_outfit_bom_summary"),
            ) {
                val cs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.bom_layer_manager_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_outfit_name"),
                    )
                    Text(
                        text = stringResource(FeatureInventoryR.string.bom_layer_channels_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedHorizontalDivider()
                    DetailMetadataRow(
                        label = stringResource(FeatureInventoryR.string.bom_layer_cat_bom),
                        value = LocaleFormatters.formatInteger(bomLayerCount),
                    )
                    DetailMetadataRow(
                        label = stringResource(FeatureInventoryR.string.bom_layer_channels_title),
                        value = LocaleFormatters.formatInteger(activeBomChannelCount),
                    )
                }
            }
        }

        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
        ) {
            ThemedButton(
                onClick = {
                    triggerOutfitsInspectorRebake(
                        host = host,
                        ctx = ctx,
                        isConnected = isConnected,
                        canMutateOutfit = canMutateOutfit,
                        isSyncActive = isSyncActive,
                        actionCoordinator = actionCoordinator,
                    )
                },
                enabled = isConnected && canMutateOutfit && !isSyncActive,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_outfit_action_rebake"),
            ) {
                Text(stringResource(FeatureInventoryR.string.bom_layer_rebake_bom))
            }
        }
    }
}

private data class OutfitsInspectorOverflowAction(
    val label: String,
    val testTag: String,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val contentDescription: String? = null,
    val onClick: () -> Unit,
)

@Composable
private fun OutfitsWornAttachmentDetailSection(
    host: ViewerHost,
    inv: InventoryState,
    wornAttachmentIds: Set<java.util.UUID>,
    selectedAttachment: MergedWornAttachment,
    meObj: SimObject?,
    selfAttachmentRevision: Long,
    rlvaEnabled: Boolean,
    rlvaRestrictions: List<RlvaRestriction>,
    attachmentFallbackLabel: String,
    activeLocaleTags: String,
    canMutateOutfit: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var pendingDropHudTarget by remember(selectedAttachment.key) {
        mutableStateOf<Pair<MergedWornAttachment, String>?>(null)
    }
    val resolvedSlotLabel = remember(selectedAttachment, attachmentFallbackLabel, selfAttachmentRevision, meObj, activeLocaleTags) {
        resolveMergedWornAttachmentLabel(
            entry = selectedAttachment,
            scene = host.session.scene,
            fallback = attachmentFallbackLabel,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObj?.localId,
            pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
        )
    }
    val resolvedPointId = remember(selectedAttachment, selfAttachmentRevision, meObj) {
        resolveWornAttachmentPointId(
            entry = selectedAttachment,
            scene = host.session.scene,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObj?.localId,
        )
    }
    val resolvedPointName = remember(resolvedPointId) {
        if (resolvedPointId > 0) {
            AttachmentPoints.ALL.firstOrNull { it.first == resolvedPointId }?.second?.lowercase().orEmpty()
        } else {
            ""
        }
    }
    val liveLocalId = remember(selectedAttachment, selfAttachmentRevision, meObj) {
        resolveLiveWornAttachmentLocalId(
            entry = selectedAttachment,
            scene = host.session.scene,
            ownerLocalId = meObj?.localId,
        )
    }
    val isHud = remember(selectedAttachment, selfAttachmentRevision, meObj) {
        isWornHudAttachment(
            entry = selectedAttachment,
            scene = host.session.scene,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObj?.localId,
        )
    }
    val policy = remember(
        selectedAttachment,
        liveLocalId,
        isHud,
        resolvedPointName,
        canMutateOutfit,
        rlvaEnabled,
        rlvaRestrictions,
        wornAttachmentIds,
        selfAttachmentRevision,
        activeLocaleTags,
    ) {
        evaluateWornAttachmentActionPolicyForMergedEntry(
            session = host.session,
            inv = inv,
            ctx = ctx,
            entry = selectedAttachment,
            liveLocalId = liveLocalId,
            isHud = isHud,
            resolvedPointName = resolvedPointName,
            canMutateOutfit = canMutateOutfit,
            rlvaEnabled = rlvaEnabled,
        )
    }
    val gateState = rememberWornAttachmentRlvaGateState(
        session = host.session,
        context = ctx,
        canMutate = canMutateOutfit,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        wornAttachmentIds = wornAttachmentIds,
        selfAttachmentRevision = selfAttachmentRevision,
        activeLocaleTags = activeLocaleTags,
        liveLocalId = liveLocalId,
        detachItemId = selectedAttachment.detachItemId,
        isTemporary = selectedAttachment.isTemporary,
        resolvedPointName = resolvedPointName,
        hasDetachTarget = selectedAttachment.detachItemId != null || liveLocalId != null || selectedAttachment.localId != null,
    )
    val effectiveDetachBlockReason = gateState.detachBlockReason ?: policy.detachBlockReason
    val effectiveCanDetach = policy.canDetach && gateState.canDetach
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("detail_outfit_worn_attachment"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Text(
                text = selectedAttachment.name.ifBlank { attachmentFallbackLabel },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("detail_outfit_name"),
            )
            if (isHud || selectedAttachment.isTemporary) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isHud) {
                        ThemedStatusBadge(
                            label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_hud_badge")),
                            tone = StatusBadgeTone.PRIMARY,
                            modifier = Modifier.testTag("detail_outfit_worn_hud_badge"),
                        )
                    }
                    if (selectedAttachment.isTemporary) {
                        TemporaryAttachmentBadge(
                            modifier = Modifier.testTag("detail_outfit_worn_temp_badge"),
                        )
                    }
                }
            }
            DetailMetadataRow(
                label = stringResource(FeatureInventoryR.string.settings_outfits_appearance_attachment),
                value = resolvedSlotLabel,
            )
            val cs = MaterialTheme.colorScheme
            if (effectiveDetachBlockReason != null) {
                Text(
                    text = effectiveDetachBlockReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("detail_worn_rlva_lock_reason"),
                )
            } else if (policy.dropDisabledReason != null) {
                Text(
                    text = policy.dropDisabledReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("detail_worn_drop_disabled_reason"),
                )
            }
            if (liveLocalId != null && gateState.touchBlockReason != null && gateState.touchBlockReason != effectiveDetachBlockReason) {
                Text(
                    text = gateState.touchBlockReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("detail_worn_touch_lock_reason"),
                )
            }
        }
    }
    val performDetach: () -> Unit = {
        if (effectiveCanDetach) {
            val detachId = selectedAttachment.detachItemId
            val res = when {
                selectedAttachment.isTemporary && liveLocalId != null ->
                    host.session.detachWornObjectResult(liveLocalId, resolvedPointName)

                detachId != null -> {
                    val pointName = resolvedPointName.ifEmpty {
                        host.session.resolveAttachmentPointName(detachId).orEmpty()
                    }
                    host.session.detachInventoryItemResult(detachId, pointName)
                }

                liveLocalId != null ->
                    host.session.detachWornObjectResult(liveLocalId, resolvedPointName)

                else -> null
            }
            if (res != null) {
                val msg = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                    ctx.getString(
                        ViewerResourceBridge.stringResByName("outfits_item_detached"),
                        LocaleFormatters.isolateBidi(selectedAttachment.name),
                    )
                }
                actionCoordinator.showOutcome(msg, isError = !res.isSuccess)
            }
        }
    }
    val performDrop: (MergedWornAttachment, String) -> Unit = { entry, pointNameArg ->
        val currentLocalId = entry.localId ?: resolveLiveWornAttachmentLocalId(
            entry = entry,
            scene = host.session.scene,
            ownerLocalId = meObj?.localId,
        )
        val detachId = entry.detachItemId
        val res = when {
            currentLocalId != null ->
                host.session.dropWornObjectResult(currentLocalId, pointNameArg)

            detachId != null -> {
                val pointName = pointNameArg.ifEmpty {
                    host.session.resolveAttachmentPointName(detachId).orEmpty()
                }
                host.session.dropInventoryItemResult(detachId, pointName)
            }

            else -> null
        }
        if (res != null) {
            val msg = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                ctx.getString(
                    ViewerResourceBridge.stringResByName("world_hud_status_drop_requested", "Drop requested for %1\$s."),
                    LocaleFormatters.isolateBidi(entry.name),
                )
            }
            actionCoordinator.showOutcome(msg, isError = !res.isSuccess)
        }
    }
    val revealAction = resolveWornAttachmentRevealItemId(selectedAttachment)?.let { revealId ->
        OutfitsInspectorOverflowAction(
            label = stringResource(ViewerResourceBridge.stringResByName("inventory_action_find_original")),
            testTag = "detail_worn_action_find_original",
            onClick = { host.requestInventoryReveal(revealId, fallbackName = selectedAttachment.name) },
        )
    }
    val dropAction = if (policy.showDrop) {
        OutfitsInspectorOverflowAction(
            label = stringResource(ViewerResourceBridge.stringResByName("world_hud_action_drop", "Drop")),
            testTag = "detail_worn_action_drop",
            enabled = policy.canDrop,
            onClick = {
                if (!policy.canDrop) return@OutfitsInspectorOverflowAction
                if (policy.requiresDropHudConfirm) {
                    pendingDropHudTarget = selectedAttachment to resolvedPointName
                } else {
                    performDrop(selectedAttachment, resolvedPointName)
                }
            },
        )
    } else {
        null
    }
    val touchLabel = stringResource(FeatureInventoryR.string.outfits_worn_attachment_touch)
    val detachLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_detach"))
    val touchContentDescription = gateState.touchBlockReason?.let { reason -> "$touchLabel ($reason)" }
    val detachContentDescription = effectiveDetachBlockReason?.let { reason -> "$detachLabel ($reason)" }
    if (liveLocalId != null) {
        OutfitsInspectorActionRow(
            primaryLabel = touchLabel,
            primaryTestTag = "detail_worn_action_touch",
            primaryEnabled = gateState.canTouch,
            primaryContentDescription = touchContentDescription,
            onPrimaryClick = {
                if (!gateState.canTouch) return@OutfitsInspectorActionRow
                val outcome = executeWornAttachmentTouch(
                    session = host.session,
                    context = ctx,
                    attachmentName = selectedAttachment.name,
                    localId = liveLocalId,
                )
                actionCoordinator.showOutcome(
                    outcome.text,
                    isError = outcome.isError,
                )
            },
            overflowActions = listOfNotNull(
                revealAction,
                dropAction,
                OutfitsInspectorOverflowAction(
                    label = detachLabel,
                    testTag = "detail_worn_action_detach",
                    enabled = effectiveCanDetach,
                    isDestructive = true,
                    contentDescription = detachContentDescription,
                    onClick = performDetach,
                ),
            ),
            overflowButtonTestTag = "detail_worn_action_overflow",
            overflowMenuTestTag = "detail_worn_overflow_menu",
        )
    } else {
        OutfitsInspectorActionRow(
            primaryLabel = detachLabel,
            primaryTestTag = "detail_worn_action_detach",
            primaryEnabled = effectiveCanDetach,
            primaryContentDescription = detachContentDescription,
            onPrimaryClick = performDetach,
            overflowActions = listOfNotNull(
                revealAction,
                dropAction,
            ),
            overflowButtonTestTag = "detail_worn_action_overflow",
            overflowMenuTestTag = "detail_worn_overflow_menu",
        )
    }
    pendingDropHudTarget?.let { (hudEntry, hudPointName) ->
        val pendingHudLiveLocalId = remember(hudEntry, selfAttachmentRevision, meObj) {
            resolveLiveWornAttachmentLocalId(hudEntry, host.session.scene, meObj?.localId)
        }
        val pendingPolicy = remember(
            hudEntry,
            pendingHudLiveLocalId,
            hudPointName,
            canMutateOutfit,
            rlvaEnabled,
            rlvaRestrictions,
            wornAttachmentIds,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            evaluateWornAttachmentActionPolicyForMergedEntry(
                session = host.session,
                inv = inv,
                ctx = ctx,
                entry = hudEntry,
                liveLocalId = pendingHudLiveLocalId,
                isHud = true,
                resolvedPointName = hudPointName,
                canMutateOutfit = canMutateOutfit,
                rlvaEnabled = rlvaEnabled,
            )
        }
        DropHudConfirmDialog(
            hudName = hudEntry.name,
            confirmEnabled = pendingPolicy.canDrop,
            confirmTestTag = "detail_worn_drop_hud_confirm",
            cancelTestTag = "detail_worn_drop_hud_cancel",
            onConfirm = {
                val freshLocalId = resolveLiveWornAttachmentLocalId(hudEntry, host.session.scene, meObj?.localId)
                val freshPolicy = evaluateWornAttachmentActionPolicyForMergedEntry(
                    session = host.session,
                    inv = inv,
                    ctx = ctx,
                    entry = hudEntry,
                    liveLocalId = freshLocalId,
                    isHud = true,
                    resolvedPointName = hudPointName,
                    canMutateOutfit = canMutateOutfit,
                    rlvaEnabled = rlvaEnabled,
                )
                pendingDropHudTarget = null
                if (freshPolicy.canDrop) {
                    performDrop(hudEntry, hudPointName)
                }
            },
            onDismiss = { pendingDropHudTarget = null },
        )
    }
}

@Composable
private fun OutfitsInspectorActionRow(
    primaryLabel: String,
    primaryTestTag: String,
    primaryEnabled: Boolean,
    onPrimaryClick: () -> Unit,
    overflowActions: List<OutfitsInspectorOverflowAction>,
    overflowButtonTestTag: String,
    overflowMenuTestTag: String,
    primaryContentDescription: String? = null,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var overflowExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedButton(
            onClick = onPrimaryClick,
            enabled = primaryEnabled,
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .let { mod ->
                    if (primaryContentDescription != null) {
                        mod.semantics { contentDescription = primaryContentDescription }
                    } else {
                        mod
                    }
                }
                .testTag(primaryTestTag),
        ) {
            Text(primaryLabel)
        }
        if (overflowActions.isNotEmpty()) {
            Box {
                ThemedIconButton(
                    onClick = { overflowExpanded = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(overflowButtonTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.MoreVertical,
                        contentDescription = stringResource(UiComponentsR.string.outfits_action_more),
                    )
                }
                ThemedDropdownMenu(
                    expanded = overflowExpanded,
                    onDismissRequest = { overflowExpanded = false },
                    modifier = Modifier.testTag(overflowMenuTestTag),
                ) {
                    val cs = MaterialTheme.colorScheme
                    overflowActions.forEach { action ->
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = action.label,
                                    color = if (action.isDestructive) cs.error else cs.onSurface,
                                )
                            },
                            enabled = action.enabled,
                            onClick = {
                                overflowExpanded = false
                                action.onClick()
                            },
                            modifier = Modifier
                                .let { mod ->
                                    val cd = action.contentDescription
                                    if (cd != null) {
                                        mod.semantics { contentDescription = cd }
                                    } else {
                                        mod
                                    }
                                }
                                .testTag(action.testTag),
                        )
                    }
                }
            }
        }
    }
}

private fun triggerOutfitsInspectorRebake(
    host: ViewerHost,
    ctx: Context,
    isConnected: Boolean,
    canMutateOutfit: Boolean,
    isSyncActive: Boolean,
    actionCoordinator: DetailInspectorActionCoordinator,
) {
    if (!isConnected || !canMutateOutfit || isSyncActive) return
    val fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("bom_layer_error_rebake_unavailable"))
    val error = executeRebakeAction(
        isConnected = isConnected,
        disconnectedError = ctx.getString(FeatureInventoryR.string.settings_outfits_error_not_connected_grid),
        fallbackError = fallbackError,
        context = ctx,
    ) {
        host.session.rebakeAvatarTextures()
    }
    if (error != null) {
        actionCoordinator.showError(error)
        return
    }
    val latestSync = host.session.appearanceSyncState.value
    if (latestSync is AppearanceSyncState.Failed) {
        val syncError = latestSync.formatLocalized(ctx).takeIf { it.isNotBlank() } ?: fallbackError
        actionCoordinator.showError(syncError)
        return
    }
    actionCoordinator.showOutcome(
        ctx.getString(ViewerResourceBridge.stringResByName("phototools_avatar_rebake_sent")),
        isError = false,
    )
}
