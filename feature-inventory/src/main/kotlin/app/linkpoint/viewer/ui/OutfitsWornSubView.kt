package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import kotlinx.coroutines.CancellationException
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun OutfitsWornSubView(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    searchQuery: String,
    loading: Boolean,
    onStatus: (OutfitStatusMessage) -> Unit,
    onRequestRemoveAllClothes: () -> Unit,
    onRebakeAction: () -> Unit,
    showStarterOnboardingBanner: Boolean,
    onOpenStartersSubView: () -> Unit,
    onDismissStarterBanner: () -> Unit,
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onWornSubViewComposed()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || host.session.rlva.canRez() }
    val rendererSelfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    val selectedWornWearableId = (splitSelection?.selectedOutfitsDetail as? OutfitsDetailSelection.WornWearableItem)?.itemId
    val selectedWornAttachmentKey = (splitSelection?.selectedOutfitsDetail as? OutfitsDetailSelection.WornAttachmentItem)?.attachmentKey
    var sortWornByArc by rememberSaveable { mutableStateOf(false) }
    var attachmentsViewMode by rememberSaveable { mutableStateOf(WornAttachmentsViewMode.LIST) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    var manualSectionOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var actionSheetAttachmentKey by remember { mutableStateOf<String?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
    var attachPickerInitialFilter by remember { mutableStateOf(AttachmentPointFilter.ALL) }
    var pendingAttachConflict by remember { mutableStateOf<AttachConflictPreview?>(null) }
    var pendingDropHudTarget by remember { mutableStateOf<Pair<MergedWornAttachment, String>?>(null) }
    val attachmentFallbackLabel = stringResource(FeatureInventoryR.string.settings_outfits_appearance_attachment)

    val cofId = outfitsSnapshot.cofId
    val wornItems = outfitsSnapshot.cofItems
    val wornWearablesList =
        remember(wornWearables) {
            wornWearables.entries
                .sortedBy { it.key.code }
                .flatMap { it.value }
        }
    val wornWearableItemIds =
        remember(wornWearablesList) {
            wornWearablesList.map { it.itemId }.toSet()
        }
    val selfId = host.session.selfId
    val selfComplexity =
        remember(rendererSelfComplexity, selfAttachmentRevision, maxAvatarComplexity, localAttachmentProps, selfId) {
            host.resolveSelfAvatarComplexity(
                rendererReport = rendererSelfComplexity,
                localAttachmentProps = localAttachmentProps,
            )
        }
    val meObj =
        remember(selfId, selfAttachmentRevision) {
            selfId?.let { host.session.scene.findByFullId(it) }
        }
    val selfSceneObjects =
        remember(meObj, selfAttachmentRevision) {
            meObj?.let {
                host.session.scene.bodyAttachmentsOf(it.localId) +
                    host.session.scene.wornHudCandidates(it.localId)
            }.orEmpty()
        }
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val wornAttachments =
        remember(
            wornItems,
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
                cofItems = wornItems,
                inv = host.session.inventory.value,
                wornWearableItemIds = wornWearableItemIds,
                wornAttachmentIds = wornAttachmentIds,
                sceneObjects = selfSceneObjects,
                objectProperties = localAttachmentProps,
                selfLocalId = meObj?.localId,
                attachmentFallbackLabel = attachmentFallbackLabel,
                isWearableItem = host.session::isWearableItem,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                pointFallbackNameFormatter = { ptLabel -> ctx.getString(ViewerResourceBridge.stringResByName("world_attachment_point_fallback", "%1\$s Attachment"), ptLabel) },
            )
        }
    val totalCurrentlyWorn = wornWearablesList.size + wornAttachments.size
    val occupancySnapshot =
        remember(
            wornItems,
            outfitsSnapshot.linkTargetRevision,
            wornAttachmentIds,
            selfAttachmentRevision,
            meObj,
        ) {
            host.session.attachmentOccupancySnapshot()
        }
    val filteredWornWearables =
        remember(wornWearablesList, searchQuery) {
            InventoryActionLogic.filterWornWearables(wornWearablesList, searchQuery)
        }
    val filteredWornAttachments =
        remember(
            wornAttachments,
            searchQuery,
            attachmentFallbackLabel,
            selfAttachmentRevision,
            meObj,
            sortWornByArc,
            selfComplexity,
            activeLocaleTags,
        ) {
            val filtered = filterMergedWornAttachments(wornAttachments, searchQuery) { entry ->
                resolveMergedWornAttachmentLabel(
                    entry = entry,
                    scene = host.session.scene,
                    fallback = attachmentFallbackLabel,
                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                    ownerLocalId = meObj?.localId,
                    pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                )
            }
            if (sortWornByArc) {
                sortMergedWornAttachmentsByArc(filtered, selfComplexity)
            } else {
                filtered
            }
        }
    val wornGroups =
        remember(filteredWornWearables, filteredWornAttachments) {
            partitionWornItems(
                wearables = filteredWornWearables,
                attachments = filteredWornAttachments,
            )
        }
    val filteredCurrentlyWornCount = filteredWornWearables.size + filteredWornAttachments.size
    val hasRemovableClothes =
        remember(wornWearablesList) {
            wornWearablesList.any { !it.isMandatoryBodyPart }
        }
    val isSearchActive = searchQuery.isNotBlank()

    val onTouchWornAttachment: (MergedWornAttachment, Long) -> Unit = { entry, localId ->
        touchWornAttachmentObject(host = host, ctx = ctx, entry = entry, localId = localId, onStatus = onStatus)
    }
    val onDetachWornAttachment: (MergedWornAttachment, String) -> Unit = { entry, resolvedPointName ->
        val detachId = entry.detachItemId
        val localId = entry.localId
        val res =
            when {
                entry.isTemporary && localId != null -> {
                    host.session.detachWornObjectResult(localId, resolvedPointName)
                }

                detachId != null -> {
                    val pointName =
                        resolvedPointName.ifEmpty {
                            host.session.resolveAttachmentPointName(detachId).orEmpty()
                        }
                    host.session.detachInventoryItemResult(detachId, pointName)
                }

                localId != null -> {
                    host.session.detachWornObjectResult(localId, resolvedPointName)
                }

                else -> null
            }
        if (res != null) {
            onStatus(
                OutfitStatusMessage(
                    text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                        ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_detached", "Detached %1\$s"), entry.name)
                    },
                    isError = !res.isSuccess,
                ),
            )
        }
    }
    val onDropWornAttachment: (MergedWornAttachment, String) -> Unit = { entry, resolvedPointName ->
        val localId = entry.localId ?: resolveLiveWornAttachmentLocalId(
            entry = entry,
            scene = host.session.scene,
            ownerLocalId = meObj?.localId,
        )
        val detachId = entry.detachItemId
        val res =
            when {
                localId != null -> {
                    host.session.dropWornObjectResult(localId, resolvedPointName)
                }

                detachId != null -> {
                    val pointName =
                        resolvedPointName.ifEmpty {
                            host.session.resolveAttachmentPointName(detachId).orEmpty()
                        }
                    host.session.dropInventoryItemResult(detachId, pointName)
                }

                else -> null
            }
        if (res != null) {
            onStatus(
                OutfitStatusMessage(
                    text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                        ctx.getString(ViewerResourceBridge.stringResByName("world_hud_status_drop_requested", "Drop requested for %1\$s."), entry.name)
                    },
                    isError = !res.isSuccess,
                ),
            )
        }
    }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = PanelContentWidthPolicy.READING.defaultMaxWidth,
        lookMeasure = look.measure,
        widthPolicy = PanelContentWidthPolicy.READING,
    )
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyVerticalGrid(
            // guardrail-allow-unbounded-adaptive-grid: all items use full-span GridItemSpan(maxLineSpan)
            columns = GridCells.Adaptive(minSize = adaptiveGridMinCellSize(156.dp)),
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight()
                .testTag("outfits_content_grid"),
            contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            outfitsReconnectingBannerItem(isConnected)
            if (showStarterOnboardingBanner) {
                item(key = "outfits_starter_onboarding_banner", span = { GridItemSpan(maxLineSpan) }) {
                    OutfitsStarterOnboardingBanner(
                        onChooseStarterAvatar = onOpenStartersSubView,
                        onDismiss = onDismissStarterBanner,
                    )
                }
            }
            if (tryOnSession != null || tryOnHandoff != null) {
                item(key = "outfits_try_on_sandbox_banner", span = { GridItemSpan(maxLineSpan) }) {
                    TryOnSandboxBannerHost(
                        host = host,
                        maxWidth = effectiveMaxWidth.takeIf { it != Dp.Unspecified } ?: 560.dp,
                    )
                }
            }
            item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) {
                heroHeader()
            }
            item(key = "sec_currently_worn", span = { GridItemSpan(maxLineSpan) }) {
                CurrentlyWornHeaderSection(
                    isSearchActive = isSearchActive,
                    filteredCurrentlyWornCount = filteredCurrentlyWornCount,
                    totalCurrentlyWorn = totalCurrentlyWorn,
                    wornAttachmentCount = occupancySnapshot.totalWorn,
                    maxAttachments = occupancySnapshot.maxAttachments,
                    selfComplexity = selfComplexity,
                    maxAvatarComplexity = maxAvatarComplexity,
                    sortWornByArc = sortWornByArc,
                    canSortByArc = selfComplexity != null && wornAttachments.isNotEmpty(),
                    onToggleSortByArc = { sortWornByArc = !sortWornByArc },
                    canRemoveAllClothes = isConnected && hasRemovableClothes && !isOutfitMutationBusy,
                    onRemoveAllClothes = onRequestRemoveAllClothes,
                    canCopyList = totalCurrentlyWorn > 0,
                    onCopyList = {
                        copyWornOutfitListToClipboard(
                            ctx = ctx,
                            wearables = wornWearablesList,
                            attachments = wornAttachments,
                            onStatus = onStatus,
                        )
                    },
                )
            }
            if (filteredCurrentlyWornCount == 0 && !loading) {
                item(key = "no_worn_items", span = { GridItemSpan(maxLineSpan) }) {
                    OutfitsWornEmptyStateText(
                        cofId = cofId,
                        isSearchActive = isSearchActive,
                        totalCurrentlyWorn = totalCurrentlyWorn,
                    )
                }
            }

            item(key = "worn_group_body_shape", span = { GridItemSpan(maxLineSpan) }) {
                val bodyExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = AppearanceEditorsDeclutterLogic.SECTION_WORN_BODY,
                    hasMatchingSearchResults = wornGroups.bodyAndShape.isNotEmpty(),
                    searchQuery = searchQuery,
                    manualOverrides = manualSectionOverrides,
                )
                WornGroupPanel(
                    title = stringResource(FeatureInventoryR.string.settings_outfits_group_body_shape),
                    count = wornGroups.bodyAndShape.size,
                    testTag = "worn_group_body_shape",
                    expanded = bodyExpanded,
                    onToggle = {
                        manualSectionOverrides =
                            manualSectionOverrides + (AppearanceEditorsDeclutterLogic.SECTION_WORN_BODY to !bodyExpanded)
                    },
                ) {
                    wornGroups.bodyAndShape.forEach { worn ->
                        val label = worn.name.ifBlank { stringResource(worn.wearableType.labelRes()) }
                        CurrentlyWornWearableRow(
                            worn = worn,
                            label = label,
                            slotLayers = wornWearables[worn.wearableType].orEmpty(),
                            isConnected = isConnected,
                            isOutfitMutationBusy = isOutfitMutationBusy,
                            isSelected = isSplitDetailPaneActive && selectedWornWearableId == worn.itemId,
                            onSelect = if (isSplitDetailPaneActive) {
                                { splitSelection.selectWornWearable(worn.itemId, worn.wearableType) }
                            } else {
                                null
                            },
                            onEdit = { host.requestWearableEdit(worn.wearableType, worn.itemId) },
                            onFindOriginal = { host.requestInventoryReveal(worn.itemId, fallbackName = label) },
                            onTakeOff = {
                                val res = host.session.takeOffWearableItemResult(worn.itemId)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_took_off", "Took off %1\$s"), label)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item(key = "worn_group_clothing_layers", span = { GridItemSpan(maxLineSpan) }) {
                val clothingExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = AppearanceEditorsDeclutterLogic.SECTION_WORN_CLOTHING,
                    hasMatchingSearchResults = wornGroups.clothingAndLayers.isNotEmpty(),
                    searchQuery = searchQuery,
                    manualOverrides = manualSectionOverrides,
                )
                WornGroupPanel(
                    title = stringResource(FeatureInventoryR.string.settings_outfits_group_clothing_layers),
                    count = wornGroups.clothingAndLayers.size,
                    testTag = "worn_group_clothing_layers",
                    expanded = clothingExpanded,
                    onToggle = {
                        manualSectionOverrides =
                            manualSectionOverrides + (AppearanceEditorsDeclutterLogic.SECTION_WORN_CLOTHING to !clothingExpanded)
                    },
                ) {
                    wornGroups.clothingAndLayers.forEach { worn ->
                        val label = worn.name.ifBlank { stringResource(worn.wearableType.labelRes()) }
                        CurrentlyWornWearableRow(
                            worn = worn,
                            label = label,
                            slotLayers = wornWearables[worn.wearableType].orEmpty(),
                            isConnected = isConnected,
                            isOutfitMutationBusy = isOutfitMutationBusy,
                            isSelected = isSplitDetailPaneActive && selectedWornWearableId == worn.itemId,
                            onSelect = if (isSplitDetailPaneActive) {
                                { splitSelection.selectWornWearable(worn.itemId, worn.wearableType) }
                            } else {
                                null
                            },
                            onEdit = { host.requestWearableEdit(worn.wearableType, worn.itemId) },
                            onFindOriginal = { host.requestInventoryReveal(worn.itemId, fallbackName = label) },
                            onTakeOff = {
                                val res = host.session.takeOffWearableItemResult(worn.itemId)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(ViewerResourceBridge.stringResByName("outfits_item_took_off", "Took off %1\$s"), label)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item(key = "worn_group_attachments_huds", span = { GridItemSpan(maxLineSpan) }) {
                val attachmentsExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS,
                    hasMatchingSearchResults = wornGroups.attachmentsAndHuds.isNotEmpty(),
                    searchQuery = searchQuery,
                    manualOverrides = manualSectionOverrides,
                )
                WornGroupPanel(
                    title = stringResource(FeatureInventoryR.string.settings_outfits_group_attachments_huds),
                    count = wornGroups.attachmentsAndHuds.size,
                    testTag = "worn_group_attachments_huds",
                    expanded = attachmentsExpanded,
                    onToggle = {
                        manualSectionOverrides =
                            manualSectionOverrides + (AppearanceEditorsDeclutterLogic.SECTION_WORN_ATTACHMENTS to !attachmentsExpanded)
                    },
                    headerTrailing = if (attachmentsExpanded) {
                        {
                            WornAttachmentsModeToggle(
                                selectedMode = attachmentsViewMode,
                                onSelectMode = { attachmentsViewMode = it },
                            )
                        }
                    } else {
                        null
                    },
                ) {
                    if (attachmentsViewMode == WornAttachmentsViewMode.SLOTS) {
                        OutfitsWornSlotsContent(
                            host = host,
                            ctx = ctx,
                            occupancySnapshot = occupancySnapshot,
                            wornAttachments = wornAttachments,
                            canMutate = isConnected && !isOutfitMutationBusy,
                            onOpenAttachPickerForFreeSlot = { invItem ->
                                attachPickerInitialFilter = AttachmentPointFilter.FREE_ONLY
                                attachPickerItem = invItem
                            },
                            onInspectAttachmentKey = { key ->
                                if (isSplitDetailPaneActive) {
                                    val matched = wornAttachments.firstOrNull { it.key == key }
                                    if (matched != null) {
                                        val liveId = resolveLiveWornAttachmentLocalId(
                                            entry = matched,
                                            scene = host.session.scene,
                                            ownerLocalId = meObj?.localId,
                                        )
                                        splitSelection.selectWornAttachment(
                                            attachmentKey = matched.key,
                                            itemId = matched.detachItemId,
                                            localId = liveId,
                                        )
                                    }
                                } else {
                                    actionSheetAttachmentKey = key
                                }
                            },
                            onStatus = onStatus,
                        )
                    } else {
                        wornGroups.attachmentsAndHuds.forEach { entry ->
                            val fallbackLabel = attachmentFallbackLabel
                            val resolvedSlotLabel =
                                remember(entry, fallbackLabel, selfAttachmentRevision, meObj, activeLocaleTags) {
                                    resolveMergedWornAttachmentLabel(
                                        entry = entry,
                                        scene = host.session.scene,
                                        fallback = fallbackLabel,
                                        resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                        ownerLocalId = meObj?.localId,
                                        pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                                    )
                                }
                            val resolvedPointId =
                                remember(entry, selfAttachmentRevision, meObj) {
                                    resolveWornAttachmentPointId(
                                        entry = entry,
                                        scene = host.session.scene,
                                        resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                        ownerLocalId = meObj?.localId,
                                    )
                                }
                            val resolvedPointName =
                                remember(resolvedPointId) {
                                    if (resolvedPointId > 0) {
                                        AttachmentPoints.ALL.firstOrNull { it.first == resolvedPointId }?.second?.lowercase().orEmpty()
                                    } else {
                                        ""
                                    }
                                }
                            val matchedComplexity = remember(entry, selfComplexity) {
                                matchAttachmentComplexity(entry, selfComplexity)
                            }
                            val isHud = remember(entry, selfAttachmentRevision, meObj) {
                                isWornHudAttachment(
                                    entry = entry,
                                    scene = host.session.scene,
                                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                    ownerLocalId = meObj?.localId,
                                )
                            }
                            val liveLocalId = remember(entry, selfAttachmentRevision, meObj) {
                                resolveLiveWornAttachmentLocalId(
                                    entry = entry,
                                    scene = host.session.scene,
                                    ownerLocalId = meObj?.localId,
                                )
                            }
                            WornAttachmentRowCard(
                                entry = entry,
                                resolvedSlotLabel = resolvedSlotLabel,
                                matchedComplexity = matchedComplexity,
                                maxAvatarComplexity = maxAvatarComplexity,
                                isHud = isHud,
                                liveLocalId = liveLocalId,
                                canTouch = isConnected && !isOutfitMutationBusy,
                                onTouch = { localId -> onTouchWornAttachment(entry, localId) },
                                canDetach = isConnected && !isOutfitMutationBusy,
                                onDetach = { onDetachWornAttachment(entry, resolvedPointName) },
                                onOpenActions = { actionSheetAttachmentKey = entry.key },
                                isSelected = isSplitDetailPaneActive && selectedWornAttachmentKey == entry.key,
                                onSelect = if (isSplitDetailPaneActive) {
                                    {
                                        splitSelection.selectWornAttachment(
                                            attachmentKey = entry.key,
                                            itemId = entry.detachItemId,
                                            localId = liveLocalId,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }

            item(key = "sec_appearance_diagnostics", span = { GridItemSpan(maxLineSpan) }) {
                ThemedAccordionSection(
                    title = stringResource(FeatureInventoryR.string.outfits_diagnostics_section_title),
                    summary = stringResource(FeatureInventoryR.string.outfits_diagnostics_section_subtitle),
                    expanded = diagnosticsExpanded,
                    onToggle = { diagnosticsExpanded = !diagnosticsExpanded },
                    icon = LinkpointIcons.Status.HealthSafety,
                    onClickLabel = stringResource(
                        if (diagnosticsExpanded) {
                            FeatureInventoryR.string.outfits_diagnostics_collapse_cd
                        } else {
                            FeatureInventoryR.string.outfits_diagnostics_expand_cd
                        },
                    ),
                    expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                    collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                    modifier = Modifier.testTag("outfits_diagnostics_toggle"),
                ) {
                    BomWearablesStatusCard(
                        host = host,
                        wornItems = wornItems,
                        onRebake = onRebakeAction,
                        showSyncBanner = false,
                        embeddedInAccordion = true,
                    )

                    ThemedAccordionBodyContainer(modifier = Modifier.fillMaxWidth()) { bodyPadding ->
                        val frostedCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bodyPadding),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Status.HealthSafety,
                                contentDescription = null,
                                tint = frostedCs.primary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("world_avatar_health_title", "Avatar Health")),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = frostedCs.onSurface,
                                )
                                Text(
                                    text = stringResource(FeatureInventoryR.string.outfits_avatar_health_card_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = frostedCs.onSurfaceVariant,
                                )
                            }
                            ThemedButton(
                                onClick = {
                                    host.requestAppNavigation(
                                        tab = "WORLD",
                                        clearMoreScreen = true,
                                        worldTool = "AVATAR_HEALTH",
                                    )
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("outfits_open_avatar_health_button"),
                            ) {
                                Text(stringResource(FeatureInventoryR.string.outfits_avatar_health_open_button))
                            }
                        }
                    }
                }
            }
        }
    }

    val activeSheetAttachment = actionSheetAttachmentKey?.let { key ->
        wornAttachments.firstOrNull { it.key == key }
    }
    if (activeSheetAttachment != null) {
        WornAttachmentActionSheetHost(
            host = host,
            ctx = ctx,
            entry = activeSheetAttachment,
            attachmentFallbackLabel = attachmentFallbackLabel,
            selfAttachmentRevision = selfAttachmentRevision,
            meObjLocalId = meObj?.localId,
            activeLocaleTags = activeLocaleTags,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = { actionSheetAttachmentKey = null },
            onTouch = { localId ->
                actionSheetAttachmentKey = null
                onTouchWornAttachment(activeSheetAttachment, localId)
            },
            onEditInBuildStudio = { localId ->
                actionSheetAttachmentKey = null
                host.requestBuildStudioEdit(localId, BuildStudioTab.OBJECT)
            },
            onAttachTo = { invItem ->
                actionSheetAttachmentKey = null
                attachPickerInitialFilter = AttachmentPointFilter.ALL
                attachPickerItem = invItem
            },
            onFindOriginal = { revealId ->
                actionSheetAttachmentKey = null
                host.requestInventoryReveal(revealId, fallbackName = activeSheetAttachment.name)
            },
            onDrop = { sheetIsHud, sheetPointName ->
                actionSheetAttachmentKey = null
                if (sheetIsHud) {
                    pendingDropHudTarget = activeSheetAttachment to sheetPointName
                } else {
                    onDropWornAttachment(activeSheetAttachment, sheetPointName)
                }
            },
            onTakeOff = { sheetPointName ->
                actionSheetAttachmentKey = null
                onDetachWornAttachment(activeSheetAttachment, sheetPointName)
            },
        )
    }

    OutfitsDropHudConfirmHost(
        host = host,
        pendingDropHudTarget = pendingDropHudTarget,
        selfAttachmentRevision = selfAttachmentRevision,
        meObjLocalId = meObj?.localId,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaAllowsRez = rlvaAllowsRez,
        onConfirmDrop = { hudEntry, hudPointName ->
            pendingDropHudTarget = null
            onDropWornAttachment(hudEntry, hudPointName)
        },
        onDismiss = { pendingDropHudTarget = null },
    )

    OutfitsWornAttachPickerAndConflictHost(
        host = host,
        ctx = ctx,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        wornAttachmentIds = wornAttachmentIds,
        selfAttachmentRevision = selfAttachmentRevision,
        activeLocaleTags = activeLocaleTags,
        occupancySnapshot = occupancySnapshot,
        attachPickerItem = attachPickerItem,
        attachPickerInitialFilter = attachPickerInitialFilter,
        pendingAttachConflict = pendingAttachConflict,
        onDismissAttachPicker = { attachPickerItem = null },
        onShowAttachPickerForFreeSlot = { invItem ->
            attachPickerInitialFilter = AttachmentPointFilter.FREE_ONLY
            attachPickerItem = invItem
        },
        onSetPendingAttachConflict = { pendingAttachConflict = it },
        onStatus = onStatus,
    )
}

@Composable
private fun OutfitsWornEmptyStateText(
    cofId: UUID?,
    isSearchActive: Boolean,
    totalCurrentlyWorn: Int,
) {
    Text(
        when {
            cofId == null -> stringResource(FeatureInventoryR.string.settings_outfits_no_cof_yet)
            isSearchActive && totalCurrentlyWorn > 0 -> stringResource(FeatureInventoryR.string.outfits_no_matching_worn)
            else -> stringResource(FeatureInventoryR.string.settings_outfits_no_worn_items)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun OutfitsDropHudConfirmHost(
    host: ViewerHost,
    pendingDropHudTarget: Pair<MergedWornAttachment, String>?,
    selfAttachmentRevision: Long,
    meObjLocalId: Long?,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    rlvaAllowsRez: Boolean,
    onConfirmDrop: (MergedWornAttachment, String) -> Unit,
    onDismiss: () -> Unit,
) {
    pendingDropHudTarget?.let { (hudEntry, hudPointName) ->
        val pendingHudLiveLocalId = remember(hudEntry, selfAttachmentRevision, meObjLocalId) {
            resolveLiveWornAttachmentLocalId(hudEntry, host.session.scene, meObjLocalId)
        }
        DropHudConfirmDialog(
            hudName = hudEntry.name,
            confirmEnabled = isConnected && !isOutfitMutationBusy && rlvaAllowsRez && !hudEntry.isTemporary && pendingHudLiveLocalId != null,
            confirmTestTag = "outfits_drop_hud_confirm",
            cancelTestTag = "outfits_drop_hud_cancel",
            onConfirm = { onConfirmDrop(hudEntry, hudPointName) },
            onDismiss = onDismiss,
        )
    }
}

private fun touchWornAttachmentObject(
    host: ViewerHost,
    ctx: android.content.Context,
    entry: MergedWornAttachment,
    localId: Long,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    val touched = try {
        host.session.touchObject(
            localId = localId,
            faceIndex = 0,
            position = Vec3.ZERO,
            uv = Vec3.ZERO,
            st = Vec3.ZERO,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
    onStatus(
        OutfitStatusMessage(
            text = ctx.getString(
                if (touched) {
                    FeatureInventoryR.string.outfits_worn_attachment_touched
                } else {
                    FeatureInventoryR.string.outfits_worn_attachment_touch_failed
                },
                entry.name,
            ),
            isError = !touched,
        ),
    )
}

private fun copyWornOutfitListToClipboard(
    ctx: android.content.Context,
    wearables: List<WornWearable>,
    attachments: List<MergedWornAttachment>,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    val formatted = formatWornOutfitClipboardList(
        wearables = wearables,
        attachments = attachments,
        wearableFallbackLabel = { type -> ctx.getString(type.labelRes()) },
    )
    if (formatted.itemCount == 0) {
        onStatus(
            OutfitStatusMessage(
                text = ctx.getString(FeatureInventoryR.string.outfits_copy_worn_list_empty),
                isError = false,
            ),
        )
        return
    }
    val copied = copyPlainTextToClipboard(
        context = ctx,
        label = ctx.getString(FeatureInventoryR.string.outfits_clipboard_label_worn),
        text = formatted.text,
    )
    onStatus(
        if (copied) {
            OutfitStatusMessage(
                text = ctx.resources.getQuantityString(
                    FeatureInventoryR.plurals.outfits_copy_worn_list_status,
                    formatted.itemCount,
                    formatted.itemCount,
                ),
                isError = false,
            )
        } else {
            OutfitStatusMessage(
                text = ctx.getString(FeatureInventoryR.string.outfits_copy_list_failed),
                isError = true,
            )
        },
    )
}

@Composable
private fun WornAttachmentActionSheetHost(
    host: ViewerHost,
    ctx: android.content.Context,
    entry: MergedWornAttachment,
    attachmentFallbackLabel: String,
    selfAttachmentRevision: Long,
    meObjLocalId: Long?,
    activeLocaleTags: String,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onTouch: (Long) -> Unit,
    onEditInBuildStudio: (Long) -> Unit,
    onAttachTo: (InventoryItem) -> Unit,
    onFindOriginal: (java.util.UUID) -> Unit,
    onDrop: (sheetIsHud: Boolean, sheetPointName: String) -> Unit,
    onTakeOff: (sheetPointName: String) -> Unit,
) {
    val sheetSlotLabel = remember(entry, attachmentFallbackLabel, selfAttachmentRevision, meObjLocalId, activeLocaleTags) {
        resolveMergedWornAttachmentLabel(
            entry = entry,
            scene = host.session.scene,
            fallback = attachmentFallbackLabel,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObjLocalId,
            pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
        )
    }
    val sheetPointId = remember(entry, selfAttachmentRevision, meObjLocalId) {
        resolveWornAttachmentPointId(
            entry = entry,
            scene = host.session.scene,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObjLocalId,
        )
    }
    val sheetPointName = remember(sheetPointId) {
        if (sheetPointId > 0) {
            AttachmentPoints.ALL.firstOrNull { it.first == sheetPointId }?.second?.lowercase().orEmpty()
        } else {
            ""
        }
    }
    val liveLocalId = remember(entry, selfAttachmentRevision, meObjLocalId) {
        resolveLiveWornAttachmentLocalId(
            entry = entry,
            scene = host.session.scene,
            ownerLocalId = meObjLocalId,
        )
    }
    val sheetIsHud = remember(entry, selfAttachmentRevision, meObjLocalId) {
        isWornHudAttachment(
            entry = entry,
            scene = host.session.scene,
            resolveTrackedPointId = host.session::resolveAttachmentPointId,
            ownerLocalId = meObjLocalId,
        )
    }
    // Attach-to entry is not detach-gated: same-point
    // re-attach is allowed, and the picker below gates
    // each destination point individually.
    val attachToBlockReason: String? = null
    WornAttachmentActionSheet(
        entry = entry,
        slotLabel = sheetSlotLabel,
        fallbackSlotLabel = attachmentFallbackLabel,
        liveLocalId = liveLocalId,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaAllowsRez = rlvaAllowsRez,
        attachToBlockReason = attachToBlockReason,
        onDismiss = onDismiss,
        onTouch = onTouch,
        onEditInBuildStudio = onEditInBuildStudio,
        onAttachTo = onAttachTo,
        onFindOriginal = onFindOriginal,
        onDrop = { onDrop(sheetIsHud, sheetPointName) },
        onTakeOff = { onTakeOff(sheetPointName) },
    )
}

@Composable
private fun CurrentlyWornHeaderSection(
    isSearchActive: Boolean,
    filteredCurrentlyWornCount: Int,
    totalCurrentlyWorn: Int,
    wornAttachmentCount: Int,
    maxAttachments: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
    selfComplexity: AvatarComplexityReport?,
    maxAvatarComplexity: Int,
    sortWornByArc: Boolean,
    canSortByArc: Boolean,
    onToggleSortByArc: () -> Unit,
    canRemoveAllClothes: Boolean,
    onRemoveAllClothes: () -> Unit,
    canCopyList: Boolean,
    onCopyList: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val wornTitle =
        if (isSearchActive) {
            "Currently Worn ($filteredCurrentlyWornCount/$totalCurrentlyWorn)"
        } else {
            "Currently Worn ($totalCurrentlyWorn)"
        }
    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
        ThemedSectionTitle(wornTitle)
        AttachmentBudgetMeter(
            wornCount = wornAttachmentCount,
            maxCount = maxAttachments,
        )
        SelfAvatarComplexitySummaryCard(
            report = selfComplexity,
            maxAvatarComplexity = maxAvatarComplexity,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedChip(
                label = stringResource(FeatureInventoryR.string.outfits_arc_sort),
                icon = LinkpointIcons.Action.Sort,
                selected = sortWornByArc,
                enabled = canSortByArc,
                accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_arc_sort_cd),
                onClick = onToggleSortByArc,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_sort_by_arc_chip"),
            )
            ThemedChip(
                label = stringResource(FeatureInventoryR.string.outfits_remove_all_clothes),
                icon = LinkpointIcons.Avatar.Outfit,
                enabled = canRemoveAllClothes,
                onClick = onRemoveAllClothes,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_remove_all_clothes_button"),
            )
            ThemedChip(
                label = stringResource(FeatureInventoryR.string.outfits_action_copy_list),
                icon = LinkpointIcons.Action.Copy,
                enabled = canCopyList,
                accessibilityLabel = stringResource(FeatureInventoryR.string.outfits_action_copy_list_cd),
                onClick = onCopyList,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_copy_worn_list_button"),
            )
        }
    }
}

@Composable
private fun CurrentlyWornWearableRow(
    worn: WornWearable,
    label: String,
    slotLayers: List<WornWearable>,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    onEdit: () -> Unit,
    onFindOriginal: () -> Unit,
    onTakeOff: () -> Unit,
    isSelected: Boolean = false,
    onSelect: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val editActionLabel = stringResource(ViewerResourceBridge.stringResByName("social_info_edit", "Edit"))
    val findOriginalActionLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_action_find_original", "Find Original"))
    val isRequiredBodyPart = worn.isMandatoryBodyPart
    val layerIndex = slotLayers.indexOfFirst { it.itemId == worn.itemId }
    val slotLabel = stringResource(worn.wearableType.labelRes())
    val slotSubtitle =
        when {
            isRequiredBodyPart -> stringResource(FeatureInventoryR.string.outfits_worn_required_body_part, slotLabel)

            slotLayers.size > 1 && layerIndex >= 0 ->
                stringResource(FeatureInventoryR.string.outfits_worn_layer, slotLabel, layerIndex + 1)

            else -> slotLabel
        }
    val rowModifier = Modifier.testTag("worn_wearable_row_${worn.wearableType.name.lowercase()}_${worn.itemId}")
    val rowContainerColor = if (isSelected) cs.secondaryContainer else cs.surfaceContainerLow
    val rowContent: @Composable () -> Unit = {
        val contentCs = MaterialTheme.colorScheme
        AdaptiveContentActionRow(
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            content = {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = slotSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.Edit,
                    actionLabel = editActionLabel,
                    entityName = label,
                    tint = contentCs.primary,
                    iconSize = 18.dp,
                    onClick = onEdit,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("worn_edit_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
                ThemedEntityIconButton(
                    icon = LinkpointIcons.World.TargetCrosshair,
                    actionLabel = findOriginalActionLabel,
                    entityName = label,
                    iconSize = 18.dp,
                    onClick = onFindOriginal,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("worn_find_original_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
                ThemedChip(
                    label = stringResource(FeatureInventoryR.string.social_info_take_off),
                    icon = LinkpointIcons.Action.RemoveCircle,
                    enabled = !isRequiredBodyPart && isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel("Take Off", label),
                    onClick = onTakeOff,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("worn_takeoff_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
            },
        )
    }
    if (onSelect != null) {
        ThemedSurface(
            onClick = onSelect,
            role = ThemedSurfaceRole.TILE,
            containerColor = rowContainerColor,
            modifier = rowModifier,
            content = rowContent,
        )
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = rowContainerColor,
            modifier = rowModifier,
            content = rowContent,
        )
    }
}
