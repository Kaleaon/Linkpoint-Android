package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.core.scene.WearableTintSpec
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.poseStandControlItem
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun AppearanceEditorTab(
    host: ViewerHost,
    focusShapeSlotNonce: Int = 0,
    canModifyWearableOverride: ((WearableType, UUID?) -> Boolean)? = null,
    canSaveWearableInPlaceOverride: ((WearableType, UUID?) -> Boolean)? = null,
    saveWearableInPlaceAction: suspend (WearableType, LLWearable, ByteArray?, UUID?) -> UUID = { type, wearable, visualParams, itemId ->
        host.session.saveWearableInPlace(
            wearableType = type,
            wearable = wearable,
            visualParams = visualParams,
            itemId = itemId,
        )
    },
    saveWearableAsCopyAction: suspend (
        WearableType,
        LLWearable,
        String,
        ByteArray?,
        UUID?,
    ) -> app.linkpoint.core.model.WornWearable = { type, wearable, newName, visualParams, itemId ->
        host.session.saveWearableAsCopy(
            wearableType = type,
            wearable = wearable,
            newName = newName,
            visualParams = visualParams,
            itemId = itemId,
        )
    },
    saveAndSyncShapeAction: suspend (ByteArray, Boolean, String?) -> Boolean = { visualParams, saveAsNew, newShapeName ->
        host.session.saveAndSyncShape(
            visualParams = visualParams,
            saveAsNew = saveAsNew,
            newShapeName = newShapeName,
        )
    },
    rebakeAction: () -> Unit = { host.session.rebakeAvatarTextures() },
    fetchWornWearableAction: suspend (WearableType, UUID?) -> LLWearable? = { type, itemId ->
        host.session.fetchWornWearable(type, itemId)
    },
) {
    val selfId = host.session.selfId
    val ctx = LocalContext.current
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val hoverHeight by host.localHoverHeight.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val sessionSaveActive by host.session.appearanceSaveActive.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val pendingWearableEdit by host.pendingWearableEdit.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val loadingPreviewSlots by host.appearanceBomPreview.loadingTextureSlots.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(host) {
        val dirtyWearableTypes = host.appearanceDraft.state.value.dirtySlots
            .mapTo(LinkedHashSet()) { it.first }
        if (dirtyWearableTypes.isNotEmpty()) {
            host.appearanceBomPreview.reconcileMissingPreviews(dirtyWearableTypes)
        }
    }
    val cs = MaterialTheme.colorScheme
    val isConnected = connState == ConnectionState.CONNECTED
    val isSyncActive = syncState.isActive || sessionSaveActive
    val disconnectedMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_disconnected"))

    val baseSlots =
        remember {
            listOf(WearableType.SHAPE, WearableType.SKIN, WearableType.HAIR, WearableType.EYES)
        }
    val availableSlots =
        remember(wornWearables) {
            val wornClothing =
                wornWearables.entries
                    .asSequence()
                    .filter { (slot, layers) -> !slot.isBodyPart && layers.isNotEmpty() }
                    .map { it.key }
                    .sortedBy { it.code }
                    .toList()
            baseSlots + wornClothing
        }

    val shapeCategories = remember { VisualParams.SHAPE_CATEGORIES }
    val uiState = rememberAppearanceEditorUiState(shapeCategories)
    val selectedSlot = uiState.selectedSlot
    LaunchedEffect(focusShapeSlotNonce) {
        if (focusShapeSlotNonce > 0) {
            uiState.selectedSlot = WearableType.SHAPE
        }
    }
    LaunchedEffect(availableSlots) {
        if (uiState.selectedSlot !in availableSlots) {
            uiState.selectedSlot = WearableType.SHAPE
        }
    }

    val editorState by host.appearanceDraft.state.collectAsStateWithLifecycle()
    LaunchedEffect(selfId) {
        host.appearanceDraft.bindSelfId(selfId, host.session.scene.avatarAppearance(selfId))
    }
    LaunchedEffect(selfId, appearanceRevision) {
        val latest = host.session.scene.avatarAppearance(selfId)
        host.appearanceDraft.onAppearanceUpdate(selfId, latest)
    }
    val params = editorState.params
    val isMale = editorState.isMale

    LaunchedEffect(syncState) {
        if (syncState is AppearanceSyncState.Succeeded || syncState.isActive) {
            uiState.errorMessage = null
        }
    }

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val defaultShapeFallback = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_default_shape_name"))
    val baseShapeName = remember(wornShapeItem, wornWearables, defaultShapeFallback) {
        wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornWearables[WearableType.SHAPE]?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: defaultShapeFallback
    }
    val defaultNewShapeName = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_edited_shape_name"), baseShapeName).take(63)

    LaunchedEffect(pendingWearableEdit) {
        val request = pendingWearableEdit ?: return@LaunchedEffect
        val resolved = resolvePendingWearableEditTarget(request, availableSlots, wornWearables, uiState.selectedLayerIds)
        uiState.selectedSlot = resolved.selectedSlot
        uiState.selectedLayerIds = resolved.selectedLayerIds
        host.consumeWearableEdit(request.requestId)
    }
    val slotLayers = wornWearables[selectedSlot].orEmpty()
    val slotLayerIds = remember(slotLayers) { slotLayers.map { it.itemId } }
    val selectedLayerId = uiState.selectedLayerIds[selectedSlot]
    val wornEntry = slotLayers.firstOrNull { it.itemId == selectedLayerId } ?: slotLayers.lastOrNull()
    val wornItemId = wornEntry?.itemId
    val wornAssetId = wornEntry?.assetId
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    LaunchedEffect(splitSelection, isSplitDetailPaneActive, selectedSlot, wornItemId) {
        if (isSplitDetailPaneActive) {
            splitSelection.selectAppearanceSlot(
                wearableType = selectedSlot,
                itemId = wornItemId,
            )
        }
    }
    LaunchedEffect(selectedSlot, wornItemId) {
        uiState.lastFailedWearableSave = null
        uiState.showTintPickerDialog = false
    }
    LaunchedEffect(selectedSlot, wornItemId, slotLayerIds) {
        if (selectedSlot.allowsMultipleLayers) {
            val prevParams = host.appearanceDraft.state.value.previewParams
            val nextState = host.appearanceDraft.onActiveLayerSelected(
                slot = selectedSlot,
                itemId = wornItemId,
                layerOrder = slotLayerIds,
            )
            if (nextState.activeWearableFor(selectedSlot, wornItemId) != null &&
                !nextState.previewParams.contentEquals(prevParams)
            ) {
                applyShapePreviewToScene(
                    host = host,
                    selfId = selfId,
                    nextParams = nextState.previewParams,
                    authoritative = false,
                )
            }
        }
    }

    AppearanceWearableFetchEffect(
        host = host,
        selfId = selfId,
        selectedSlot = selectedSlot,
        wornItemId = wornItemId,
        wornAssetId = wornAssetId,
        layerOrder = slotLayerIds,
        loadRetryNonce = uiState.loadRetryNonce,
        fetchWornWearableAction = fetchWornWearableAction,
        onClearError = { uiState.errorMessage = null },
    )
    LaunchedEffect(editorState.wearableInvalidationRevision, selectedSlot, wornItemId) {
        if (editorState.wearableInvalidationRevision > 0L &&
            host.appearanceDraft.state.value.loadStateFor(selectedSlot, wornItemId) == null
        ) {
            uiState.loadRetryNonce++
        }
    }

    val slotLoadState = editorState.loadStateFor(selectedSlot, wornItemId)
    val loadingWearable = slotLoadState is WearableLoadState.Loading
    val wearableLoadFailed = slotLoadState is WearableLoadState.LoadFailed
    val activeWearable = editorState.activeWearableFor(selectedSlot, wornItemId)
    val isSlotDirty = editorState.isSlotDirty(selectedSlot, wornItemId)
    val canModify =
        wornEntry != null &&
            (
                canModifyWearableOverride?.invoke(selectedSlot, wornItemId)
                    ?: host.session.canModifyWearable(selectedSlot, wornItemId)
                ) &&
            (activeWearable?.permissions?.isModifiable != false)
    val canSaveInPlace =
        BodyShapeEditorLogic.canSaveWearableInPlace(
            loadState = slotLoadState,
            isSlotDirty = isSlotDirty,
            canModify = canModify,
            hasRequiredCap =
            isConnected &&
                (
                    canSaveWearableInPlaceOverride?.invoke(selectedSlot, wornItemId)
                        ?: host.session.canSaveWearableInPlace(selectedSlot, wornItemId)
                    ),
            saving = uiState.savingWearable,
            syncActive = isSyncActive,
        )
    val canEditSliders =
        BodyShapeEditorLogic.canEditWearableSliders(
            loadState = slotLoadState,
            hasActiveWearable = activeWearable != null,
            saving = uiState.savingWearable,
            syncActive = isSyncActive,
        )
    val canSaveAsCopy =
        BodyShapeEditorLogic.canSaveWearableAsCopy(
            isConnected = isConnected,
            selectedSlot = selectedSlot,
            hasActiveWearable = activeWearable != null,
            loading = loadingWearable,
            saving = uiState.savingWearable,
            syncActive = isSyncActive,
        )
    val canConfirmCopySave =
        BodyShapeEditorLogic.canConfirmWearableCopySave(
            isConnected = isConnected,
            hasActiveWearable = activeWearable != null,
            saving = uiState.savingWearable,
            syncActive = isSyncActive,
        )
    val canEditTextures =
        BodyShapeEditorLogic.canEditWearableTextures(
            hasActiveWearable = activeWearable != null,
            saving = uiState.savingWearable,
            syncActive = isSyncActive,
        )

    fun applyPreview(
        nextWearable: LLWearable?,
        nextParams: ByteArray,
        editedSpec: ShapeSliderSpec? = null,
    ) {
        val updatedState = host.appearanceDraft.onWearableEdited(selectedSlot, nextWearable, nextParams, wornItemId)
        uiState.statusMessage = null
        uiState.errorMessage = null
        applyShapePreviewToScene(
            host = host,
            selfId = selfId,
            nextParams = updatedState.previewParams,
            editedSpec = editedSpec,
            authoritative = false,
        )
        if (editedSpec != null && AvatarLayerCompositor.isWearableTintParam(selectedSlot, editedSpec.id)) {
            host.appearanceBomPreview.previewWearableChannels(
                wearableType = selectedSlot,
                debounceMs = AppearanceBomPreviewCoordinator.TINT_PREVIEW_DEBOUNCE_MS,
            )
        }
    }

    fun launchShapeSync(
        saveAsNew: Boolean,
        newName: String? = null,
    ) {
        if (isSyncActive || uiState.savingWearable || host.session.appearanceSaveActive.value) return
        if (!saveAsNew && slotLoadState !is WearableLoadState.Loaded) return
        uiState.statusMessage = null
        uiState.errorMessage = null
        uiState.savingWearable = true
        launchAppearanceTabShapeSync(
            host = host,
            context = ctx,
            selfId = selfId,
            isConnected = isConnected,
            disconnectedMessage = disconnectedMessage,
            fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_shape_sync_failed")),
            paramsToSave = host.appearanceDraft.state.value.params.copyOf(),
            itemIdToSave = wornItemId,
            activeShapeAtStart = activeWearable,
            saveAsNew = saveAsNew,
            newName = newName,
            saveAndSyncShapeAction = saveAndSyncShapeAction,
            onError = { uiState.errorMessage = it },
            onFinished = { uiState.savingWearable = false },
        )
    }

    fun discardCurrentSlot() {
        uiState.lastFailedWearableSave = null
        discardAppearanceEditorSlot(
            host = host,
            context = ctx,
            selfId = selfId,
            slot = selectedSlot,
            itemId = wornItemId,
            scope = scope,
            snack = snack,
            onStatus = { uiState.statusMessage = it },
            onClearError = { uiState.errorMessage = null },
        )
    }

    val groupedSliders =
        remember(selectedSlot, isMale) {
            BodyShapeEditorLogic.groupedSlidersForSlot(selectedSlot, isMale)
        }
    val shapeSliderCount = remember(groupedSliders) { groupedSliders.values.sumOf { it.size } }
    val configuration = LocalConfiguration.current
    val trimmedShapeQuery = uiState.shapeSearchQuery.trim()
    val visibleShapeSliders =
        remember(selectedSlot, uiState.selectedShapeCategory, trimmedShapeQuery, isMale, configuration) {
            BodyShapeEditorLogic.visibleSliders(
                slot = selectedSlot,
                selectedCategory = uiState.selectedShapeCategory,
                query = trimmedShapeQuery,
                isMale = isMale,
                labelResolver = { visualParamLabel(ctx, it) },
                categoryResolver = { appearanceCategoryLabel(ctx, it) },
            )
        }
    val textureSlots = remember(selectedSlot) { VisualParams.textureSlotsFor(selectedSlot) }
    val tintSpec = remember(selectedSlot) { VisualParams.tintSpecFor(selectedSlot) }
    val activeTint = remember(selectedSlot, activeWearable) {
        if (tintSpec == null) {
            Triple(1f, 1f, 1f)
        } else {
            AvatarLayerCompositor.extractWearableTint(selectedSlot, activeWearable?.parameters.orEmpty())
        }
    }
    val savedTint = remember(selectedSlot, wornItemId, editorState.savedWearables) {
        if (tintSpec == null) {
            Triple(1f, 1f, 1f)
        } else {
            val saved = editorState.savedWearables[selectedSlot to wornItemId]
                ?: if (!selectedSlot.allowsMultipleLayers) {
                    editorState.savedWearables.entries.firstOrNull { it.key.first == selectedSlot }?.value
                } else {
                    null
                }
            AvatarLayerCompositor.extractWearableTint(selectedSlot, saved?.parameters.orEmpty())
        }
    }
    val canResetTint = tintSpec != null && (
        !wearableTintsMatch(activeTint, savedTint) ||
            !wearableTintsMatch(activeTint, Triple(1f, 1f, 1f))
        )
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val textureProjection by produceState(
        initialValue = InventoryTextureProjection(),
        key1 = inv.items,
        key2 = activeLocaleTags,
        key3 = activeLocale,
    ) {
        value = projectInventoryTexturesOffMainThread(
            inv.items,
            Dispatchers.Default,
            locale = activeLocale,
        )
    }
    val inventoryTextures = textureProjection.textures
    val textureNameByAssetId = textureProjection.nameByAssetId

    val selectedSlotLabel = stringResource(selectedSlot.labelRes())
    val wearableDisplayName =
        activeWearable?.name?.takeIf { it.isNotBlank() }
            ?: wornEntry?.name?.takeIf { it.isNotBlank() }
            ?: selectedSlotLabel

    fun launchWearableInPlaceSave() {
        if (uiState.savingWearable || isSyncActive || host.session.appearanceSaveActive.value) return
        val wearableToSave = activeWearable ?: return
        uiState.savingWearable = true
        uiState.errorMessage = null
        uiState.statusMessage = null
        launchAppearanceTabWearableInPlaceSave(
            host = host,
            context = ctx,
            selfId = selfId,
            isConnected = isConnected,
            disconnectedMessage = disconnectedMessage,
            slotToSave = selectedSlot,
            wearableToSave = wearableToSave,
            itemIdToSave = wornItemId,
            displayNameToSave = wearableDisplayName,
            saveWearableInPlaceAction = saveWearableInPlaceAction,
            onStatus = { uiState.statusMessage = it },
            onError = { uiState.errorMessage = it },
            onFailedIntent = { uiState.lastFailedWearableSave = it },
            onFinished = { uiState.savingWearable = false },
        )
    }

    fun launchWearableCopySave(chosenName: String) {
        if (uiState.savingWearable || isSyncActive || host.session.appearanceSaveActive.value) return
        val wearableToCopy = activeWearable ?: return
        uiState.savingWearable = true
        uiState.errorMessage = null
        uiState.statusMessage = null
        launchAppearanceTabWearableCopySave(
            host = host,
            context = ctx,
            selfId = selfId,
            isConnected = isConnected,
            disconnectedMessage = disconnectedMessage,
            slotToCopy = selectedSlot,
            wearableToCopy = wearableToCopy,
            chosenName = chosenName,
            itemIdToCopy = wornItemId,
            saveWearableAsCopyAction = saveWearableAsCopyAction,
            onSelectNewLayer = { slot, newItemId ->
                uiState.selectedLayerIds = uiState.selectedLayerIds + (slot to newItemId)
            },
            onStatus = { uiState.statusMessage = it },
            onError = { uiState.errorMessage = it },
            onFailedIntent = { uiState.lastFailedWearableSave = it },
            onFinished = { uiState.savingWearable = false },
        )
    }
    val cardTitleRes =
        if (canModify) ViewerResourceBridge.stringResByName("settings_outfits_appearance_editable_title") else FeatureInventoryR.string.settings_outfits_appearance_readonly_title
    val cardTitle = stringResource(cardTitleRes, wearableDisplayName)
    val subtitleText =
        when {
            uiState.savingWearable || isSyncActive -> {
                stringResource(FeatureInventoryR.string.settings_outfits_appearance_saving_wearable)
            }

            loadingWearable -> {
                stringResource(FeatureInventoryR.string.settings_outfits_appearance_loading_wearable)
            }

            uiState.errorMessage != null -> {
                uiState.errorMessage!!
            }

            isSlotDirty -> {
                stringResource(FeatureInventoryR.string.settings_outfits_appearance_unsaved_changes)
            }

            uiState.statusMessage != null -> {
                uiState.statusMessage!!
            }

            !canModify -> {
                stringResource(FeatureInventoryR.string.settings_outfits_appearance_no_modify_hint)
            }

            else -> {
                stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_saved"))
            }
        }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("appearance_editor_list"),
            contentPadding = LocalLinkpointLook.current.densityTokens.screenContentPadding.withShellOverlayBottom(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            item(key = "appearance_slot_chips") {
                AppearanceSlotChipsRow(
                    availableSlots = availableSlots,
                    selectedSlot = selectedSlot,
                    editorState = editorState,
                    wornWearables = wornWearables,
                    enabled = !uiState.savingWearable && !isSyncActive,
                    onSelectSlot = { uiState.selectedSlot = it },
                )
            }

            if (selectedSlot.allowsMultipleLayers && slotLayers.size > 1) {
                item(key = "appearance_layer_chips_${selectedSlot.code}") {
                    AppearanceLayerChipsSection(
                        host = host,
                        selfId = selfId,
                        selectedSlot = selectedSlot,
                        selectedSlotLabel = selectedSlotLabel,
                        slotLayers = slotLayers,
                        slotLayerIds = slotLayerIds,
                        wornItemId = wornItemId,
                        editorState = editorState,
                        enabled = !uiState.savingWearable && !isSyncActive,
                        onSelectLayer = { layerId ->
                            uiState.selectedLayerIds = uiState.selectedLayerIds + (selectedSlot to layerId)
                        },
                    )
                }
            }

            poseStandControlItem(host, "appearance")
            item(key = "appearance_alpha_body_map_button") {
                ThemedButton(
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = { uiState.alphaBodyMapOpen = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("appearance_open_alpha_body_map_button"),
                ) {
                    Icon(LinkpointIcons.Avatar.Stand, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(LocalLinkpointLook.current.densityTokens.microSpacing))
                    Text(stringResource(FeatureInventoryR.string.bom_layer_alpha_body_map), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }

            item(key = "appearance_action_card") {
                AppearanceActionCard(
                    host = host,
                    uiState = uiState,
                    selectedSlot = selectedSlot,
                    wornEntry = wornEntry,
                    wornItemId = wornItemId,
                    wearableDisplayName = wearableDisplayName,
                    cardTitle = cardTitle,
                    subtitleText = subtitleText,
                    isSlotDirty = isSlotDirty,
                    isConnected = isConnected,
                    isSyncActive = isSyncActive,
                    loadingWearable = loadingWearable,
                    wearableLoadFailed = wearableLoadFailed,
                    canModify = canModify,
                    canSaveInPlace = canSaveInPlace,
                    canSaveAsCopy = canSaveAsCopy,
                    hasActiveWearable = activeWearable != null,
                    syncState = syncState,
                    disconnectedMessage = disconnectedMessage,
                    rebakeAction = rebakeAction,
                    onDiscard = ::discardCurrentSlot,
                    onLaunchShapeSync = ::launchShapeSync,
                    onLaunchWearableInPlaceSave = ::launchWearableInPlaceSave,
                    onLaunchWearableCopySave = ::launchWearableCopySave,
                )
            }

            if (selectedSlot == WearableType.SHAPE) {
                val hoverHeightExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT,
                    hoverHeightMeters = hoverHeight,
                    manualOverrides = uiState.manualSectionOverrides,
                )
                item(key = "shape_hover_height") {
                    ThemedAccordionSection(
                        title = stringResource(FeatureInventoryR.string.appearance_grid_hover_title),
                        summary = LocaleFormatters.formatSignedMeters(hoverHeight, locale = activeLocale),
                        expanded = hoverHeightExpanded,
                        onToggle = {
                            uiState.manualSectionOverrides = uiState.manualSectionOverrides + (
                                AppearanceEditorsDeclutterLogic.SECTION_HOVER_HEIGHT to !hoverHeightExpanded
                                )
                        },
                        hasActiveOverride = abs(hoverHeight) > 0.004f,
                        modifier = Modifier.testTag("appearance_hover_height_accordion"),
                    ) {
                        AppearanceShapeHoverHeightPanel(
                            host = host,
                            hoverHeight = hoverHeight,
                            activeLocale = activeLocale,
                        )
                    }
                }
                item(key = "shape_history_bar_item") {
                    BodyShapeHistoryBar(
                        editorState = editorState,
                        isSyncInProgress = uiState.savingWearable || isSyncActive,
                        onUndo = {
                            val nextState = host.appearanceDraft.onUndo()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            uiState.errorMessage = null
                            uiState.statusMessage = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_appearance_undid_edit"))
                        },
                        onRedo = {
                            val nextState = host.appearanceDraft.onRedo()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            uiState.errorMessage = null
                            uiState.statusMessage = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_appearance_redid_edit"))
                        },
                        onToggleCompare = {
                            val nextState = host.appearanceDraft.onToggleCompareBaseline()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            uiState.statusMessage = ctx.getString(
                                if (nextState.comparingBaseline) {
                                    ViewerResourceBridge.stringResByName("settings_outfits_appearance_comparing_baseline")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_outfits_appearance_showing_current_edits")
                                },
                            )
                        },
                    )
                }
                item(key = "shape_search_box") {
                    AppearanceShapeSearchBox(
                        host = host,
                        query = uiState.shapeSearchQuery,
                        shapeSliderCount = shapeSliderCount,
                        onQueryChange = { uiState.shapeSearchQuery = it },
                    )
                }
                item(key = "shape_category_chips") {
                    AppearanceShapeCategoryChips(
                        shapeCategories = shapeCategories,
                        groupedSliders = groupedSliders,
                        selectedShapeCategory = uiState.selectedShapeCategory,
                        trimmedShapeQuery = trimmedShapeQuery,
                        isMale = isMale,
                        onSelectCategory = { category ->
                            uiState.selectedShapeCategory = category
                            if (uiState.shapeSearchQuery.isNotEmpty()) uiState.shapeSearchQuery = ""
                        },
                    )
                }
                item(key = "shape_cat_title") {
                    AppearanceShapeCategoryHeadingRow(
                        host = host,
                        selfId = selfId,
                        wornItemId = wornItemId,
                        selectedShapeCategory = uiState.selectedShapeCategory,
                        trimmedShapeQuery = trimmedShapeQuery,
                        visibleSliderCount = visibleShapeSliders.size,
                        canEditSliders = canEditSliders,
                        scope = scope,
                        snack = snack,
                        onStatusChanged = { uiState.statusMessage = it },
                        onErrorCleared = { uiState.errorMessage = null },
                    )
                }
                if (visibleShapeSliders.isEmpty()) {
                    item(key = "shape_empty_search") {
                        Text(
                            text =
                            stringResource(
                                ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_empty"),
                                trimmedShapeQuery,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding),
                        )
                    }
                } else {
                    item(key = "appearance_shape_group_${uiState.selectedShapeCategory}_$trimmedShapeQuery") {
                        AppearanceShapeSlidersCard(
                            host = host,
                            selfId = selfId,
                            selectedSlot = selectedSlot,
                            wornItemId = wornItemId,
                            editorState = editorState,
                            activeWearable = activeWearable,
                            params = params,
                            visibleShapeSliders = visibleShapeSliders,
                            trimmedShapeQuery = trimmedShapeQuery,
                            canEditSliders = canEditSliders,
                            onStatusChanged = { uiState.statusMessage = it },
                            onErrorCleared = { uiState.errorMessage = null },
                        )
                    }
                }
            } else if (selectedSlot == WearableType.PHYSICS) {
                val trimmedPhysicsQuery = uiState.physicsSearchQuery.trim()
                val filteredPhysicsGroups =
                    if (trimmedPhysicsQuery.isEmpty()) {
                        groupedSliders
                    } else {
                        groupedSliders
                            .mapValues { (category, sliders) ->
                                if (
                                    category.contains(trimmedPhysicsQuery, ignoreCase = true) ||
                                    appearanceCategoryLabel(ctx, category).contains(trimmedPhysicsQuery, ignoreCase = true)
                                ) {
                                    sliders
                                } else {
                                    sliders.filter { spec ->
                                        spec.label.contains(trimmedPhysicsQuery, ignoreCase = true) ||
                                            visualParamLabel(ctx, spec).contains(trimmedPhysicsQuery, ignoreCase = true)
                                    }
                                }
                            }
                            .filterValues { it.isNotEmpty() }
                    }

                item(key = "physics_search_box") {
                    AppearancePhysicsSearchBox(
                        host = host,
                        query = uiState.physicsSearchQuery,
                        totalPhysicsSliders = shapeSliderCount,
                        onQueryChange = { uiState.physicsSearchQuery = it },
                    )
                }

                item(key = "physics_header_row") {
                    AppearancePhysicsHeaderRow(
                        host = host,
                        selfId = selfId,
                        wornItemId = wornItemId,
                        isMale = isMale,
                        canEditSliders = canEditSliders,
                        scope = scope,
                        snack = snack,
                        onApplyPreview = { wearable, nextParams -> applyPreview(wearable, nextParams) },
                        onStatusChanged = { uiState.statusMessage = it },
                        onErrorCleared = { uiState.errorMessage = null },
                    )
                }

                appearancePhysicsGroupItems(
                    host = host,
                    selfId = selfId,
                    uiState = uiState,
                    selectedSlot = selectedSlot,
                    wornItemId = wornItemId,
                    editorState = editorState,
                    activeWearable = activeWearable,
                    params = params,
                    filteredPhysicsGroups = filteredPhysicsGroups,
                    trimmedPhysicsQuery = trimmedPhysicsQuery,
                    canEditSliders = canEditSliders,
                )
            } else {
                if (tintSpec != null) {
                    item(key = "appearance_tint_card_${selectedSlot.code}") {
                        AppearanceWearableTintAccordion(
                            host = host,
                            selfId = selfId,
                            uiState = uiState,
                            selectedSlot = selectedSlot,
                            selectedSlotLabel = selectedSlotLabel,
                            wornItemId = wornItemId,
                            tintSpec = tintSpec,
                            activeTint = activeTint,
                            canEditSliders = canEditSliders,
                            canResetTint = canResetTint,
                            scope = scope,
                            snack = snack,
                        )
                    }
                }
                val groupedEntries = groupedSliders.entries.toList()
                groupedEntries.forEachIndexed { categoryIndex, (category, sliders) ->
                    item(key = "appearance_group_${selectedSlot.code}_$category") {
                        AppearanceWearableCategoryAccordion(
                            host = host,
                            selfId = selfId,
                            uiState = uiState,
                            selectedSlot = selectedSlot,
                            wornItemId = wornItemId,
                            editorState = editorState,
                            activeWearable = activeWearable,
                            params = params,
                            categoryIndex = categoryIndex,
                            category = category,
                            sliders = sliders,
                            canEditSliders = canEditSliders,
                        )
                    }
                }
            }

            if (textureSlots.isNotEmpty()) {
                item(key = "appearance_tex_card_${selectedSlot.code}") {
                    AppearanceTextureSlotsAccordion(
                        host = host,
                        uiState = uiState,
                        selectedSlot = selectedSlot,
                        selectedSlotLabel = selectedSlotLabel,
                        textureSlots = textureSlots,
                        activeWearable = activeWearable,
                        textureNameByAssetId = textureNameByAssetId,
                        loadingPreviewSlots = loadingPreviewSlots,
                        canEditTextures = canEditTextures,
                    )
                }
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    AppearanceEditorDialogs(
        host = host,
        selfId = selfId,
        uiState = uiState,
        selectedSlot = selectedSlot,
        selectedSlotLabel = selectedSlotLabel,
        wornItemId = wornItemId,
        wearableDisplayName = wearableDisplayName,
        defaultNewShapeName = defaultNewShapeName,
        activeWearable = activeWearable,
        params = params,
        canConfirmCopySave = canConfirmCopySave,
        canEditTextures = canEditTextures,
        inventoryTextures = inventoryTextures,
        tintSpec = tintSpec,
        activeTint = activeTint,
        onLaunchShapeSync = ::launchShapeSync,
        onLaunchWearableCopySave = ::launchWearableCopySave,
        onApplyPreview = { wearable, nextParams -> applyPreview(wearable, nextParams) },
    )
}

private fun LazyListScope.appearancePhysicsGroupItems(
    host: ViewerHost,
    selfId: UUID?,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    filteredPhysicsGroups: Map<String, List<ShapeSliderSpec>>,
    trimmedPhysicsQuery: String,
    canEditSliders: Boolean,
) {
    if (filteredPhysicsGroups.isEmpty()) {
        item(key = "physics_empty_search") {
            Text(
                text = stringResource(
                    FeatureInventoryR.string.settings_outfits_appearance_physics_search_empty,
                    trimmedPhysicsQuery,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding),
            )
        }
    } else {
        for ((category, sliders) in filteredPhysicsGroups) {
            val physicsSectionId = "physics_$category"
            val isExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                sectionId = physicsSectionId,
                isActiveCategory = category in uiState.expandedPhysicsGroups,
                hasMatchingSearchResults = sliders.isNotEmpty(),
                searchQuery = trimmedPhysicsQuery,
                manualOverrides = uiState.manualSectionOverrides,
            )
            item(key = "appearance_physics_group_$category") {
                AppearancePhysicsGroupCard(
                    host = host,
                    selfId = selfId,
                    selectedSlot = selectedSlot,
                    wornItemId = wornItemId,
                    editorState = editorState,
                    activeWearable = activeWearable,
                    params = params,
                    category = category,
                    sliders = sliders,
                    isExpanded = isExpanded,
                    canEditSliders = canEditSliders,
                    onToggleExpand = {
                        val nextExpanded = !isExpanded
                        uiState.manualSectionOverrides = uiState.manualSectionOverrides + (physicsSectionId to nextExpanded)
                        uiState.expandedPhysicsGroups = if (nextExpanded) {
                            uiState.expandedPhysicsGroups + category
                        } else {
                            uiState.expandedPhysicsGroups - category
                        }
                    },
                    onStatusChanged = { uiState.statusMessage = it },
                    onErrorCleared = { uiState.errorMessage = null },
                )
            }
        }
    }
}

@Composable
private fun AppearanceWearableTintAccordion(
    host: ViewerHost,
    selfId: UUID?,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    wornItemId: UUID?,
    tintSpec: WearableTintSpec,
    activeTint: Triple<Float, Float, Float>,
    canEditSliders: Boolean,
    canResetTint: Boolean,
    scope: kotlinx.coroutines.CoroutineScope,
    snack: SnackbarHostState,
) {
    val tintSectionId = AppearanceEditorsDeclutterLogic.SECTION_WEARABLE_TINT
    val tintExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
        sectionId = tintSectionId,
        manualOverrides = uiState.manualSectionOverrides,
    )
    ThemedAccordionSection(
        title = stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_section),
        expanded = tintExpanded,
        onToggle = {
            uiState.manualSectionOverrides = uiState.manualSectionOverrides + (tintSectionId to !tintExpanded)
        },
        hasActiveOverride = canResetTint,
        modifier = Modifier.testTag("appearance_tint_accordion"),
    ) {
        AppearanceWearableTintSection(
            host = host,
            selfId = selfId,
            selectedSlot = selectedSlot,
            selectedSlotLabel = selectedSlotLabel,
            wornItemId = wornItemId,
            tintSpec = tintSpec,
            activeTint = activeTint,
            canEditSliders = canEditSliders,
            canResetTint = canResetTint,
            scope = scope,
            snack = snack,
            onPickColor = { uiState.showTintPickerDialog = true },
            onStatusChanged = { uiState.statusMessage = it },
            onErrorCleared = { uiState.errorMessage = null },
        )
    }
}

@Composable
private fun AppearanceWearableCategoryAccordion(
    host: ViewerHost,
    selfId: UUID?,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    categoryIndex: Int,
    category: String,
    sliders: List<ShapeSliderSpec>,
    canEditSliders: Boolean,
) {
    val sectionId = "wearable_${selectedSlot.code}_$category"
    val isCategoryExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
        sectionId = sectionId,
        isActiveCategory = categoryIndex == 0,
        manualOverrides = uiState.manualSectionOverrides,
    )
    val modifiedCount = sliders.count { editorState.isSliderModifiedFromBaseline(it) }
    ThemedAccordionSection(
        title = shapeCategoryLabel(category),
        expanded = isCategoryExpanded,
        onToggle = {
            uiState.manualSectionOverrides = uiState.manualSectionOverrides + (sectionId to !isCategoryExpanded)
        },
        count = sliders.size,
        activeCount = modifiedCount,
        activeBadgeText = if (modifiedCount > 0) {
            stringResource(
                ViewerResourceBridge.stringResByName("world_poser_modified_badge_legend", "%1\$d modified"),
                modifiedCount,
            )
        } else {
            null
        },
        modifier = Modifier.testTag("appearance_cat_accordion_${selectedSlot.code}_$category"),
    ) {
        AppearanceWearableCategorySlidersCard(
            host = host,
            selfId = selfId,
            selectedSlot = selectedSlot,
            wornItemId = wornItemId,
            editorState = editorState,
            activeWearable = activeWearable,
            params = params,
            sliders = sliders,
            canEditSliders = canEditSliders,
            onStatusChanged = { uiState.statusMessage = it },
            onErrorCleared = { uiState.errorMessage = null },
        )
    }
}

