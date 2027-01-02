package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private fun buildBomAttachmentSummaries(
    context: android.content.Context,
    host: ViewerHost,
    cofItems: List<InventoryItem>,
    inv: InventoryState,
    sceneObjects: List<SimObject>,
    objectProperties: Map<UUID, ObjectPropertiesInfo>,
    selfLocalId: Long?,
    wornWearableItemIds: Set<UUID>,
    wornAttachmentIds: Set<UUID>,
): List<WornAttachmentSummary> = BomLayerManagerLogic.buildAttachmentSummaries(
    cofItems = cofItems,
    inv = inv,
    sceneObjects = sceneObjects,
    objectProperties = objectProperties,
    selfLocalId = selfLocalId,
    wornWearableItemIds = wornWearableItemIds,
    baseColorResolver = { obj, faceIndex ->
        val matOverride = host.session.scene.overridesFor(obj.localId)?.get(faceIndex)
        matOverride?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)
            ?: obj.materialIds.getOrNull(faceIndex)
                ?.takeUnless { it == FaceAppearance.NULL_ID }
                ?.let { id -> host.materials.peek(id)?.textures?.get(TextureSlot.BASE_COLOR) }
    },
    hasPbrOverrides = { obj -> !host.session.scene.overridesFor(obj.localId).isNullOrEmpty() },
    wornAttachmentIds = wornAttachmentIds,
    resolveTrackedPointId = host.session::resolveAttachmentPointId,
    context = context,
    faceCountLookup = { obj -> resolveBomAttachmentFaceCount(obj, host.meshes::peekFaceCount) },
)

/**
 * Dedicated **Outfit & Body-of-Mesh (BoM) Multi-Layer Clothing Manager**:
 * - 11-channel Bakes on Mesh composite inspector showing mesh-bound channels, classic body auto-hide,
 *   baked texture status, and ordered composite layer previews.
 * - Multi-layer wearable stacks per slot with Bottom-to-Top (`Move Up` / `Move Down`) priority
 *   reordering, per-layer removal, and quick slot clearing.
 * - Filterable Inventory Wardrobe Picker for stacking/replacing BoM layers, clothing, and mesh attachments.
 */
