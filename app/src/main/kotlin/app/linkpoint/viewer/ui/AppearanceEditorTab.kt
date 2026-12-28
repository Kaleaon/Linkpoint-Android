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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderNumericInputConfig
import app.linkpoint.viewer.ui.components.SliderNumericInputMode
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.poseStandControlItem
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun AppearanceEditorTab(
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
    val disconnectedMessage = stringResource(R.string.settings_outfits_appearance_shape_disconnected)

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

    var selectedSlot by rememberSaveable { mutableStateOf(WearableType.SHAPE) }
    LaunchedEffect(focusShapeSlotNonce) {
        if (focusShapeSlotNonce > 0) {
            selectedSlot = WearableType.SHAPE
        }
    }
    LaunchedEffect(availableSlots) {
        if (selectedSlot !in availableSlots) {
            selectedSlot = WearableType.SHAPE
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
    val shapeCategories = remember { VisualParams.SHAPE_CATEGORIES }
    var selectedShapeCategory by rememberSaveable { mutableStateOf(shapeCategories.first()) }
    var shapeSearchQuery by rememberSaveable { mutableStateOf("") }
    var physicsSearchQuery by rememberSaveable { mutableStateOf("") }
    var expandedPhysicsGroups by rememberSaveable {
        mutableStateOf(
            setOf(
                VisualParams.PHYSICS_CAT_BREAST_BOUNCE,
                VisualParams.PHYSICS_CAT_BELLY_BOUNCE,
            ),
        )
    }

    var loadRetryNonce by remember { mutableIntStateOf(0) }
    var savingWearable by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lastFailedWearableSave by remember { mutableStateOf<FailedWearableSaveIntent?>(null) }
    LaunchedEffect(syncState) {
        if (syncState is AppearanceSyncState.Succeeded || syncState.isActive) {
            errorMessage = null
        }
    }
    var showSaveCopyDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var copyNameDraft by remember { mutableStateOf("") }
    var pickingTextureSlot by remember { mutableStateOf<WearableTextureSlotSpec?>(null) }
    var manualTextureUuid by remember { mutableStateOf("") }
    var showTintPickerDialog by remember { mutableStateOf(false) }
    var alphaBodyMapOpen by remember { mutableStateOf(false) }

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val defaultShapeFallback = stringResource(R.string.settings_outfits_default_shape_name)
    val baseShapeName = remember(wornShapeItem, wornWearables, defaultShapeFallback) {
        wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornWearables[WearableType.SHAPE]?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: defaultShapeFallback
    }
    val defaultNewShapeName = stringResource(R.string.settings_outfits_edited_shape_name, baseShapeName).take(63)

    var selectedLayerIds by remember { mutableStateOf<Map<WearableType, UUID>>(emptyMap()) }
    LaunchedEffect(pendingWearableEdit) {
        val request = pendingWearableEdit ?: return@LaunchedEffect
        val resolved = resolvePendingWearableEditTarget(request, availableSlots, wornWearables, selectedLayerIds)
        selectedSlot = resolved.selectedSlot
        selectedLayerIds = resolved.selectedLayerIds
        host.consumeWearableEdit(request.requestId)
    }
    val slotLayers = wornWearables[selectedSlot].orEmpty()
    val slotLayerIds = remember(slotLayers) { slotLayers.map { it.itemId } }
    val selectedLayerId = selectedLayerIds[selectedSlot]
    val wornEntry = slotLayers.firstOrNull { it.itemId == selectedLayerId } ?: slotLayers.lastOrNull()
    val wornItemId = wornEntry?.itemId
    val wornAssetId = wornEntry?.assetId
    LaunchedEffect(selectedSlot, wornItemId) {
        lastFailedWearableSave = null
        showTintPickerDialog = false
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
        loadRetryNonce = loadRetryNonce,
        fetchWornWearableAction = fetchWornWearableAction,
        onClearError = { errorMessage = null },
    )
    LaunchedEffect(editorState.wearableInvalidationRevision, selectedSlot, wornItemId) {
        if (editorState.wearableInvalidationRevision > 0L &&
            host.appearanceDraft.state.value.loadStateFor(selectedSlot, wornItemId) == null
        ) {
            loadRetryNonce++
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
            saving = savingWearable,
            syncActive = isSyncActive,
        )
    val canEditSliders =
        BodyShapeEditorLogic.canEditWearableSliders(
            loadState = slotLoadState,
            hasActiveWearable = activeWearable != null,
            saving = savingWearable,
            syncActive = isSyncActive,
        )
    val canSaveAsCopy =
        BodyShapeEditorLogic.canSaveWearableAsCopy(
            isConnected = isConnected,
            selectedSlot = selectedSlot,
            hasActiveWearable = activeWearable != null,
            loading = loadingWearable,
            saving = savingWearable,
            syncActive = isSyncActive,
        )
    val canConfirmCopySave =
        BodyShapeEditorLogic.canConfirmWearableCopySave(
            isConnected = isConnected,
            hasActiveWearable = activeWearable != null,
            saving = savingWearable,
            syncActive = isSyncActive,
        )
    val canEditTextures =
        BodyShapeEditorLogic.canEditWearableTextures(
            hasActiveWearable = activeWearable != null,
            saving = savingWearable,
            syncActive = isSyncActive,
        )

    fun applyPreview(
        nextWearable: LLWearable?,
        nextParams: ByteArray,
        editedSpec: ShapeSliderSpec? = null,
    ) {
        val updatedState = host.appearanceDraft.onWearableEdited(selectedSlot, nextWearable, nextParams, wornItemId)
        statusMessage = null
        errorMessage = null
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
        if (isSyncActive || savingWearable || host.session.appearanceSaveActive.value) return
        if (!saveAsNew && slotLoadState !is WearableLoadState.Loaded) return
        statusMessage = null
        errorMessage = null
        savingWearable = true
        launchAppearanceTabShapeSync(
            host = host,
            context = ctx,
            selfId = selfId,
            isConnected = isConnected,
            disconnectedMessage = disconnectedMessage,
            fallbackError = ctx.getString(R.string.settings_outfits_error_shape_sync_failed),
            paramsToSave = host.appearanceDraft.state.value.params.copyOf(),
            itemIdToSave = wornItemId,
            activeShapeAtStart = activeWearable,
            saveAsNew = saveAsNew,
            newName = newName,
            saveAndSyncShapeAction = saveAndSyncShapeAction,
            onError = { errorMessage = it },
            onFinished = { savingWearable = false },
        )
    }

    fun discardCurrentSlot() {
        lastFailedWearableSave = null
        discardAppearanceEditorSlot(
            host = host,
            context = ctx,
            selfId = selfId,
            slot = selectedSlot,
            itemId = wornItemId,
            scope = scope,
            snack = snack,
            onStatus = { statusMessage = it },
            onClearError = { errorMessage = null },
        )
    }

    val groupedSliders =
        remember(selectedSlot, isMale) {
            BodyShapeEditorLogic.groupedSlidersForSlot(selectedSlot, isMale)
        }
    val shapeSliderCount = remember(groupedSliders) { groupedSliders.values.sumOf { it.size } }
    val trimmedShapeQuery = shapeSearchQuery.trim()
    val visibleShapeSliders =
        remember(selectedSlot, selectedShapeCategory, trimmedShapeQuery, isMale) {
            BodyShapeEditorLogic.visibleSliders(
                slot = selectedSlot,
                selectedCategory = selectedShapeCategory,
                query = trimmedShapeQuery,
                isMale = isMale,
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
        if (savingWearable || isSyncActive || host.session.appearanceSaveActive.value) return
        val wearableToSave = activeWearable ?: return
        savingWearable = true
        errorMessage = null
        statusMessage = null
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
            onStatus = { statusMessage = it },
            onError = { errorMessage = it },
            onFailedIntent = { lastFailedWearableSave = it },
            onFinished = { savingWearable = false },
        )
    }

    fun launchWearableCopySave(chosenName: String) {
        if (savingWearable || isSyncActive || host.session.appearanceSaveActive.value) return
        val wearableToCopy = activeWearable ?: return
        savingWearable = true
        errorMessage = null
        statusMessage = null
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
                selectedLayerIds = selectedLayerIds + (slot to newItemId)
            },
            onStatus = { statusMessage = it },
            onError = { errorMessage = it },
            onFailedIntent = { lastFailedWearableSave = it },
            onFinished = { savingWearable = false },
        )
    }
    val cardTitleRes =
        if (canModify) R.string.settings_outfits_appearance_editable_title else R.string.settings_outfits_appearance_readonly_title
    val cardTitle = stringResource(cardTitleRes, wearableDisplayName)
    val subtitleText =
        when {
            savingWearable || isSyncActive -> {
                stringResource(R.string.settings_outfits_appearance_saving_wearable)
            }

            loadingWearable -> {
                stringResource(R.string.settings_outfits_appearance_loading_wearable)
            }

            errorMessage != null -> {
                errorMessage!!
            }

            isSlotDirty -> {
                stringResource(R.string.settings_outfits_appearance_unsaved_changes)
            }

            statusMessage != null -> {
                statusMessage!!
            }

            !canModify -> {
                stringResource(R.string.settings_outfits_appearance_no_modify_hint)
            }

            else -> {
                stringResource(R.string.settings_outfits_appearance_saved)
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
            // 1. Horizontal Wearable Slot Chips
            item(key = "appearance_slot_chips") {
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
                            onClick = { selectedSlot = slot },
                            enabled = !savingWearable && !isSyncActive,
                            shape = LocalLinkpointLook.current.chipShape,
                            color = if (isSelected) cs.primaryContainer else cs.surfaceContainer,
                            contentColor = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            borderColor = if (isSelected) null else cs.outlineVariant,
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

            // 1b. Inline Stacked Layer Selector Chips (shown for multi-layer BoM/clothing slots)
            if (selectedSlot.allowsMultipleLayers && slotLayers.size > 1) {
                item(key = "appearance_layer_chips_${selectedSlot.code}") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_appearance_layers_header),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text =
                                pluralStringResource(
                                    R.plurals.settings_outfits_appearance_layers_active_count,
                                    slotLayers.size,
                                    slotLayers.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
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
                                    enabled = !savingWearable && !isSyncActive,
                                    onClick = {
                                        selectedLayerIds = selectedLayerIds + (selectedSlot to layer.itemId)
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
            }

            poseStandControlItem(host, "appearance")
            item(key = "appearance_alpha_body_map_button") {
                ThemedButton(
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = { alphaBodyMapOpen = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("appearance_open_alpha_body_map_button"),
                ) {
                    Icon(LinkpointIcons.Avatar.Stand, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(LocalLinkpointLook.current.densityTokens.microSpacing))
                    Text(stringResource(R.string.bom_layer_alpha_body_map), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // 2. Compact Action Card (Title, Unsaved Status, Discard, Save, Save As Copy)
            item(key = "appearance_action_card") {
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainer,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier.fillMaxWidth().testTag("appearance_action_card"),
                ) {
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
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color =
                                    when {
                                        errorMessage != null -> cs.error
                                        isSlotDirty -> cs.primary
                                        else -> cs.onSurfaceVariant
                                    },
                                    modifier = Modifier.linkpointPoliteStatus().testTag("appearance_status_text"),
                                )
                            }
                            ThemedButton(
                                enabled = isSlotDirty && !savingWearable && !isSyncActive,
                                variant = ThemedButtonVariant.TEXT,
                                onClick = { discardCurrentSlot() },
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("appearance_discard"),
                            ) {
                                Text(stringResource(R.string.settings_outfits_appearance_discard))
                            }
                        }
                        if (wearableLoadFailed) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                shape = MaterialTheme.shapes.small,
                                containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                                borderColor = cs.error,
                                modifier = Modifier.fillMaxWidth().testTag("appearance_load_error_banner"),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Icon(
                                        LinkpointIcons.Status.ErrorOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = cs.error,
                                    )
                                    Text(
                                        text = stringResource(R.string.settings_outfits_appearance_wearable_load_failed),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onErrorContainer,
                                        modifier = Modifier.weight(1f).linkpointAssertiveAlert(),
                                    )
                                    ThemedButton(
                                        onClick = { loadRetryNonce++ },
                                        modifier =
                                        Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("appearance_load_retry_button"),
                                        variant = ThemedButtonVariant.TEXT,
                                    ) {
                                        Text(stringResource(R.string.settings_outfits_appearance_retry))
                                    }
                                }
                            }
                        }
                        AppearanceEditorSyncStatusBanner(
                            syncState = syncState,
                            errorMessage = errorMessage,
                            isConnected = isConnected,
                            selectedSlot = selectedSlot,
                            onSaveAsNewShape = { showSaveAsDialog = true },
                            onRetry = {
                                when (
                                    val action =
                                        resolveAppearanceEditorRetryAction(
                                            selectedSlot = selectedSlot,
                                            wornItemId = wornItemId,
                                            syncState = syncState,
                                            lastFailedWearableSave = lastFailedWearableSave,
                                            canModify = canModify,
                                            hasActiveWearable = activeWearable != null,
                                            savingWearable = savingWearable,
                                            isSyncActive = isSyncActive,
                                            shapeSyncRetryRequest = host.appearanceDraft.state.value.shapeSyncRetryRequest,
                                        )
                                ) {
                                    AppearanceEditorRetryAction.Ignore -> Unit

                                    AppearanceEditorRetryAction.Rebake -> {
                                        errorMessage = null
                                        statusMessage = null
                                        executeRebakeAction(
                                            isConnected = isConnected,
                                            disconnectedError = disconnectedMessage,
                                            fallbackError = ctx.getString(R.string.bom_layer_error_rebake_unavailable),
                                            context = ctx,
                                        ) { rebakeAction() }?.let {
                                            errorMessage = it
                                        }
                                    }

                                    AppearanceEditorRetryAction.RetryShapeInPlace -> {
                                        errorMessage = null
                                        statusMessage = null
                                        launchShapeSync(saveAsNew = false)
                                    }

                                    is AppearanceEditorRetryAction.RetryShapeSaveAsNew -> {
                                        errorMessage = null
                                        statusMessage = null
                                        launchShapeSync(
                                            saveAsNew = true,
                                            newName = action.newShapeName,
                                        )
                                    }

                                    AppearanceEditorRetryAction.RetryWearableInPlace -> {
                                        launchWearableInPlaceSave()
                                    }

                                    is AppearanceEditorRetryAction.RetryWearableCopy -> {
                                        launchWearableCopySave(action.chosenName)
                                    }

                                    AppearanceEditorRetryAction.OpenSaveCopyDialog -> {
                                        copyNameDraft =
                                            ctx.getString(
                                                R.string.settings_outfits_appearance_wearable_copy_name,
                                                wearableDisplayName,
                                            ).take(63)
                                        showSaveCopyDialog = true
                                    }
                                }
                            },
                        )
                        AdaptiveCardActionBar(
                            actions = listOf(
                                AdaptiveCardButtonAction(
                                    label = stringResource(R.string.settings_outfits_appearance_save),
                                    onClick = { launchWearableInPlaceSave() },
                                    enabled = canSaveInPlace,
                                    testTag = "appearance_save",
                                ),
                                AdaptiveCardButtonAction(
                                    label = if (selectedSlot == WearableType.SHAPE) {
                                        stringResource(R.string.settings_outfits_appearance_save_as_new_shape)
                                    } else {
                                        stringResource(R.string.settings_outfits_appearance_save_as_copy)
                                    },
                                    onClick = {
                                        if (selectedSlot == WearableType.SHAPE) {
                                            showSaveAsDialog = true
                                        } else {
                                            copyNameDraft =
                                                ctx.getString(
                                                    R.string.settings_outfits_appearance_wearable_copy_name,
                                                    wearableDisplayName,
                                                ).take(63)
                                            showSaveCopyDialog = true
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
                                label = stringResource(R.string.settings_outfits_appearance_live_3d_preview),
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

            // 3. Curated Parameter Sliders Grouped by Category (with search + category filter for 83 Shape params)
            if (selectedSlot == WearableType.SHAPE) {
                item(key = "shape_hover_height") {
                    ThemedToolPanel(
                        title = stringResource(R.string.appearance_grid_hover_title),
                        subtitle = stringResource(R.string.appearance_grid_hover_subtitle),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = LocaleFormatters.formatSignedMeters(hoverHeight, locale = activeLocale),
                                style = MaterialTheme.typography.headlineSmall,
                                color = cs.primary,
                                modifier = Modifier.testTag("shape_hover_value"),
                            )
                            ThemedButton(
                                onClick = { host.setLocalHoverHeight(0f, syncImmediately = true) },
                                enabled = abs(hoverHeight) > 0.004f,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("shape_hover_reset"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.world_quick_prefs_reset_0_00m))
                            }
                        }
                        ThemedLabeledSlider(
                            label = stringResource(R.string.appearance_grid_hover_title),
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.appearance_grid_hover_min),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.appearance_grid_hover_max),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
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
                                    contentDescription = stringResource(R.string.hover_height_decrease_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.appearance_grid_hover_step_minus))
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
                                    contentDescription = stringResource(R.string.hover_height_increase_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.appearance_grid_hover_step_plus))
                            }
                        }
                    }
                }
                item(key = "shape_history_bar_item") {
                    BodyShapeHistoryBar(
                        editorState = editorState,
                        isSyncInProgress = savingWearable || isSyncActive,
                        onUndo = {
                            val nextState = host.appearanceDraft.onUndo()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            errorMessage = null
                            statusMessage = ctx.getString(R.string.settings_outfits_appearance_undid_edit)
                        },
                        onRedo = {
                            val nextState = host.appearanceDraft.onRedo()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            errorMessage = null
                            statusMessage = ctx.getString(R.string.settings_outfits_appearance_redid_edit)
                        },
                        onToggleCompare = {
                            val nextState = host.appearanceDraft.onToggleCompareBaseline()
                            applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.previewParams)
                            statusMessage = ctx.getString(
                                if (nextState.comparingBaseline) {
                                    R.string.settings_outfits_appearance_comparing_baseline
                                } else {
                                    R.string.settings_outfits_appearance_showing_current_edits
                                },
                            )
                        },
                    )
                }
                item(key = "shape_search_box") {
                    ThemedTextField(
                        value = shapeSearchQuery,
                        onValueChange = { shapeSearchQuery = it },
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(
                                host.worldInput,
                            ).testTag("appearance_shape_search"),
                        singleLine = true,
                        accessibilityLabel = stringResource(R.string.settings_outfits_appearance_shape_search_label),
                        placeholder = {
                            Text(
                                pluralStringResource(
                                    R.plurals.settings_outfits_appearance_shape_search_placeholder,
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
                        if (shapeSearchQuery.isNotEmpty()) {
                            {
                                ThemedIconButton(onClick = { shapeSearchQuery = "" }) {
                                    Icon(
                                        LinkpointIcons.Action.Close,
                                        contentDescription =
                                        stringResource(
                                            R.string.settings_outfits_appearance_shape_search_clear_cd,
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
                item(key = "shape_category_chips") {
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
                                    onClick = {
                                        selectedShapeCategory = category
                                        if (shapeSearchQuery.isNotEmpty()) shapeSearchQuery = ""
                                    },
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
                item(key = "shape_cat_title") {
                    val heading =
                        if (trimmedShapeQuery.isNotEmpty()) {
                            stringResource(
                                R.string.settings_outfits_appearance_shape_matches_heading,
                                visibleShapeSliders.size,
                            )
                        } else {
                            "${shapeCategoryLabel(selectedShapeCategory)} (${visibleShapeSliders.size})"
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSectionTitle(heading)
                        ThemedButton(
                            onClick = {
                                val itemId = wornItemId
                                val current = host.appearanceDraft.state.value
                                val previousWearable = current.activeWearableFor(WearableType.SHAPE, itemId)
                                val previousParams = current.params.copyOf()
                                val wasSlotDirty = current.isSlotDirty(WearableType.SHAPE, itemId)
                                val nextState = host.appearanceDraft.onResetNeutral(itemId)
                                statusMessage = ctx.getString(R.string.social_outfits_status_reset_sliders)
                                errorMessage = null
                                applyShapePreviewToScene(host = host, selfId = selfId, nextParams = nextState.params)
                                val msg = ctx.getString(R.string.settings_outfits_reset_shape_undo)
                                val undoLabel = ctx.getString(R.string.shell_undo_action)
                                scope.launch {
                                    val _ = showUndoSnackbar(snack, msg, undoLabel) {
                                        val restored =
                                            host.appearanceDraft.restoreSlotSnapshot(
                                                slot = WearableType.SHAPE,
                                                previousWearable = previousWearable,
                                                previousParams = previousParams,
                                                wasSlotDirty = wasSlotDirty,
                                                itemId = itemId,
                                            )
                                        statusMessage = ctx.getString(R.string.social_outfits_status_restored_sliders)
                                        errorMessage = null
                                        applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
                                    }
                                }
                            },
                            enabled = canEditSliders,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("shape_reset_defaults"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_reset_neutral))
                        }
                    }
                }
                if (visibleShapeSliders.isEmpty()) {
                    item(key = "shape_empty_search") {
                        Text(
                            text =
                            stringResource(
                                R.string.settings_outfits_appearance_shape_search_empty,
                                trimmedShapeQuery,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding),
                        )
                    }
                } else {
                    item(key = "appearance_shape_group_${selectedShapeCategory}_$trimmedShapeQuery") {
                        ThemedSurface(
                            shape = MaterialTheme.shapes.small,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.outlineVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                for (spec in visibleShapeSliders) {
                                    val value = BodyShapeEditorLogic.resolveSliderNormalized(activeWearable, params, spec)
                                    val isWearableHover = spec.id == VisualParams.PARAM_ID_HOVER
                                    val isModified = editorState.isSliderModifiedFromBaseline(spec, wornItemId)
                                    val baseLabel =
                                        if (isWearableHover) {
                                            stringResource(R.string.appearance_wearable_shape_hover_label)
                                        } else {
                                            spec.label
                                        }
                                    ThemedLabeledSlider(
                                        label =
                                        if (trimmedShapeQuery.isNotEmpty()) {
                                            "$baseLabel (${shapeCategoryLabel(spec.category)})"
                                        } else {
                                            baseLabel
                                        },
                                        value = value,
                                        onValueChange = { nextVal ->
                                            val nextState = host.appearanceDraft.onSliderChanged(spec, nextVal, wornItemId)
                                            statusMessage = null
                                            errorMessage = null
                                            applyShapePreviewToScene(
                                                host = host,
                                                selfId = selfId,
                                                nextParams = nextState.previewParams,
                                                editedSpec = spec,
                                                authoritative = false,
                                            )
                                        },
                                        onValueChangeFinished = {
                                            host.appearanceDraft.onSliderDragFinished()
                                        },
                                        valueRange = 0f..1f,
                                        enabled = canEditSliders,
                                        unit = if (isWearableHover) SliderValueUnit.METERS else SliderValueUnit.PERCENT,
                                        valueFormatter =
                                        if (isWearableHover) {
                                            { normalized ->
                                                val meters = (-2.0f + normalized * 4.0f).let { if (abs(it) < 0.016f) 0f else it }
                                                AccessibleControlsDefaults.formatSignedMeters(meters)
                                            }
                                        } else {
                                            null
                                        },
                                        summary =
                                        if (isWearableHover) {
                                            stringResource(R.string.appearance_wearable_shape_hover_summary)
                                        } else {
                                            BodyShapeEditorLogic.sliderSummaryRes(spec)?.let { stringResource(it) }
                                        },
                                        sliderModifier = Modifier.testTag("appearance_slider_${spec.id}"),
                                        numericInputConfig = SliderNumericInputConfig(
                                            mode = if (isWearableHover) {
                                                SliderNumericInputMode.SIGNED_METERS_2M
                                            } else {
                                                SliderNumericInputMode.INTEGER_0_TO_100
                                            },
                                            worldInput = host.worldInput,
                                            onNumericCommit = { committedVal ->
                                                val nextState = host.appearanceDraft.onSliderCommitted(spec, committedVal, wornItemId)
                                                statusMessage = null
                                                errorMessage = null
                                                applyShapePreviewToScene(
                                                    host = host,
                                                    selfId = selfId,
                                                    nextParams = nextState.previewParams,
                                                    editedSpec = spec,
                                                    authoritative = false,
                                                )
                                            },
                                        ),
                                        onResetToBaseline = if (isModified) {
                                            {
                                                val nextState = host.appearanceDraft.onResetSliderToBaseline(spec, wornItemId)
                                                errorMessage = null
                                                statusMessage = ctx.getString(
                                                    R.string.settings_outfits_appearance_reset_slider_status,
                                                    baseLabel,
                                                )
                                                applyShapePreviewToScene(
                                                    host = host,
                                                    selfId = selfId,
                                                    nextParams = nextState.previewParams,
                                                    editedSpec = spec,
                                                    authoritative = false,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        valueChipTestTag = "appearance_value_chip_${spec.id}",
                                        numericFieldTestTag = "appearance_numeric_input_${spec.id}",
                                        resetButtonTestTag = "appearance_slider_reset_${spec.id}",
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (selectedSlot == WearableType.PHYSICS) {
                val trimmedPhysicsQuery = physicsSearchQuery.trim()
                val filteredPhysicsGroups =
                    if (trimmedPhysicsQuery.isEmpty()) {
                        groupedSliders
                    } else {
                        groupedSliders
                            .mapValues { (category, sliders) ->
                                if (category.contains(trimmedPhysicsQuery, ignoreCase = true)) {
                                    sliders
                                } else {
                                    sliders.filter { it.label.contains(trimmedPhysicsQuery, ignoreCase = true) }
                                }
                            }
                            .filterValues { it.isNotEmpty() }
                    }
                val totalPhysicsSliders = shapeSliderCount

                item(key = "physics_search_box") {
                    ThemedTextField(
                        value = physicsSearchQuery,
                        onValueChange = { physicsSearchQuery = it },
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("appearance_physics_search"),
                        singleLine = true,
                        accessibilityLabel = stringResource(R.string.settings_outfits_appearance_physics_search_label),
                        placeholder = {
                            Text(
                                pluralStringResource(
                                    R.plurals.settings_outfits_appearance_physics_search_placeholder,
                                    totalPhysicsSliders,
                                    totalPhysicsSliders,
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
                        if (physicsSearchQuery.isNotEmpty()) {
                            {
                                ThemedIconButton(onClick = { physicsSearchQuery = "" }) {
                                    Icon(
                                        LinkpointIcons.Action.Close,
                                        contentDescription =
                                        stringResource(
                                            R.string.settings_outfits_appearance_shape_search_clear_cd,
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

                item(key = "physics_header_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(BodyShapeEditorLogic.sexFilterCaptionRes(isMale)),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = LocalLinkpointDensity.current.listSpacing)
                                .testTag("appearance_physics_sex_filter_caption"),
                        )
                        ThemedButton(
                            onClick = {
                                val itemId = wornItemId
                                val current = host.appearanceDraft.state.value
                                val previousWearable = current.activeWearableFor(WearableType.PHYSICS, itemId)
                                val previousParams = current.params.copyOf()
                                val wasSlotDirty = current.isSlotDirty(WearableType.PHYSICS, itemId)
                                val resetParams = VisualParams.resetWearableSlotToDefaults(previousParams, WearableType.PHYSICS)
                                var resetWearable = previousWearable
                                if (resetWearable != null) {
                                    for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
                                        resetWearable = resetWearable?.withSliderNormalized(
                                            spec,
                                            VisualParams.readSlider(resetParams, spec),
                                        )
                                    }
                                }
                                applyPreview(resetWearable, resetParams)
                                statusMessage = ctx.getString(R.string.settings_outfits_appearance_physics_reset_status)
                                val msg = ctx.getString(R.string.settings_outfits_appearance_physics_reset_undo)
                                val undoLabel = ctx.getString(R.string.shell_undo_action)
                                scope.launch {
                                    val _ = showUndoSnackbar(snack, msg, undoLabel) {
                                        val restored =
                                            host.appearanceDraft.restoreSlotSnapshot(
                                                slot = WearableType.PHYSICS,
                                                previousWearable = previousWearable,
                                                previousParams = previousParams,
                                                wasSlotDirty = wasSlotDirty,
                                                itemId = itemId,
                                            )
                                        statusMessage = ctx.getString(R.string.social_outfits_status_restored_sliders)
                                        errorMessage = null
                                        applyShapePreviewToScene(host = host, selfId = selfId, nextParams = restored.params)
                                    }
                                }
                            },
                            enabled = canEditSliders,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("physics_reset_defaults"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_reset_neutral))
                        }
                    }
                }

                if (filteredPhysicsGroups.isEmpty()) {
                    item(key = "physics_empty_search") {
                        Text(
                            text = stringResource(
                                R.string.settings_outfits_appearance_physics_search_empty,
                                trimmedPhysicsQuery,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding),
                        )
                    }
                } else {
                    for ((category, sliders) in filteredPhysicsGroups) {
                        val isExpanded = trimmedPhysicsQuery.isNotEmpty() || category in expandedPhysicsGroups
                        item(key = "appearance_physics_group_$category") {
                            ThemedSurface(
                                shape = MaterialTheme.shapes.small,
                                containerColor = cs.surfaceContainer,
                                borderColor = cs.outlineVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("appearance_physics_group_$category"),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    ThemedClickableSurface(
                                        onClick = {
                                            expandedPhysicsGroups = if (category in expandedPhysicsGroups) {
                                                expandedPhysicsGroups - category
                                            } else {
                                                expandedPhysicsGroups + category
                                            }
                                        },
                                        shape = MaterialTheme.shapes.small,
                                        color = cs.surfaceContainer,
                                        contentColor = cs.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("appearance_physics_group_header_$category"),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(
                                                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                                ),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(
                                                    LocalLinkpointLook.current.densityTokens.microSpacing,
                                                ),
                                            ) {
                                                Text(
                                                    text = shapeCategoryLabel(category),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.onSurface,
                                                )
                                                Text(
                                                    text = pluralStringResource(
                                                        R.plurals.settings_outfits_appearance_physics_slider_count,
                                                        sliders.size,
                                                        sliders.size,
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cs.onSurfaceVariant,
                                                )
                                            }
                                            Icon(
                                                imageVector = if (isExpanded) {
                                                    LinkpointIcons.Nav.ChevronUp
                                                } else {
                                                    LinkpointIcons.Nav.ChevronDown
                                                },
                                                contentDescription = stringResource(
                                                    if (isExpanded) {
                                                        R.string.settings_outfits_appearance_physics_collapse_cd
                                                    } else {
                                                        R.string.settings_outfits_appearance_physics_expand_cd
                                                    },
                                                    shapeCategoryLabel(category),
                                                ),
                                                tint = cs.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                    if (isExpanded) {
                                        ThemedHorizontalDivider()
                                        Column(
                                            modifier = Modifier.padding(
                                                horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                                vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                            ),
                                            verticalArrangement = Arrangement.spacedBy(
                                                LocalLinkpointLook.current.densityTokens.listSpacing,
                                            ),
                                        ) {
                                            for (spec in sliders) {
                                                val value = BodyShapeEditorLogic.resolveSliderNormalized(activeWearable, params, spec)
                                                val isModified = editorState.isSliderModifiedFromBaseline(spec, wornItemId)
                                                ThemedLabeledSlider(
                                                    label = spec.label,
                                                    value = value,
                                                    onValueChange = { nextVal ->
                                                        val updatedWearable = activeWearable?.withSliderNormalized(spec, nextVal)
                                                        val nextParams = VisualParams.writeSlider(params, spec, nextVal)
                                                        applyPreview(updatedWearable, nextParams, editedSpec = spec)
                                                    },
                                                    valueRange = 0f..1f,
                                                    enabled = canEditSliders,
                                                    unit = SliderValueUnit.PERCENT,
                                                    sliderModifier = Modifier.testTag("appearance_slider_${spec.id}"),
                                                    numericInputConfig = SliderNumericInputConfig(
                                                        mode = SliderNumericInputMode.INTEGER_0_TO_100,
                                                        worldInput = host.worldInput,
                                                        onNumericCommit = { committedVal ->
                                                            val updatedWearable = activeWearable?.withSliderNormalized(spec, committedVal)
                                                            val nextParams = VisualParams.writeSlider(params, spec, committedVal)
                                                            applyPreview(updatedWearable, nextParams, editedSpec = spec)
                                                        },
                                                    ),
                                                    onResetToBaseline = if (isModified) {
                                                        {
                                                            val nextState = host.appearanceDraft.onResetSliderToBaseline(spec, wornItemId)
                                                            errorMessage = null
                                                            statusMessage = ctx.getString(
                                                                R.string.settings_outfits_appearance_reset_slider_status,
                                                                spec.label,
                                                            )
                                                            applyShapePreviewToScene(
                                                                host = host,
                                                                selfId = selfId,
                                                                nextParams = nextState.previewParams,
                                                                editedSpec = spec,
                                                                authoritative = false,
                                                            )
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                    valueChipTestTag = "appearance_value_chip_${spec.id}",
                                                    numericFieldTestTag = "appearance_numeric_input_${spec.id}",
                                                    resetButtonTestTag = "appearance_slider_reset_${spec.id}",
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (tintSpec != null) {
                    item(key = "appearance_tint_title_${selectedSlot.code}") {
                        ThemedSectionTitle(stringResource(R.string.settings_outfits_appearance_tint_section))
                    }
                    item(key = "appearance_tint_card_${selectedSlot.code}") {
                        WearableColorTintCard(
                            tint = activeTint,
                            enabled = canEditSliders,
                            canReset = canResetTint,
                            onPickColor = { showTintPickerDialog = true },
                            onResetTint = {
                                val slot = selectedSlot
                                val itemId = wornItemId
                                val current = host.appearanceDraft.state.value
                                val previousWearable = current.activeWearableFor(slot, itemId)
                                val previousParams = current.params.copyOf()
                                val wasSlotDirty = current.isSlotDirty(slot, itemId)
                                val nextState = host.appearanceDraft.onResetWearableTint(slot, itemId)
                                statusMessage = ctx.getString(
                                    R.string.settings_outfits_appearance_tint_reset_status,
                                    selectedSlotLabel,
                                )
                                errorMessage = null
                                if (tintSpec.hasWireParams) {
                                    applyShapePreviewToScene(
                                        host = host,
                                        selfId = selfId,
                                        nextParams = nextState.previewParams,
                                        authoritative = false,
                                    )
                                }
                                syncWearableTintBomPreview(
                                    host = host,
                                    state = nextState,
                                    slot = slot,
                                    itemId = itemId,
                                )
                                val msg = ctx.getString(
                                    R.string.settings_outfits_appearance_tint_reset_undo,
                                    selectedSlotLabel,
                                )
                                val undoLabel = ctx.getString(R.string.shell_undo_action)
                                scope.launch {
                                    val _ = showUndoSnackbar(snack, msg, undoLabel) {
                                        val restored = host.appearanceDraft.restoreSlotSnapshot(
                                            slot = slot,
                                            previousWearable = previousWearable,
                                            previousParams = previousParams,
                                            wasSlotDirty = wasSlotDirty,
                                            itemId = itemId,
                                        )
                                        statusMessage = ctx.getString(
                                            R.string.settings_outfits_appearance_tint_restored_status,
                                            selectedSlotLabel,
                                        )
                                        errorMessage = null
                                        if (tintSpec.hasWireParams) {
                                            applyShapePreviewToScene(
                                                host = host,
                                                selfId = selfId,
                                                nextParams = restored.previewParams,
                                                authoritative = false,
                                            )
                                        }
                                        syncWearableTintBomPreview(
                                            host = host,
                                            state = restored,
                                            slot = slot,
                                            itemId = itemId,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
                for ((category, sliders) in groupedSliders) {
                    item(key = "appearance_cat_${selectedSlot.code}_$category") {
                        ThemedSectionTitle(shapeCategoryLabel(category))
                    }
                    item(key = "appearance_group_${selectedSlot.code}_$category") {
                        ThemedSurface(
                            shape = MaterialTheme.shapes.small,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.outlineVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                for (spec in sliders) {
                                    val value = BodyShapeEditorLogic.resolveSliderNormalized(activeWearable, params, spec)
                                    ThemedLabeledSlider(
                                        label = spec.label,
                                        value = value,
                                        onValueChange = { nextVal ->
                                            val updatedWearable = activeWearable?.withSliderNormalized(spec, nextVal)
                                            val nextParams = VisualParams.writeSlider(params, spec, nextVal)
                                            applyPreview(updatedWearable, nextParams, editedSpec = spec)
                                        },
                                        valueRange = 0f..1f,
                                        enabled = canEditSliders,
                                        unit = SliderValueUnit.PERCENT,
                                        sliderModifier = Modifier.testTag("appearance_slider_${spec.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Wearable Texture Slots (Skin, Hair, Eyes, Clothing, Tattoo, Alpha, Universal)
            if (textureSlots.isNotEmpty()) {
                item(key = "appearance_tex_title_${selectedSlot.code}") {
                    ThemedSectionTitle(
                        stringResource(R.string.settings_outfits_appearance_textures_section, selectedSlotLabel),
                    )
                }
                item(key = "appearance_tex_card_${selectedSlot.code}") {
                    ThemedSurface(
                        shape = MaterialTheme.shapes.small,
                        containerColor = cs.surfaceContainer,
                        borderColor = cs.outlineVariant,
                        modifier = Modifier.fillMaxWidth().testTag("appearance_textures_card"),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            textureSlots.forEachIndexed { index, slotSpec ->
                                if (index > 0) {
                                    ThemedHorizontalDivider()
                                }
                                val currentTexId = activeWearable?.textures?.get(slotSpec.teIndex)
                                val hasTex = currentTexId != null && !AvatarTextureSlots.isUnsetTexture(currentTexId)
                                val currentTexLabel =
                                    if (hasTex) {
                                        textureNameByAssetId[currentTexId] ?: currentTexId.toString().take(8)
                                    } else {
                                        "—"
                                    }
                                Row(
                                    modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 72.dp)
                                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                                ) {
                                    WearableTextureThumbnail(
                                        host = host,
                                        textureId = currentTexId,
                                        contentDescription = null,
                                        previewSize = 48.dp,
                                        isLoadingComposite = slotSpec.teIndex in loadingPreviewSlots,
                                        imageTestTag = "appearance_texture_thumbnail_image_${slotSpec.teIndex}",
                                        placeholderTestTag = "appearance_texture_thumbnail_placeholder_${slotSpec.teIndex}",
                                        loadingTestTag = "appearance_texture_loading_${slotSpec.teIndex}",
                                        modifier = Modifier.testTag("appearance_texture_thumbnail_${slotSpec.teIndex}"),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = slotSpec.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = currentTexLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    ThemedButton(
                                        variant = ThemedButtonVariant.OUTLINED,
                                        enabled = canEditTextures,
                                        onClick = {
                                            manualTextureUuid = if (hasTex) currentTexId.toString() else ""
                                            pickingTextureSlot = slotSpec
                                        },
                                        modifier =
                                        Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("appearance_pick_texture_${slotSpec.teIndex}"),
                                    ) {
                                        Text(stringResource(R.string.settings_outfits_appearance_pick))
                                    }
                                }
                            }
                        }
                    }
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

    if (showSaveAsDialog) {
        SaveShapeAsDialog(
            host = host,
            initialName = defaultNewShapeName,
            onDismiss = { showSaveAsDialog = false },
            onSave = { chosenName ->
                showSaveAsDialog = false
                launchShapeSync(saveAsNew = true, newName = chosenName)
            },
        )
    }

    if (showSaveCopyDialog) {
        ThemedDialog(
            title = stringResource(R.string.settings_outfits_appearance_save_copy_dialog_title, selectedSlotLabel),
            onDismissRequest = { showSaveCopyDialog = false },
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmCopySave,
                    onClick = {
                        if (activeWearable == null) return@ThemedButton
                        val chosenName =
                            copyNameDraft.trim().ifBlank {
                                ctx.getString(
                                    R.string.settings_outfits_appearance_wearable_copy_name,
                                    wearableDisplayName,
                                ).take(63)
                            }
                        showSaveCopyDialog = false
                        launchWearableCopySave(chosenName)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("appearance_confirm_save_copy"),
                ) {
                    Text(stringResource(R.string.settings_outfits_appearance_save_as_copy))
                }
            },
            dismissButton = {
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    onClick = { showSaveCopyDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
        ) {
            ThemedTextField(
                value = copyNameDraft,
                onValueChange = { copyNameDraft = it.take(63) },
                label = { Text(stringResource(R.string.settings_outfits_appearance_wearable_name_label)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("appearance_copy_name_input"),
            )
        }
    }

    val activeTextureSlot = pickingTextureSlot
    if (activeTextureSlot != null) {
        AppearanceTexturePickerDialog(
            host = host,
            activeTextureSlot = activeTextureSlot,
            canEditTextures = canEditTextures,
            manualTextureUuid = manualTextureUuid,
            onManualTextureUuidChange = { manualTextureUuid = it },
            inventoryTextures = inventoryTextures,
            onApplyTexture = { textureUuid ->
                val wearable = activeWearable ?: return@AppearanceTexturePickerDialog
                applyPreview(wearable.withTexture(activeTextureSlot.teIndex, textureUuid), params)
                host.appearanceBomPreview.previewTextureSlotEdit(activeTextureSlot.teIndex)
                pickingTextureSlot = null
            },
            onDismiss = { pickingTextureSlot = null },
        )
    }

    if (showTintPickerDialog && tintSpec != null) {
        WearableColorTintPickerDialog(
            slotLabel = selectedSlotLabel,
            initialTint = activeTint,
            onConfirm = { r, g, b ->
                val nextState = host.appearanceDraft.onWearableTintChanged(
                    slot = selectedSlot,
                    red = r,
                    green = g,
                    blue = b,
                    itemId = wornItemId,
                )
                statusMessage = null
                errorMessage = null
                if (tintSpec.hasWireParams) {
                    applyShapePreviewToScene(
                        host = host,
                        selfId = selfId,
                        nextParams = nextState.previewParams,
                        authoritative = false,
                    )
                }
                syncWearableTintBomPreview(
                    host = host,
                    state = nextState,
                    slot = selectedSlot,
                    itemId = wornItemId,
                )
                showTintPickerDialog = false
            },
            onDismiss = { showTintPickerDialog = false },
            textInputModifier = Modifier.worldTextInputFocus(host.worldInput),
        )
    }

    if (alphaBodyMapOpen) {
        AlphaBodyMapSheet(
            host = host,
            onDismiss = { alphaBodyMapOpen = false },
            onSaved = { savedName ->
                errorMessage = null
                statusMessage = ctx.getString(R.string.alpha_body_map_saved_status, savedName)
            },
        )
    }
}