@Composable
private fun AppearanceTextureSlotsAccordion(
    host: ViewerHost,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    textureSlots: List<WearableTextureSlotSpec>,
    activeWearable: LLWearable?,
    textureNameByAssetId: Map<UUID, String>,
    loadingPreviewSlots: Set<Int>,
    canEditTextures: Boolean,
) {
    val texSectionId = AppearanceEditorsDeclutterLogic.SECTION_TEXTURE_SLOTS
    val texExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
        sectionId = texSectionId,
        manualOverrides = uiState.manualSectionOverrides,
    )
    ThemedAccordionSection(
        title = stringResource(FeatureInventoryR.string.settings_outfits_appearance_textures_section, selectedSlotLabel),
        expanded = texExpanded,
        onToggle = {
            uiState.manualSectionOverrides = uiState.manualSectionOverrides + (texSectionId to !texExpanded)
        },
        count = textureSlots.size,
        modifier = Modifier.testTag("appearance_tex_accordion_${selectedSlot.code}"),
    ) {
        AppearanceTextureSlotsCard(
            host = host,
            textureSlots = textureSlots,
            activeWearable = activeWearable,
            textureNameByAssetId = textureNameByAssetId,
            loadingPreviewSlots = loadingPreviewSlots,
            canEditTextures = canEditTextures,
            onPickTexture = { slotSpec, initialUuid ->
                uiState.manualTextureUuid = initialUuid
                uiState.pickingTextureSlot = slotSpec
            },
        )
    }
}