@Composable
fun BomLayerManagerTab(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onBackToOutfits: (() -> Unit)? = null,
) {
    LocalOutfitsRecompositionObserver.current?.onBomLayerManagerTabComposed()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(FeatureInventoryR.string.bom_layer_manager_title),
            testTag = "bom_layer_manager_rlva_locked",
            modifier = modifier,
        )
        return
    }
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val liveMap by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val activeOutfitOperationFolderId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || activeOutfitOperationFolderId != null
    val canMutateOutfit = isConnected && !isOutfitMutationBusy
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val isSyncActive = syncState.isActive
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val materialRevision by host.materials.completionRevision.collectAsStateWithLifecycle()
    val meshDecodeRevision by host.meshes.decodeCompletionRevision.collectAsStateWithLifecycle()
    val activeBomBindings by host.session.localTextures.activeBomBindings.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val cs = MaterialTheme.colorScheme

    var categoryFilter by remember { mutableStateOf(LayerManagerCategory.ALL) }
    var selectedBakeSlot by remember { mutableStateOf<Int?>(null) }
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    LaunchedEffect(splitSelection, isSplitDetailPaneActive, selectedBakeSlot) {
        if (isSplitDetailPaneActive) {
            splitSelection.selectBomChannel(selectedBakeSlot)
        }
    }
    var sketchpadTargetSlot by remember { mutableStateOf<Int?>(null) }
    var alphaBodyMapOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var pickerTargetSlot by remember { mutableStateOf<WearableType?>(null) }
    var pickerCategory by remember { mutableStateOf(LayerManagerCategory.ALL) }
    var pendingClearSlot by remember { mutableStateOf<WearableSlotStack?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
    var attachPickerInitialFilter by remember { mutableStateOf(AttachmentPointFilter.ALL) }
    var pendingAttachConflict by remember { mutableStateOf<AttachConflictPreview?>(null) }

    LaunchedEffect(host.session) {
        host.session.notices.collect { notice ->
            if (notice is ViewerNotice.Error) {
                status = notice.text
                statusIsError = true
            }
        }
    }

    val cofId = host.session.currentOutfitFolderId()
    val cofLoaded = cofId != null && cofId in inv.loaded
    LaunchedEffect(isConnected, cofId, cofLoaded) {
        if (!isConnected || cofId == null || cofLoaded) return@LaunchedEffect
        refreshing = true
        try {
            val err = executeInventoryFolderFetch(context.getString(FeatureInventoryR.string.bom_layer_error_refresh_cof)) {
                host.session.fetchInventoryFolder(cofId)
            }
            if (err != null) {
                statusIsError = true
                status = err
            }
        } finally {
            refreshing = false
        }
    }
    val cofItems = cofId?.let { inv.items[it] }.orEmpty()
    val selfId = host.session.selfId
    val meObj = remember(selfId, selfAttachmentRevision, appearanceRevision) {
        selfId?.let { host.session.scene.findByFullId(it) }
    }
    val selfAttachments = remember(meObj, selfAttachmentRevision, appearanceRevision) {
        meObj?.let { host.session.scene.bodyAttachmentsOf(it.localId) }.orEmpty()
    }
    val wornHuds = remember(meObj, selfAttachmentRevision, appearanceRevision) {
        meObj?.let { host.session.scene.wornHudCandidates(it.localId) }.orEmpty()
    }
    val allSelfAttachments = remember(selfAttachments, wornHuds) {
        selfAttachments + wornHuds
    }
    val occupancySnapshot = remember(
        cofItems,
        inv,
        wornAttachmentIds,
        selfAttachmentRevision,
        meObj,
    ) {
        host.session.attachmentOccupancySnapshot()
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

    val mergedLayers = remember(liveMap, cofItems, inv, activeLocaleTags) {
        BomLayerManagerLogic.mergeWornLayers(
            liveMap = liveMap,
            cofItems = cofItems,
            inv = inv,
            resolveSlot = host.session::resolveWearableSlot,
            isWearable = host.session::isWearableItem,
            slotLabelResolver = { slot -> context.getString(slot.labelRes()) },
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

    val slotStacks = remember(mergedLayers, categoryFilter, selectedBakeSlot, activeLocaleTags) {
        BomLayerManagerLogic.buildSlotStacks(
            wornLayers = mergedLayers,
            category = categoryFilter,
            selectedBakedSlot = selectedBakeSlot,
            channelShortLabelResolver = { bakedSlot -> bomChannelShortLabel(context, bakedSlot) },
        )
    }

    val quickEmptySlots = remember(mergedLayers, categoryFilter, selectedBakeSlot) {
        BomLayerManagerLogic.emptyQuickAddSlots(
            wornLayers = mergedLayers,
            category = categoryFilter,
            selectedBakedSlot = selectedBakeSlot,
        )
    }

    val wornLayerIds = remember(mergedLayers) { mergedLayers.mapTo(HashSet()) { it.itemId } }
    val attachmentSummaries = remember(
        cofItems,
        inv,
        allSelfAttachments,
        localAttachmentProps,
        meObj,
        wornLayerIds,
        wornAttachmentIds,
        selfAttachmentRevision,
        materialRevision,
        meshDecodeRevision,
        activeLocaleTags,
    ) {
        buildBomAttachmentSummaries(
            context,
            host,
            cofItems,
            inv,
            allSelfAttachments,
            localAttachmentProps,
            meObj?.localId,
            wornLayerIds,
            wornAttachmentIds,
        )
    }
    val attachedTargetIds = remember(attachmentSummaries, wornAttachmentIds) {
        buildSet {
            val _ = addAll(wornAttachmentIds)
            for (summary in attachmentSummaries) {
                summary.detachItemId?.let { val _ = add(it) }
            }
        }
    }

    val bomLayerCount = remember(mergedLayers) { mergedLayers.count { it.wearableType.isBomLayer } }
    val activeBomChannelCount = remember(bomDiagnostics) { bomDiagnostics.count { it.isHiddenClassic } }
    val selectedChannelDiag = remember(bomDiagnostics, selectedBakeSlot) {
        selectedBakeSlot?.let { slot -> bomDiagnostics.firstOrNull { it.spec.bakedSlot == slot } }
    }

    fun openPicker(slot: WearableType?, category: LayerManagerCategory = categoryFilter) {
        pickerTargetSlot = slot
        pickerCategory = category
        pickerOpen = true
    }

    val shellHeaderController = LocalShellSubscreenHeaderController.current
    val bomHeaderTitle = stringResource(FeatureInventoryR.string.bom_layer_manager_title)
    val bomBackCd = stringResource(FeatureInventoryR.string.bom_layer_back_to_outfits_cd)
    val currentOnBackToOutfits by rememberUpdatedState(onBackToOutfits)
    DisposableEffect(shellHeaderController, onBackToOutfits != null, bomHeaderTitle, bomBackCd) {
        if (shellHeaderController != null && currentOnBackToOutfits != null) {
            shellHeaderController.set(
                "bom_layer_manager",
                ShellSubscreenHeader(
                    title = bomHeaderTitle,
                    onBack = { currentOnBackToOutfits?.invoke() },
                    backContentDescription = bomBackCd,
                    backButtonTestTag = "bom_back_to_outfits_button",
                ),
            )
        } else {
            shellHeaderController?.set("bom_layer_manager", null)
        }
        onDispose {
            shellHeaderController?.set("bom_layer_manager", null)
        }
    }

    val bomContentPadding = LocalLinkpointDensity.current.cardContentPadding.withShellOverlayBottom()
    val bomListSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val controlsScrollState = rememberScrollState()
    val stacksListState = rememberLazyListState()
    val controlsFocusController = remember { MovableFocusController(null) }
    val movableControlsSlot = rememberMovableSlot(focusController = controlsFocusController) { slotModifier ->
        Column(
            modifier = slotModifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(bomListSpacing),
        ) {
            ThemedToolPanel(
                title = bomHeaderTitle,
                subtitle = stringResource(
                    FeatureInventoryR.string.bom_layer_manager_subtitle,
                    pluralStringResource(FeatureInventoryR.plurals.bom_layer_count, mergedLayers.size, mergedLayers.size),
                    bomLayerCount,
                    activeBomChannelCount,
                    pluralStringResource(
                        FeatureInventoryR.plurals.bom_layer_attachment_count,
                        attachmentSummaries.size,
                        attachmentSummaries.size,
                    ),
                ),
                headerActions = {
                    if (onBackToOutfits != null && shellHeaderController == null) {
                        ThemedIconButton(
                            onClick = onBackToOutfits,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("bom_back_to_outfits_button"),
                        ) {
                            Icon(
                                LinkpointIcons.Nav.Back,
                                contentDescription = bomBackCd,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    ThemedIconButton(
                        enabled = isConnected && !refreshing,
                        onClick = {
                            if (!isConnected || refreshing) return@ThemedIconButton
                            refreshing = true
                            scope.launch {
                                try {
                                    val _ = runCatchingCancellable { host.session.requestAgentWearables() }
                                    if (cofId != null) {
                                        val err = executeInventoryFolderFetch(context.getString(FeatureInventoryR.string.bom_layer_error_refresh_cof)) {
                                            host.session.fetchInventoryFolder(cofId)
                                        }
                                        statusIsError = err != null
                                        status = err ?: context.getString(FeatureInventoryR.string.bom_layer_status_synced_cof)
                                    } else {
                                        statusIsError = false
                                        status = context.getString(FeatureInventoryR.string.bom_layer_status_requested_wearables)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } finally {
                                    refreshing = false
                                }
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("bom_refresh_button"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(FeatureInventoryR.string.bom_layer_refresh_cd),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            ) {
                AdaptiveActionButtonGroup(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { buttonModifier ->
                    ThemedButton(
                        enabled = canMutateOutfit,
                        onClick = { openPicker(slot = null, category = categoryFilter) },
                        modifier = buttonModifier.defaultMinSize(minHeight = 48.dp).testTag("bom_open_wardrobe_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureInventoryR.string.bom_layer_add_layer), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    ThemedButton(
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = canMutateOutfit && !isSyncActive,
                        onClick = {
                            status = null
                            statusIsError = false
                            val _ = runCatching { host.session.rebakeAvatarTextures() }
                                .onFailure {
                                    if (it is CancellationException) throw it
                                    statusIsError = true
                                    status = it.toUserFacingError(context, fallbackResId = ViewerResourceBridge.stringResByName("bom_layer_error_rebake_unavailable"))
                                }
                        },
                        modifier = buttonModifier.defaultMinSize(minHeight = 48.dp).testTag("bom_rebake_button"),
                    ) {
                        if (isSyncActive) {
                            CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                            Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                            Text(
                                stringResource(ViewerResourceBridge.stringResByName("settings_outfit_bom_dialogs_rebaking")),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Icon(LinkpointIcons.Action.AutoFix, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(FeatureInventoryR.string.bom_layer_rebake_bom), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                AdaptiveActionButtonGroup(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { buttonModifier ->
                    ThemedButton(
                        variant = ThemedButtonVariant.OUTLINED,
                        onClick = { alphaBodyMapOpen = true },
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bom_open_alpha_body_map_button"),
                    ) {
                        Icon(LinkpointIcons.Avatar.Stand, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(LocalLinkpointLook.current.densityTokens.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.bom_layer_alpha_body_map), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    ThemedButton(
                        variant = ThemedButtonVariant.OUTLINED,
                        onClick = {
                            sketchpadTargetSlot = selectedBakeSlot ?: AvatarTextureSlots.HEAD_BAKED
                        },
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bom_open_sketchpad_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Brush, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(LocalLinkpointLook.current.densityTokens.microSpacing))
                        Text(stringResource(FeatureInventoryR.string.bom_layer_sketch_bom), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (refreshing) {
                    val syncingWearablesText = stringResource(FeatureInventoryR.string.bom_layer_syncing_wearables)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        modifier = Modifier.linkpointPoliteStatus(syncingWearablesText, mergeDescendants = true),
                    ) {
                        CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                        Text(syncingWearablesText, style = MaterialTheme.typography.labelMedium)
                    }
                }
                when (val st = syncState) {
                    is AppearanceSyncState.Idle -> Unit

                    is AppearanceSyncState.Uploading, is AppearanceSyncState.Baking -> {
                        val localizedMessage = st.formatLocalized()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            modifier = Modifier.linkpointPoliteStatus(localizedMessage, mergeDescendants = true),
                        ) {
                            CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                            Text(localizedMessage, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                        }
                    }

                    is AppearanceSyncState.Succeeded -> {
                        Text(
                            text = st.formatLocalized(),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }

                    is AppearanceSyncState.Failed -> {
                        Text(
                            text = st.formatLocalized(),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.error,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                }
                status?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (statusIsError) cs.error else cs.primary,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }
            }

            ThemedCard(
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = cs.surfaceContainerLow,
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(LinkpointIcons.Layout.Layers, contentDescription = null, modifier = Modifier.size(18.dp), tint = contentCs.primary)
                            Column {
                                ThemedSectionTitle(stringResource(FeatureInventoryR.string.bom_layer_channels_title))
                                Text(
                                    stringResource(FeatureInventoryR.string.bom_layer_channels_subtitle),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                        if (selectedBakeSlot != null) {
                            ThemedChip(
                                label = stringResource(FeatureInventoryR.string.bom_layer_clear_filter),
                                icon = LinkpointIcons.Action.Close,
                                onClick = { selectedBakeSlot = null },
                                modifier = Modifier.testTag("bom_clear_channel_filter"),
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        for (diag in bomDiagnostics) {
                            val slotCode = diag.spec.bakedSlot
                            val selected = selectedBakeSlot == slotCode
                            val shortLabel = stringResource(diag.spec.shortLabelRes())
                            val layerCountLabel = if (diag.contributingLayers.isNotEmpty()) {
                                "$shortLabel · ${diag.contributingLayers.size}"
                            } else {
                                shortLabel
                            }
                            ThemedChip(
                                label = layerCountLabel,
                                icon = when {
                                    diag.hasLocalPreview -> LinkpointIcons.Action.Brush
                                    diag.isHiddenClassic -> LinkpointIcons.Action.VisibilityOff
                                    else -> null
                                },
                                selected = selected,
                                active = selected || diag.isHiddenClassic || diag.hasLocalPreview,
                                accent = if (diag.hasBakedTexture) contentCs.primary else contentCs.secondary,
                                onClick = {
                                    selectedBakeSlot = if (selected) null else slotCode
                                },
                                modifier = Modifier.testTag("bom_channel_$slotCode"),
                            )
                        }
                    }

                    if (selectedChannelDiag != null) {
                        BomChannelInspectorCard(
                            diag = selectedChannelDiag,
                            onSketchChannel = {
                                sketchpadTargetSlot = selectedChannelDiag.spec.bakedSlot
                            },
                            onClearLocalPreview = {
                                val _ = host.clearLocalBomOverride(selectedChannelDiag.spec.bakedSlot)
                            },
                        )
                    }
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                items(LayerManagerCategory.entries, key = { it.name }) { cat ->
                    ThemedChip(
                        label = stringResource(
                            when (cat) {
                                LayerManagerCategory.ALL -> FeatureInventoryR.string.bom_layer_cat_all
                                LayerManagerCategory.BOM -> FeatureInventoryR.string.bom_layer_cat_bom
                                LayerManagerCategory.CLOTHING -> FeatureInventoryR.string.bom_layer_cat_clothing
                                LayerManagerCategory.BODY_PARTS -> FeatureInventoryR.string.bom_layer_cat_body_parts
                                LayerManagerCategory.ATTACHMENTS -> FeatureInventoryR.string.bom_layer_cat_attachments
                            },
                        ),
                        selected = categoryFilter == cat,
                        onClick = { categoryFilter = cat },
                        modifier = Modifier.testTag("bom_filter_${cat.name.lowercase()}"),
                    )
                }
            }
        }
    }

    val stackAndAttachmentItems: LazyListScope.() -> Unit = {
        if (categoryFilter != LayerManagerCategory.ATTACHMENTS) {
            item(key = "sec_active_stacks") {
                val totalLayers = slotStacks.sumOf { it.layers.size }
                ThemedSectionTitle(
                    selectedChannelDiag?.let {
                        stringResource(
                            FeatureInventoryR.string.bom_layer_active_stacks_filtered,
                            totalLayers,
                            stringResource(it.spec.labelRes()),
                        )
                    } ?: stringResource(FeatureInventoryR.string.bom_layer_active_stacks, totalLayers),
                )
            }

            if (slotStacks.isEmpty()) {
                item(key = "no_matching_stacks") {
                    Text(
                        text = if (selectedBakeSlot != null) {
                            stringResource(
                                FeatureInventoryR.string.bom_layer_empty_channel_stacks,
                                selectedChannelDiag?.spec?.let { stringResource(it.labelRes()) }
                                    ?: stringResource(ViewerResourceBridge.stringResByName("bom_layer_this_channel")),
                            )
                        } else {
                            stringResource(FeatureInventoryR.string.bom_layer_empty_category_stacks)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                items(slotStacks, key = { "stack_${it.wearableType.name}" }) { stack ->
                    WearableSlotStackCard(
                        stack = stack,
                        actionsEnabled = canMutateOutfit,
                        onAddLayer = { openPicker(slot = stack.wearableType) },
                        onClearSlot = { pendingClearSlot = stack },
                        onMoveLayer = { itemId, delta ->
                            val result = runCatching { host.session.moveWearableLayerResult(itemId, delta) }
                                .getOrElse {
                                    if (it is CancellationException) throw it
                                    OutfitActionResult.Failed(
                                        it.toUserFacingError(context, fallbackResId = FeatureInventoryR.string.bom_layer_error_reorder),
                                    )
                                }
                            statusIsError = !result.isSuccess
                            status = InventoryActionLogic.formatOutfitActionResult(context, result) {
                                context.getString(FeatureInventoryR.string.bom_layer_status_reordered, context.getString(stack.wearableType.labelRes()))
                            }
                        },
                        onRemoveLayer = { layer ->
                            val result = runCatching { host.session.takeOffWearableItemResult(layer.itemId) }
                                .getOrElse {
                                    if (it is CancellationException) throw it
                                    OutfitActionResult.Failed(
                                        it.toUserFacingError(
                                            context,
                                            fallbackMessage = context.getString(
                                                FeatureInventoryR.string.bom_layer_error_remove,
                                                context.getString(stack.wearableType.labelRes()),
                                            ),
                                        ),
                                    )
                                }
                            statusIsError = !result.isSuccess
                            status = InventoryActionLogic.formatOutfitActionResult(context, result) {
                                context.getString(FeatureInventoryR.string.bom_layer_status_took_off, layer.name.ifBlank { context.getString(stack.wearableType.labelRes()) })
                            }
                        },
                    )
                }
            }

            if (quickEmptySlots.isNotEmpty()) {
                item(key = "quick_add_empty_slots") {
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                        ThemedSectionTitle(stringResource(FeatureInventoryR.string.bom_layer_add_unoccupied_slot))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            for (slot in quickEmptySlots) {
                                ThemedChip(
                                    label = stringResource(slot.labelRes()),
                                    icon = LinkpointIcons.Action.Add,
                                    enabled = canMutateOutfit,
                                    onClick = { openPicker(slot = slot) },
                                    modifier = Modifier.testTag("bom_quick_slot_${slot.rlvaName}"),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (categoryFilter == LayerManagerCategory.ALL || categoryFilter == LayerManagerCategory.ATTACHMENTS) {
            item(key = "sec_mesh_attachments") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedSectionTitle(
                        stringResource(FeatureInventoryR.string.bom_layer_mesh_attachments_title, attachmentSummaries.size),
                        modifier = Modifier.weight(1f),
                    )
                    ThemedChip(
                        label = stringResource(FeatureInventoryR.string.bom_layer_attach_mesh),
                        icon = LinkpointIcons.Action.Add,
                        enabled = canMutateOutfit,
                        onClick = { openPicker(slot = null, category = LayerManagerCategory.ATTACHMENTS) },
                        modifier = Modifier.testTag("bom_add_attachment_button"),
                    )
                }
            }
            if (attachmentSummaries.isEmpty()) {
                item(key = "no_attachments") {
                    Text(
                        text = stringResource(FeatureInventoryR.string.bom_layer_no_attachments),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                items(attachmentSummaries, key = { it.key }) { att ->
                    BomAttachmentSummaryItem(
                        host = host,
                        context = context,
                        att = att,
                        canMutateOutfit = canMutateOutfit,
                        rlvaEnabled = rlvaEnabled,
                        rlvaRestrictions = rlvaRestrictions,
                        wornAttachmentIds = wornAttachmentIds,
                        selfAttachmentRevision = selfAttachmentRevision,
                        activeLocaleTags = activeLocaleTags,
                        onStatus = { message, isError ->
                            statusIsError = isError
                            status = message
                        },
                    )
                }
            }
        }
    }

    BomLayerManagerTwoPaneContainer(
        modifier = modifier,
        controlsScrollState = controlsScrollState,
        stacksListState = stacksListState,
        controlsFocusController = controlsFocusController,
        bomContentPadding = bomContentPadding,
        bomListSpacing = bomListSpacing,
        movableControlsSlot = movableControlsSlot,
        stackAndAttachmentItems = stackAndAttachmentItems,
    )

    if (pickerOpen) {
        WardrobeLayerPickerSheet(
            host = host,
            initialSlot = pickerTargetSlot,
            initialCategory = pickerCategory,
            wornWearableIds = wornLayerIds,
            attachedIds = attachedTargetIds,
            wearEnabled = canMutateOutfit,
            onWearItem = { item, replaceSlot ->
                if (!canMutateOutfit) return@WardrobeLayerPickerSheet
                val resolvedItem = inv.resolveItem(item)
                val isAttachable = InventoryState.isAttachableAssetType(resolvedItem.assetType)
                if (isAttachable) {
                    val preview = host.session.previewAttachConflict(
                        item = item,
                        attachmentPt = 0,
                        add = !replaceSlot,
                    )
                    if (preview.requiresResolution) {
                        pickerOpen = false
                        pendingAttachConflict = preview
                        return@WardrobeLayerPickerSheet
                    }
                }
                val result = runCatching {
                    host.session.wearItemResult(item, replace = replaceSlot)
                }.getOrElse {
                    if (it is CancellationException) throw it
                    OutfitActionResult.Failed(
                        it.toUserFacingError(
                            context,
                            fallbackMessage = context.getString(FeatureInventoryR.string.bom_layer_error_equip, item.name),
                        ),
                    )
                }
                if (isAttachable && result is OutfitActionResult.AttachmentLimitReached) {
                    pickerOpen = false
                    val refreshedPreview = host.session.previewAttachConflict(
                        item = item,
                        attachmentPt = 0,
                        add = !replaceSlot,
                    )
                    if (refreshedPreview.requiresResolution) {
                        pendingAttachConflict = refreshedPreview
                        return@WardrobeLayerPickerSheet
                    }
                }
                statusIsError = !result.isSuccess
                status = InventoryActionLogic.formatOutfitActionResult(context, result) {
                    if (replaceSlot) {
                        context.getString(FeatureInventoryR.string.bom_layer_status_equipped, item.name)
                    } else {
                        context.getString(FeatureInventoryR.string.bom_layer_status_added_layer, item.name)
                    }
                }
                if (result.isSuccess) pickerOpen = false
            },
            onDismiss = { pickerOpen = false },
        )
    }

    OutfitsWornAttachPickerAndConflictHost(
        host = host,
        ctx = context,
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
        onStatus = { msg ->
            statusIsError = msg.isError
            status = msg.text
        },
    )

    if (alphaBodyMapOpen) {
        AlphaBodyMapSheet(
            host = host,
            onDismiss = { alphaBodyMapOpen = false },
            onSaved = { savedName ->
                statusIsError = false
                status = context.getString(FeatureInventoryR.string.alpha_body_map_saved_status, savedName)
            },
        )
    }

    sketchpadTargetSlot?.let { targetSlot ->
        val channelSpec = remember(targetSlot) {
            AvatarTextureSlots.BOM_CHANNELS.firstOrNull { it.bakedSlot == targetSlot }
        }
        val channelLabel = channelSpec?.let { stringResource(it.labelRes()) }
            ?: stringResource(ViewerResourceBridge.stringResByName("bom_layer_this_channel"))
        val maxTierDim = host.session.localTextures.maxDimension
        val canvasDim = resolveSketchpadCanvasDimension(maxTierDim)
        val initialOverlay = SecondLifeUvOverlay.fromBakedSlot(targetSlot).let {
            if (it == SecondLifeUvOverlay.NONE) SecondLifeUvOverlay.HEAD else it
        }
        FeatureInventoryHostBridge.modals.LocalTextureSketchpadDialog(
            host = host,
            displayName = "bom_${channelSpec?.shortLabel?.lowercase()?.replace(' ', '_') ?: targetSlot}_${System.currentTimeMillis() / 1000L}",
            initialUvOverlay = initialOverlay,
            initialLocalTextureId = localBomOverrides[targetSlot],
            targetSubtitle = stringResource(
                FeatureInventoryR.string.bom_layer_sketch_channel_subtitle,
                channelLabel,
                canvasDim,
                canvasDim,
                maxTierDim,
            ),
            onBoundLocalTexture = { entry ->
                val _ = host.applyLocalBomOverride(targetSlot, entry.id)
            },
            onPromoteToUpload = { id ->
                sketchpadTargetSlot = null
                val _ = host.promoteLocalTextureToUpload(id)
            },
            onDismiss = { sketchpadTargetSlot = null },
        )
    }

    pendingClearSlot?.let { slotStack ->
        val slotLabel = stringResource(slotStack.wearableType.labelRes())
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("bom_layer_clear_slot_confirm_title"), slotLabel),
            message = pluralStringResource(
                ViewerResourceBridge.pluralResByName("bom_layer_clear_slot_confirm_message"),
                slotStack.layers.size,
                slotStack.layers.size,
                slotLabel,
            ),
            confirmLabel = stringResource(FeatureInventoryR.string.bom_layer_clear_slot_confirm_action),
            confirmTestTag = "bom_clear_slot_confirm",
            dismissTestTag = "bom_clear_slot_dismiss",
            onConfirm = {
                pendingClearSlot = null
                val result = runCatching { host.session.takeOffWearableResult(slotStack.wearableType) }
                    .getOrElse {
                        if (it is CancellationException) throw it
                        OutfitActionResult.Failed(
                            it.toUserFacingError(
                                context,
                                fallbackMessage = context.getString(
                                    FeatureInventoryR.string.bom_layer_error_clear_slot,
                                    context.getString(slotStack.wearableType.labelRes()),
                                ),
                            ),
                        )
                    }
                statusIsError = !result.isSuccess
                status = InventoryActionLogic.formatOutfitActionResult(context, result) {
                    context.getString(FeatureInventoryR.string.bom_layer_status_cleared_slot, context.getString(slotStack.wearableType.labelRes()))
                }
            },
            onDismiss = { pendingClearSlot = null },
        )
    }
}

@Composable
private fun BomLayerManagerTwoPaneContainer(
    modifier: Modifier,
    controlsScrollState: androidx.compose.foundation.ScrollState,
    stacksListState: androidx.compose.foundation.lazy.LazyListState,
    controlsFocusController: MovableFocusController,
    bomContentPadding: androidx.compose.foundation.layout.PaddingValues,
    bomListSpacing: androidx.compose.ui.unit.Dp,
    movableControlsSlot: @Composable (Modifier) -> Unit,
    stackAndAttachmentItems: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val adaptiveSheetSpec = resolveAdaptiveSheetSpec(
            windowWidthDp = maxWidth,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            windowHeightDp = maxHeight,
        )
        controlsFocusController.onTransitionKey(adaptiveSheetSpec.twoColumn)
        PreserveScrollTopOnFold(
            folded = !adaptiveSheetSpec.twoColumn,
            isAtTop = { stacksListState.firstVisibleItemIndex == 0 && stacksListState.firstVisibleItemScrollOffset == 0 },
            requestScrollToTop = { stacksListState.requestScrollToItem(0) },
        )
        CompositionLocalProvider(LocalAdaptiveSheetSpec provides adaptiveSheetSpec) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (adaptiveSheetSpec.twoColumn) Modifier.testTag("bom_layer_manager_two_column") else Modifier),
                horizontalArrangement = if (adaptiveSheetSpec.twoColumn) Arrangement.spacedBy(bomListSpacing) else Arrangement.Start,
            ) {
                if (adaptiveSheetSpec.twoColumn) {
                    Column(
                        modifier = Modifier
                            .weight(0.44f)
                            .fillMaxHeight()
                            .verticalScroll(controlsScrollState)
                            .padding(bomContentPadding)
                            .testTag("bom_layer_manager_controls_column"),
                    ) {
                        movableControlsSlot(Modifier)
                    }
                }
                LazyColumn(
                    state = stacksListState,
                    modifier = (if (adaptiveSheetSpec.twoColumn) Modifier.weight(0.56f).fillMaxHeight() else Modifier.fillMaxSize())
                        .testTag("bom_layer_manager_stacks_column"),
                    contentPadding = bomContentPadding,
                    verticalArrangement = Arrangement.spacedBy(bomListSpacing),
                ) {
                    if (!adaptiveSheetSpec.twoColumn) {
                        item(key = "bom_controls_slot") {
                            movableControlsSlot(Modifier)
                        }
                    }
                    stackAndAttachmentItems()
                }
            }
        }
    }
}

@Composable
private fun BomAttachmentSummaryItem(
    host: ViewerHost,
    context: android.content.Context,
    att: WornAttachmentSummary,
    canMutateOutfit: Boolean,
    rlvaEnabled: Boolean,
    rlvaRestrictions: Any?,
    wornAttachmentIds: Set<java.util.UUID>,
    selfAttachmentRevision: Long,
    activeLocaleTags: String,
    onStatus: (message: String, isError: Boolean) -> Unit,
) {
    val canonicalPointName = remember(att.attachmentPoint) {
        if (att.attachmentPoint > 0) {
            AttachmentPoints.ALL
                .firstOrNull { it.first == att.attachmentPoint }
                ?.second
                ?.lowercase(Locale.ROOT)
                .orEmpty()
        } else {
            ""
        }
    }
    val gateState = rememberWornAttachmentRlvaGateState(
        session = host.session,
        context = context,
        canMutate = canMutateOutfit,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        wornAttachmentIds = wornAttachmentIds,
        selfAttachmentRevision = selfAttachmentRevision,
        activeLocaleTags = activeLocaleTags,
        liveLocalId = att.localId,
        detachItemId = att.detachItemId,
        isTemporary = att.isTemporary,
        resolvedPointName = canonicalPointName,
        hasDetachTarget = att.detachItemId != null || att.localId != null,
    )
    AttachmentSummaryRow(
        summary = att,
        detachEnabled = gateState.canDetach,
        detachBlockReason = gateState.detachBlockReason,
        onDetach = {
            val detachId = att.detachItemId
            val localId = att.localId
            if (detachId == null && localId == null) return@AttachmentSummaryRow
            val result = runCatching {
                when {
                    att.isTemporary && localId != null -> {
                        host.session.detachWornObjectResult(localId, canonicalPointName)
                    }

                    detachId != null -> {
                        val pointName = canonicalPointName.ifEmpty {
                            host.session.resolveAttachmentPointName(detachId).orEmpty()
                        }
                        host.session.detachInventoryItemResult(detachId, pointName)
                    }

                    localId != null -> {
                        host.session.detachWornObjectResult(localId, canonicalPointName)
                    }

                    else -> {
                        return@AttachmentSummaryRow
                    }
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                OutfitActionResult.Failed(
                    it.toUserFacingError(
                        context,
                        fallbackMessage = context.getString(FeatureInventoryR.string.bom_layer_error_detach, att.name),
                    ),
                )
            }
            onStatus(
                InventoryActionLogic.formatOutfitActionResult(context, result) {
                    context.getString(FeatureInventoryR.string.bom_layer_status_detached, att.name)
                },
                !result.isSuccess,
            )
        },
    )
}
