@file:OptIn(ExperimentalMaterial3Api::class)

package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorldWornHudSheet(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    ctx: android.content.Context,
    connectionState: ConnectionState,
    surfaceViewHeightPx: Int?,
    wornHuds: List<HudOption>,
    visibleHudIds: List<Long>,
    detachedSessionHuds: List<HudOption>,
    hudScalePercent: Int,
    performHaptic: (HapticEffect) -> Unit,
    onDetachedSessionHudsChanged: (List<HudOption>) -> Unit,
    onSyncHudState: () -> Unit,
    onHideAllHuds: () -> Unit,
    onOpenScaleAndPadding: () -> Unit,
    onOpenHudMediaTarget: (SharedMediaTarget) -> Unit,
    onStartEditingHud: () -> Unit,
    onDismiss: () -> Unit,
    loupeModeEnabled: Boolean = false,
    macroRecordModeEnabled: Boolean = false,
    onToggleLoupeMode: () -> Unit = {},
    onToggleMacroRecordMode: () -> Unit = {},
) {
    LocalOutfitsRecompositionObserver.current?.onWorldWornHudSheetComposed()
    val hudSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val viewportHeightPx = surfaceViewHeightPx ?: LocalView.current.height
    val inventoryState by host.session.inventory.collectAsStateWithLifecycle()
    val hudTapMacros by host.hudTapMacros.collectAsStateWithLifecycle()
    val hudMacroStripVisible by host.hudMacroStripVisible.collectAsStateWithLifecycle()
    val isOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val canMutateAttachments = connectionState == ConnectionState.CONNECTED && !isOutfitMutationBusy
    val mutationBlockedNotice = when {
        connectionState != ConnectionState.CONNECTED -> stringResource(ViewerResourceBridge.stringResByName("outfits_action_not_connected", "Not connected to Second Life. Connect first to make outfit changes."))
        isOutfitMutationBusy -> stringResource(ViewerResourceBridge.stringResByName("core_notice_outfit_op_in_progress", "Another outfit change is already in progress."))
        else -> null
    }
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val showHudsInMouselook by host.showHudsInMouselook.collectAsStateWithLifecycle()
    val camMode by renderer.cameraRig.modeFlow.collectAsStateWithLifecycle()
    val rlvaCanShowHuds = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowHud()
    }
    val hiddenByMouselook = rlvaCanShowHuds && camMode == CameraMode.MOUSELOOK && !showHudsInMouselook
    val canShowHuds = rlvaCanShowHuds && !hiddenByMouselook
    val rlvaTouchHudRestricted = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canTouchHud(null)
    }
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canRez()
    }
    val rlvaRestrictionNotice = when {
        !rlvaCanShowHuds -> stringResource(ViewerResourceBridge.stringResByName("world_hud_rlva_hidden_notice", "RLVa restriction active: worn HUDs are hidden (@showhud=n)."))
        rlvaTouchHudRestricted -> stringResource(ViewerResourceBridge.stringResByName("world_hud_rlva_touch_locked_notice", "RLVa restriction active: HUD interaction is locked (@touchhud=n)."))
        else -> null
    }
    val mouselookHiddenNotice = if (hiddenByMouselook) {
        stringResource(FeatureWorldToolsR.string.world_hud_mouselook_hidden_notice)
    } else {
        null
    }
    val hudSelfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val hudMediaByLocalId = remember(host.session.scene, wornHuds, hudSelfAttachmentRevision) {
        wornHuds.associate { option ->
            option.localId to SharedMediaLogic.findFirstLinksetMediaFace(
                scene = host.session.scene,
                rootLocalId = option.localId,
            )
        }
    }
    val coroutineScope = rememberCoroutineScope()
    val latestConnectionState by rememberUpdatedState(connectionState)
    val latestCanMutateAttachments by rememberUpdatedState(canMutateAttachments)
    val latestDetachedSessionHuds by rememberUpdatedState(detachedSessionHuds)
    val hudHydrator = remember(host.session, coroutineScope) {
        DetachedHudInventoryHydrator(
            scope = coroutineScope,
            isConnected = { latestConnectionState == ConnectionState.CONNECTED },
            inventoryProvider = { host.session.inventory.value },
            fetchInventoryItems = { itemIds -> host.session.fetchInventoryItems(itemIds) },
        )
    }
    val hydrationState by hudHydrator.state.collectAsStateWithLifecycle()
    val canHydrateUnloaded = connectionState == ConnectionState.CONNECTED
    val evaluateAvailability: (HudOption) -> HudReattachAvailability = { option ->
        resolveHudReattachAvailability(
            option = option,
            inventoryState = inventoryState,
            hydratingItemIds = hydrationState.hydratingItemIds,
            hydrationAttemptedItemIds = hydrationState.attemptedItemIds,
            canHydrateUnloaded = canHydrateUnloaded,
        )
    }
    var hudPanelStatusMessage by remember { mutableStateOf<String?>(null) }
    var hudPanelStatusIsError by remember { mutableStateOf(false) }
    val handleAttachStatus: (OutfitStatusMessage) -> Unit = { status ->
        hudPanelStatusMessage = status.text
        hudPanelStatusIsError = status.isError
    }
    val handleAttachResult: (InventoryItem, OutfitActionResult) -> Unit = { attachedItem, result ->
        if (result.isSuccess) {
            performHaptic(HapticEffect.CONFIRM)
            onDetachedSessionHudsChanged(
                latestDetachedSessionHuds.filterNot {
                    it.attachItemId == attachedItem.id
                },
            )
            hudPanelStatusMessage = null
            hudPanelStatusIsError = false
        } else {
            performHaptic(HapticEffect.REJECT)
        }
    }
    val attachConflictCoordinator = rememberAttachmentConflictCoordinator(
        host = host,
        onStatus = handleAttachStatus,
        onAttachResult = handleAttachResult,
    )
    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.DISCONNECTED) {
            hudPanelStatusMessage = null
            hudPanelStatusIsError = false
            hudHydrator.clear()
            attachConflictCoordinator.dismissPendingAttachConflict()
            attachConflictCoordinator.dismissAttachPicker()
        }
    }
    LaunchedEffect(connectionState, detachedSessionHuds) {
        if (connectionState == ConnectionState.CONNECTED) {
            hudHydrator.hydrateMissing(detachedSessionHuds)
        }
    }

    fun performReattachWithInventory(
        option: HudOption,
        resolvedInventory: InventoryState,
    ) {
        val resolvedAvailability = resolveHudReattachAvailability(
            option = option,
            inventoryState = resolvedInventory,
            hydratingItemIds = emptySet(),
            hydrationAttemptedItemIds = hudHydrator.state.value.attemptedItemIds,
            canHydrateUnloaded = false,
        )
        when (resolvedAvailability) {
            HudReattachAvailability.NotInInventory,
            HudReattachAvailability.Loading,
            -> {
                performHaptic(HapticEffect.REJECT)
                hudPanelStatusMessage = ctx.getString(ViewerResourceBridge.stringResByName("world_hud_reattach_unavailable", "Re-attach unavailable (not in inventory)"))
                hudPanelStatusIsError = true
            }

            HudReattachAvailability.InTrash -> {
                performHaptic(HapticEffect.REJECT)
                hudPanelStatusMessage = ctx.getString(ViewerResourceBridge.stringResByName("core_notice_item_in_trash_attach", "Cannot attach %1\$s while it is in Trash."), option.label)
                hudPanelStatusIsError = true
            }

            HudReattachAvailability.Available -> {
                val item = option.attachItemId?.let { resolvedInventory.findItem(it) }
                if (item == null) {
                    performHaptic(HapticEffect.REJECT)
                    hudPanelStatusMessage = ctx.getString(ViewerResourceBridge.stringResByName("world_hud_reattach_unavailable", "Re-attach unavailable (not in inventory)"))
                    hudPanelStatusIsError = true
                } else {
                    attachConflictCoordinator.attachItem(
                        item = item,
                        add = true,
                        attachmentPt = option.pointId,
                        displayName = option.label,
                        onConflictOpened = { performHaptic(HapticEffect.REJECT) },
                    )
                }
            }
        }
    }
    val hudScaleFor = remember(renderer, hudScalePercent) {
        { localId: Long -> renderer.hudTransformFor(localId).scaleFactor }
    }
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(ViewerResourceBridge.stringResByName("world_hud_panel_title", "Worn HUDs")),
        sheetState = hudSheetState,
        accentColor = MaterialTheme.colorScheme.primary,
        onClose = onDismiss,
        closeTestTag = "world_hud_panel_close",
        closeContentDescription = stringResource(ViewerResourceBridge.stringResByName("world_hud_panel_close_cd", "Close Worn HUDs")),
        scrollableBody = true,
        playTransitionSound = true,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("world_worn_hud_sheet"),
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
    ) {
        WornHudPanel(
            wornHuds = wornHuds,
            visibleHudIds = visibleHudIds,
            detachedHuds = detachedSessionHuds,
            viewportHeightPx = viewportHeightPx,
            hudScaleFor = hudScaleFor,
            canReattach = { option ->
                evaluateAvailability(option) == HudReattachAvailability.Available
            },
            reattachAvailability = evaluateAvailability,
            hasSharedMedia = { option ->
                hudMediaByLocalId[option.localId] != null
            },
            statusMessage = hudPanelStatusMessage,
            statusIsError = hudPanelStatusIsError,
            canShowHuds = canShowHuds,
            canTouchHud = { option -> !rlvaEnabled || host.session.rlva.canTouchHud(option.fullId) },
            rlvaRestrictionNotice = rlvaRestrictionNotice,
            mouselookHiddenNotice = mouselookHiddenNotice,
            canMutateAttachments = canMutateAttachments,
            mutationBlockedNotice = mutationBlockedNotice,
            showAllTestTag = "world_hud_show_all",
            hideAllTestTag = "world_hud_hide_all",
            loupeModeEnabled = loupeModeEnabled,
            onToggleLoupeMode = {
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                onToggleLoupeMode()
            },
            macroRecordModeEnabled = macroRecordModeEnabled,
            onToggleMacroRecordMode = {
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                onToggleMacroRecordMode()
            },
            macroStripVisible = hudMacroStripVisible,
            onToggleMacroStripVisible = { visible ->
                performHaptic(HapticEffect.CHIP_TAP)
                host.setHudMacroStripVisible(visible)
            },
            hudTapMacros = hudTapMacros,
            onTriggerMacro = { macro ->
                val result = host.triggerHudTapMacro(macro)
                performHaptic(if (result.succeeded) HapticEffect.CONFIRM else HapticEffect.REJECT)
                hudPanelStatusMessage = result.message
                hudPanelStatusIsError = !result.succeeded
            },
            onRenameMacro = { macroId, newLabel ->
                if (host.renameHudTapMacro(macroId, newLabel)) {
                    performHaptic(HapticEffect.CONFIRM)
                }
            },
            macroNameFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            onMoveMacro = { macroId, newIndex ->
                if (host.reorderHudTapMacro(macroId, newIndex)) {
                    performHaptic(HapticEffect.CHIP_TAP)
                }
            },
            onDeleteMacro = { macroId ->
                val deletedLabel = (
                    hudTapMacros.firstOrNull { it.id == macroId }
                        ?: host.hudTapMacros.value.firstOrNull { it.id == macroId }
                    )?.label
                if (host.deleteHudTapMacro(macroId)) {
                    performHaptic(HapticEffect.CONFIRM)
                    if (!deletedLabel.isNullOrBlank()) {
                        hudPanelStatusMessage = ctx.getString(
                            FeatureWorldToolsR.string.world_hud_macro_deleted_status,
                            LocaleFormatters.isolateBidi(deletedLabel),
                        )
                        hudPanelStatusIsError = false
                    }
                }
            },
            onShowAll = {
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.showAllHuds()
                onSyncHudState()
            },
            onHideAll = {
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.hideAllHuds()
                onHideAllHuds()
            },
            onOpenScaleAndPadding = {
                performHaptic(HapticEffect.CHIP_TAP)
                onOpenScaleAndPadding()
            },
            onToggleHudVisibility = { option ->
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.toggleHudVisibility(option.localId)
                onSyncHudState()
            },
            onBringHudToFront = { option ->
                if (!canShowHuds) return@WornHudPanel
                if (renderer.bringHudToFront(option.localId)) {
                    performHaptic(HapticEffect.CHIP_TAP)
                }
                onSyncHudState()
            },
            onOpenHudMedia = { option ->
                if (!canShowHuds || (rlvaEnabled && !host.session.rlva.canTouchHud(option.fullId))) {
                    return@WornHudPanel
                }
                val hudMediaMatch = hudMediaByLocalId[option.localId]
                    ?: SharedMediaLogic.findFirstLinksetMediaFace(
                        scene = host.session.scene,
                        rootLocalId = option.localId,
                    )
                if (hudMediaMatch != null) {
                    performHaptic(HapticEffect.CHIP_TAP)
                    val (mediaObj, faceIndex) = hudMediaMatch
                    host.session.requestObjectProperties(mediaObj.localId, mediaObj.fullId)
                    onOpenHudMediaTarget(
                        SharedMediaTarget(
                            hit = SharedMediaLogic.buildHudMenuMediaPickHit(mediaObj, faceIndex),
                            faceIndex = faceIndex,
                            isHud = true,
                        ),
                    )
                }
            },
            onAdjustHud = { option ->
                if (!canShowHuds) return@WornHudPanel
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.startEditingHud(option.localId)
                onStartEditingHud()
            },
            onDetachHud = { option ->
                if (!canMutateAttachments) return@WornHudPanel
                val isTemporary = option.isTemporaryOnRez || host.session.scene.get(option.localId)?.isTemporaryOnRez == true
                val result = host.session.detachWornObjectResult(
                    localId = option.localId,
                    attachmentPointName = option.pointName,
                )
                performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                val errorMessage = formatHudOutfitActionError(ctx, result)
                if (errorMessage == null) {
                    if (!isTemporary) {
                        onDetachedSessionHudsChanged(recordDetachedHud(detachedSessionHuds, option))
                        hudHydrator.hydrateMissing(listOf(option))
                    }
                    hudPanelStatusMessage = null
                    hudPanelStatusIsError = false
                } else {
                    hudPanelStatusMessage = errorMessage
                    hudPanelStatusIsError = true
                }
            },
            onDetachAllHuds = {
                if (!canMutateAttachments) return@WornHudPanel
                val hudsBeforeDetach = wornHuds
                val temporaryLocalIds = hudsBeforeDetach.asSequence()
                    .filter { it.isTemporaryOnRez || host.session.scene.get(it.localId)?.isTemporaryOnRez == true }
                    .map { it.localId }
                    .toHashSet()
                val result = host.session.detachAllHudsResult()
                performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                if (result is OutfitActionResult.Success) {
                    val newlyDetached = selectDetachedHudsFromBatchResult(
                        hudsBeforeDetach = hudsBeforeDetach,
                        result = result,
                    ).filterNot { it.isTemporaryOnRez || it.localId in temporaryLocalIds }
                    if (newlyDetached.isNotEmpty()) {
                        val updatedDetached = newlyDetached.fold(detachedSessionHuds) { acc, option ->
                            recordDetachedHud(acc, option)
                        }
                        onDetachedSessionHudsChanged(updatedDetached)
                        hudHydrator.hydrateMissing(newlyDetached)
                    }
                    hudPanelStatusMessage = result.formatLocalizedDetail(ctx, result.detail.orEmpty())
                    hudPanelStatusIsError = false
                } else {
                    hudPanelStatusMessage = formatHudOutfitActionError(ctx, result)
                    hudPanelStatusIsError = true
                }
            },
            canDropHud = { option ->
                !option.isTemporaryOnRez && host.session.scene.get(option.localId)?.isTemporaryOnRez != true
            },
            rlvaAllowsRez = rlvaAllowsRez,
            onDropHud = { option ->
                if (!canMutateAttachments || !rlvaAllowsRez) return@WornHudPanel
                val result = host.session.dropWornObjectResult(
                    localId = option.localId,
                    attachmentPointName = option.pointName,
                )
                performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                val errorMessage = formatHudOutfitActionError(ctx, result)
                if (errorMessage == null) {
                    hudPanelStatusMessage = ctx.getString(ViewerResourceBridge.stringResByName("world_hud_status_drop_requested", "Drop requested for %1\$s."), option.label)
                    hudPanelStatusIsError = false
                } else {
                    hudPanelStatusMessage = errorMessage
                    hudPanelStatusIsError = true
                }
            },
            onReattachHud = { option ->
                if (!canMutateAttachments) return@WornHudPanel
                when (evaluateAvailability(option)) {
                    HudReattachAvailability.Loading -> {
                        val _ = coroutineScope.launch {
                            val hydratedInventory = hudHydrator.ensureHydrated(option)
                            if (!latestCanMutateAttachments) return@launch
                            performReattachWithInventory(option, hydratedInventory)
                        }
                    }

                    else -> performReattachWithInventory(option, inventoryState)
                }
            },
            onClose = onDismiss,
            includePanelChrome = false,
        )
    }
    AttachmentConflictCoordinatorHost(
        host = host,
        coordinator = attachConflictCoordinator,
        isConnected = connectionState == ConnectionState.CONNECTED,
        isOutfitMutationBusy = isOutfitMutationBusy,
        onStatus = handleAttachStatus,
        onAttachResult = handleAttachResult,
    )
}