@Composable
private fun AppearanceSlotChipsRow(
    availableSlots: List<WearableType>,
    selectedSlot: WearableType,
    editorState: BodyShapeEditorState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    enabled: Boolean,
    onSelectSlot: (WearableType) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        contentPadding = PaddingValues(horizontal = 2.dp),
        modifier = Modifier.fillMaxWidth().testTag("appearance_slot_chips"),
    ) {
        items(availableSlots, key = { it.code }) { slot ->
            val isSelected = slot == selectedSlot
            val chipHasDirty = editorState.hasDirtyLayerInSlot(slot)
            val layerCount = wornWearables[slot].orEmpty().size
            val slotTitle = stringResource(slot.labelRes()).let { lbl ->
                if (slot.allowsMultipleLayers && layerCount > 1) "$lbl ($layerCount)" else lbl
            }
            ThemedClickableSurface(
                onClick = { onSelectSlot(slot) },
                enabled = enabled,
                shape = LocalLinkpointLook.current.chipShape,
                color = if (isSelected) cs.primaryContainer else cs.surfaceContainer,
                contentColor = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                borderColor = null,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("appearance_slot_${slot.name.lowercase()}"),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                ) {
                    Text(
                        text = if (chipHasDirty) "$slotTitle •" else slotTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceLayerChipsSection(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    selectedSlotLabel: String,
    slotLayers: List<WornWearable>,
    slotLayerIds: List<UUID>,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    enabled: Boolean,
    onSelectLayer: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedAdaptiveKeyValueRow(
            modifier = Modifier.padding(horizontal = 2.dp),
            labelWeight = 0.6f,
            valueWeight = 0.4f,
            rowVerticalAlignment = Alignment.CenterVertically,
            label = { labelModifier ->
                Text(
                    text = stringResource(FeatureInventoryR.string.settings_outfits_appearance_layers_header),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                    modifier = labelModifier,
                )
            },
            value = { valueModifier ->
                Text(
                    text =
                    pluralStringResource(
                        FeatureInventoryR.plurals.settings_outfits_appearance_layers_active_count,
                        slotLayers.size,
                        slotLayers.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = valueModifier,
                )
            },
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            contentPadding = PaddingValues(horizontal = 2.dp),
            modifier = Modifier.fillMaxWidth().testTag("appearance_layer_chips"),
        ) {
            itemsIndexed(slotLayers, key = { _, layer -> layer.itemId }) { index, layer ->
                val isLayerSelected = layer.itemId == wornItemId
                val isLayerDirty = editorState.isSlotDirty(selectedSlot, layer.itemId)
                val layerName = layer.name.ifBlank { selectedSlotLabel }
                val chipLabel = "${index + 1}. $layerName"
                ThemedChip(
                    selected = isLayerSelected,
                    enabled = enabled,
                    onClick = {
                        onSelectLayer(layer.itemId)
                        val nextState = host.appearanceDraft.onActiveLayerSelected(
                            slot = selectedSlot,
                            itemId = layer.itemId,
                            layerOrder = slotLayerIds,
                        )
                        if (nextState.activeWearableFor(selectedSlot, layer.itemId) != null) {
                            applyShapePreviewToScene(
                                host = host,
                                selfId = selfId,
                                nextParams = nextState.previewParams,
                                authoritative = false,
                            )
                        }
                    },
                    label = {
                        Text(
                            text = if (isLayerDirty) "$chipLabel •" else chipLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("appearance_layer_${selectedSlot.name.lowercase()}_$index"),
                )
            }
        }
    }
}

@Composable
private fun AppearanceActionCard(
    host: ViewerHost,
    uiState: AppearanceEditorUiState,
    selectedSlot: WearableType,
    wornEntry: WornWearable?,
    wornItemId: UUID?,
    wearableDisplayName: String,
    cardTitle: String,
    subtitleText: String,
    isSlotDirty: Boolean,
    isConnected: Boolean,
    isSyncActive: Boolean,
    loadingWearable: Boolean,
    wearableLoadFailed: Boolean,
    canModify: Boolean,
    canSaveInPlace: Boolean,
    canSaveAsCopy: Boolean,
    hasActiveWearable: Boolean,
    syncState: AppearanceSyncState,
    disconnectedMessage: String,
    rebakeAction: () -> Unit,
    onDiscard: () -> Unit,
    onLaunchShapeSync: (Boolean, String?) -> Unit,
    onLaunchWearableInPlaceSave: () -> Unit,
    onLaunchWearableCopySave: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("appearance_action_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = cardTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color =
                        when {
                            uiState.errorMessage != null -> contentCs.error
                            isSlotDirty -> contentCs.primary
                            else -> contentCs.onSurfaceVariant
                        },
                        modifier = Modifier.linkpointPoliteStatus().testTag("appearance_status_text"),
                    )
                }
                ThemedButton(
                    enabled = isSlotDirty && !uiState.savingWearable && !isSyncActive,
                    variant = ThemedButtonVariant.TEXT,
                    onClick = onDiscard,
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("appearance_discard"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_discard))
                }
            }
            if (wearableLoadFailed) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureInventoryR.string.settings_outfits_appearance_wearable_load_failed),
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.ErrorOutline,
                    modifier = Modifier.testTag("appearance_load_error_banner"),
                    trailingAction = {
                        ThemedButton(
                            onClick = { uiState.loadRetryNonce++ },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("appearance_load_retry_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_retry")))
                        }
                    },
                )
            }
            AppearanceEditorSyncStatusBanner(
                syncState = syncState,
                errorMessage = uiState.errorMessage,
                isConnected = isConnected,
                selectedSlot = selectedSlot,
                onSaveAsNewShape = { uiState.showSaveAsDialog = true },
                onRetry = {
                    when (
                        val action =
                            resolveAppearanceEditorRetryAction(
                                selectedSlot = selectedSlot,
                                wornItemId = wornItemId,
                                syncState = syncState,
                                lastFailedWearableSave = uiState.lastFailedWearableSave,
                                canModify = canModify,
                                hasActiveWearable = hasActiveWearable,
                                savingWearable = uiState.savingWearable,
                                isSyncActive = isSyncActive,
                                shapeSyncRetryRequest = host.appearanceDraft.state.value.shapeSyncRetryRequest,
                            )
                    ) {
                        AppearanceEditorRetryAction.Ignore -> Unit

                        AppearanceEditorRetryAction.Rebake -> {
                            uiState.errorMessage = null
                            uiState.statusMessage = null
                            executeRebakeAction(
                                isConnected = isConnected,
                                disconnectedError = disconnectedMessage,
                                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("bom_layer_error_rebake_unavailable")),
                                context = ctx,
                            ) { rebakeAction() }?.let {
                                uiState.errorMessage = it
                            }
                        }

                        AppearanceEditorRetryAction.RetryShapeInPlace -> {
                            uiState.errorMessage = null
                            uiState.statusMessage = null
                            onLaunchShapeSync(false, null)
                        }

                        is AppearanceEditorRetryAction.RetryShapeSaveAsNew -> {
                            uiState.errorMessage = null
                            uiState.statusMessage = null
                            onLaunchShapeSync(true, action.newShapeName)
                        }

                        AppearanceEditorRetryAction.RetryWearableInPlace -> {
                            onLaunchWearableInPlaceSave()
                        }

                        is AppearanceEditorRetryAction.RetryWearableCopy -> {
                            onLaunchWearableCopySave(action.chosenName)
                        }

                        AppearanceEditorRetryAction.OpenSaveCopyDialog -> {
                            uiState.copyNameDraft =
                                ctx.getString(
                                    ViewerResourceBridge.stringResByName("settings_outfits_appearance_wearable_copy_name"),
                                    wearableDisplayName,
                                ).take(63)
                            uiState.showSaveCopyDialog = true
                        }
                    }
                },
            )
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureInventoryR.string.settings_outfits_appearance_save),
                        onClick = onLaunchWearableInPlaceSave,
                        enabled = canSaveInPlace,
                        testTag = "appearance_save",
                    ),
                    AdaptiveCardButtonAction(
                        label = if (selectedSlot == WearableType.SHAPE) {
                            stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_save_as_new_shape"))
                        } else {
                            stringResource(FeatureInventoryR.string.settings_outfits_appearance_save_as_copy)
                        },
                        onClick = {
                            if (selectedSlot == WearableType.SHAPE) {
                                uiState.showSaveAsDialog = true
                            } else {
                                uiState.copyNameDraft =
                                    ctx.getString(
                                        ViewerResourceBridge.stringResByName("settings_outfits_appearance_wearable_copy_name"),
                                        wearableDisplayName,
                                    ).take(63)
                                uiState.showSaveCopyDialog = true
                            }
                        },
                        enabled = canSaveAsCopy,
                        variant = if (!canModify && !loadingWearable && wornEntry != null) {
                            ThemedButtonVariant.PRIMARY
                        } else {
                            ThemedButtonVariant.OUTLINED
                        },
                        icon = LinkpointIcons.Action.Copy,
                        testTag = if (selectedSlot == WearableType.SHAPE) {
                            "shape_save_as_new"
                        } else {
                            "appearance_save_as_copy"
                        },
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
            )
            if (selectedSlot == WearableType.SHAPE || selectedSlot == WearableType.PHYSICS) {
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_3d_preview")),
                    icon = LinkpointIcons.World.Object3d,
                    active = true,
                    onClick = {
                        host.requestAppNavigation(
                            tab = "WORLD",
                            worldTool = "BODY_SHAPE",
                            zenMode = false,
                        )
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(
                            if (selectedSlot == WearableType.SHAPE) {
                                "shape_open_live_preview"
                            } else {
                                "physics_open_live_preview"
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun AppearanceShapeHoverHeightPanel(
    host: ViewerHost,
    hoverHeight: Float,
    activeLocale: Locale,
) {
    val cs = MaterialTheme.colorScheme
    ThemedToolPanel(
        title = stringResource(FeatureInventoryR.string.appearance_grid_hover_title),
        subtitle = stringResource(FeatureInventoryR.string.appearance_grid_hover_subtitle),
    ) {
        AdaptiveCompactEntityHeader(
            title = {
                Text(
                    text = LocaleFormatters.formatSignedMeters(hoverHeight, locale = activeLocale),
                    style = MaterialTheme.typography.headlineSmall,
                    color = cs.primary,
                    modifier = Modifier.testTag("shape_hover_value"),
                )
            },
            trailing = {
                ThemedButton(
                    onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                    enabled = abs(hoverHeight) > 0.004f,
                    modifier =
                    Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_hover_reset"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureInventoryR.string.world_quick_prefs_reset_0_00m))
                }
            },
        )
        ThemedLabeledSlider(
            label = stringResource(FeatureInventoryR.string.appearance_grid_hover_title),
            value = hoverHeight.coerceIn(-2.0f, 2.0f),
            onValueChange = { next ->
                val snapped = if (abs(next) < 0.015f) 0f else next
                host.setLocalHoverHeight(snapped)
            },
            valueRange = -2.0f..2.0f,
            unit = SliderValueUnit.METERS,
            valueFormatter = { LocaleFormatters.formatSignedMeters(it, locale = activeLocale) },
            showHeader = false,
            sliderModifier = Modifier.testTag("shape_hover_slider"),
        )
        ThemedAdaptiveKeyValueRow(
            labelWeight = 0.5f,
            valueWeight = 0.5f,
            rowVerticalAlignment = Alignment.CenterVertically,
            label = { labelModifier ->
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("appearance_grid_hover_min")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = labelModifier,
                )
            },
            value = { valueModifier ->
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("appearance_grid_hover_max")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = valueModifier,
                )
            },
        )
        AdaptiveActionButtonGroup(
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
            verticalAlignment = Alignment.CenterVertically,
        ) { buttonModifier ->
            ThemedButton(
                onClick = {
                    host.setLocalHoverHeight(hoverHeight - 0.01f, syncImmediately = true)
                },
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_hover_minus"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("hover_height_decrease_cd")),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("appearance_grid_hover_step_minus")))
            }
            ThemedButton(
                onClick = {
                    host.setLocalHoverHeight(hoverHeight + 0.01f, syncImmediately = true)
                },
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_hover_plus"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("hover_height_increase_cd")),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("appearance_grid_hover_step_plus")))
            }
        }
    }
}

@Composable
private fun AppearanceShapeSearchBox(
    host: ViewerHost,
    query: String,
    shapeSliderCount: Int,
    onQueryChange: (String) -> Unit,
) {
    ThemedSearchTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier =
        Modifier
            .fillMaxWidth()
            .worldTextInputFocus(
                host.worldInput,
            ).testTag("appearance_shape_search"),
        singleLine = true,
        accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_label")),
        placeholder = {
            Text(
                pluralStringResource(
                    ViewerResourceBridge.pluralResByName("settings_outfits_appearance_shape_search_placeholder"),
                    shapeSliderCount,
                    shapeSliderCount,
                ),
            )
        },
        leadingIcon = {
            Icon(
                LinkpointIcons.Action.Search,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon =
        if (query.isNotEmpty()) {
            {
                ThemedIconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription =
                        stringResource(
                            ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_clear_cd"),
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun AppearanceShapeCategoryChips(
    shapeCategories: List<String>,
    groupedSliders: Map<String, List<ShapeSliderSpec>>,
    selectedShapeCategory: String,
    trimmedShapeQuery: String,
    isMale: Boolean,
    onSelectCategory: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().testTag("appearance_shape_category_row"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            items(shapeCategories, key = { it }) { category ->
                val count = groupedSliders[category]?.size ?: 0
                ThemedChip(
                    selected = trimmedShapeQuery.isEmpty() && selectedShapeCategory == category,
                    onClick = { onSelectCategory(category) },
                    label = { Text("${shapeCategoryLabel(category)} ($count)") },
                    modifier = Modifier.testTag("appearance_shape_cat_chip_$category"),
                )
            }
        }
        Text(
            text = stringResource(BodyShapeEditorLogic.sexFilterCaptionRes(isMale)),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("appearance_sex_filter_caption"),
        )
    }
}

@Composable
private fun AppearanceShapeCategoryHeadingRow(
    host: ViewerHost,
    selfId: UUID?,
    wornItemId: UUID?,
    selectedShapeCategory: String,
    trimmedShapeQuery: String,
    visibleSliderCount: Int,
    canEditSliders: Boolean,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val ctx = LocalContext.current
    val heading =
        if (trimmedShapeQuery.isNotEmpty()) {
            stringResource(
                ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_matches_heading"),
                visibleSliderCount,
            )
        } else {
            "${shapeCategoryLabel(selectedShapeCategory)} ($visibleSliderCount)"
        }
    AdaptiveCompactEntityHeader(
        title = {
            ThemedSectionTitle(heading)
        },
        trailing = {
            ThemedButton(
                onClick = {
                    val itemId = wornItemId
                    val current = host.appearanceDraft.state.value
                    val settled = current.onSliderDragFinished()
                    val previousWearable = current.activeWearableFor(WearableType.SHAPE, itemId)
                    val previousParams = current.params.copyOf()
                    val wasSlotDirty = current.isSlotDirty(WearableType.SHAPE, itemId)
                    val previousUndoStack = settled.undoStack
                    val previousRedoStack = settled.redoStack
                    val nextState = host.appearanceDraft.onResetNeutral(itemId)
                    val expectedSlotRevision = nextState.slotRevisionFor(WearableType.SHAPE, itemId)
                    onStatusChanged(ctx.getString(FeatureInventoryR.string.social_outfits_status_reset_sliders))
                    onErrorCleared()
                    applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.params)
                    val msg = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_reset_shape_undo"))
                    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action"))
                    scope.launch {
                        val _ = showUndoSnackbar(snack, msg, undoLabel) {
                            val beforeRestore = host.appearanceDraft.state.value
                            val restored =
                                host.appearanceDraft.restoreSlotSnapshot(
                                    slot = WearableType.SHAPE,
                                    previousWearable = previousWearable,
                                    previousParams = previousParams,
                                    wasSlotDirty = wasSlotDirty,
                                    itemId = itemId,
                                    expectedSlotRevision = expectedSlotRevision,
                                    previousUndoStack = previousUndoStack,
                                    previousRedoStack = previousRedoStack,
                                )
                            if (restored === beforeRestore) return@showUndoSnackbar
                            onStatusChanged(ctx.getString(FeatureInventoryR.string.social_outfits_status_restored_sliders))
                            onErrorCleared()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
                        }
                    }
                },
                enabled = canEditSliders,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_reset_neutral")))
            }
        },
    )
}

@Composable
private fun AppearanceShapeSlidersCard(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    visibleShapeSliders: List<ShapeSliderSpec>,
    trimmedShapeQuery: String,
    canEditSliders: Boolean,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (spec in visibleShapeSliders) {
                val isWearableHover = spec.id == VisualParams.PARAM_ID_HOVER
                val baseLabel = visualParamLabel(spec)
                AppearanceVisualParamSlider(
                    host = host,
                    selfId = selfId,
                    selectedSlot = selectedSlot,
                    wornItemId = wornItemId,
                    editorState = editorState,
                    activeWearable = activeWearable,
                    params = params,
                    spec = spec,
                    enabled = canEditSliders,
                    label =
                    if (trimmedShapeQuery.isNotEmpty()) {
                        "$baseLabel (${shapeCategoryLabel(spec.category)})"
                    } else {
                        baseLabel
                    },
                    resetStatusLabel = baseLabel,
                    summary =
                    if (isWearableHover) {
                        stringResource(ViewerResourceBridge.stringResByName("appearance_wearable_shape_hover_summary"))
                    } else {
                        BodyShapeEditorLogic.sliderSummaryRes(spec)?.let { stringResource(it) }
                    },
                    isWearableHover = isWearableHover,
                    onStatusChanged = onStatusChanged,
                    onErrorCleared = onErrorCleared,
                )
            }
        }
    }
}
