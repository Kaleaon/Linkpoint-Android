@file:OptIn(ExperimentalMaterial3Api::class)

package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldWornHudSheet(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    ctx: android.content.Context,
    connectionState: ConnectionState,
    surfaceViewHeightPx: Int?,
    wornHuds: List<HudOption>,
    visibleHudIds: List<Long>,
    detachedSessionHuds: List<HudOption>,
    hudGlobalScale: Float,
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
        connectionState != ConnectionState.CONNECTED -> stringResource(R.string.outfits_action_not_connected)
        isOutfitMutationBusy -> stringResource(R.string.core_notice_outfit_op_in_progress)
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
        !rlvaCanShowHuds -> stringResource(R.string.world_hud_rlva_hidden_notice)
        rlvaTouchHudRestricted -> stringResource(R.string.world_hud_rlva_touch_locked_notice)
        else -> null
    }
    val mouselookHiddenNotice = if (hiddenByMouselook) {
        stringResource(R.string.world_hud_mouselook_hidden_notice)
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
    LaunchedEffect(connectionState) {
        if (connectionState == ConnectionState.DISCONNECTED) {
            hudPanelStatusMessage = null
            hudPanelStatusIsError = false
            hudHydrator.clear()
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
                hudPanelStatusMessage = ctx.getString(R.string.world_hud_reattach_unavailable)
                hudPanelStatusIsError = true
            }

            HudReattachAvailability.InTrash -> {
                performHaptic(HapticEffect.REJECT)
                hudPanelStatusMessage = ctx.getString(R.string.core_notice_item_in_trash_attach, option.label)
                hudPanelStatusIsError = true
            }

            HudReattachAvailability.Available -> {
                val item = option.attachItemId?.let { resolvedInventory.findItem(it) }
                if (item == null) {
                    performHaptic(HapticEffect.REJECT)
                    hudPanelStatusMessage = ctx.getString(R.string.world_hud_reattach_unavailable)
                    hudPanelStatusIsError = true
                } else {
                    val result = host.session.attachInventoryItemResult(
                        item = item,
                        attachmentPt = option.pointId,
                        add = true,
                    )
                    performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                    val errorMessage = formatHudOutfitActionError(ctx, result)
                    if (errorMessage == null) {
                        onDetachedSessionHudsChanged(
                            latestDetachedSessionHuds.filterNot {
                                it.attachItemId == option.attachItemId && it.localId == option.localId
                            },
                        )
                        hudPanelStatusMessage = null
                        hudPanelStatusIsError = false
                    } else {
                        hudPanelStatusMessage = errorMessage
                        hudPanelStatusIsError = true
                    }
                }
            }
        }
    }
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(R.string.world_hud_panel_title),
        sheetState = hudSheetState,
        playTransitionSound = true,
        delegateHeaderFocus = true,
        compactHeightScrollAdaptive = false,
        modifier = Modifier.testTag("world_worn_hud_sheet"),
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = 4.dp),
        ) {
            WornHudPanel(
                wornHuds = wornHuds,
                visibleHudIds = visibleHudIds,
                detachedHuds = detachedSessionHuds,
                viewportHeightPx = viewportHeightPx,
                hudScaleFor = { hudGlobalScale },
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
                                R.string.world_hud_macro_deleted_status,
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
                    val result = host.session.detachWornObjectResult(
                        localId = option.localId,
                        attachmentPointName = option.pointName,
                    )
                    performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                    val errorMessage = formatHudOutfitActionError(ctx, result)
                    if (errorMessage == null) {
                        onDetachedSessionHudsChanged(recordDetachedHud(detachedSessionHuds, option))
                        hudHydrator.hydrateMissing(listOf(option))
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
                    val result = host.session.detachAllHudsResult()
                    performHaptic(if (result.isSuccess) HapticEffect.CONFIRM else HapticEffect.REJECT)
                    val errorMessage = formatHudOutfitActionError(ctx, result)
                    if (errorMessage == null) {
                        val remainingWornIds = host.session.wornAttachmentIds.value
                        val newlyDetached = hudsBeforeDetach.filter { option ->
                            option.attachItemId == null || option.attachItemId !in remainingWornIds
                        }
                        val updatedDetached = newlyDetached.fold(detachedSessionHuds) { acc, option ->
                            recordDetachedHud(acc, option)
                        }
                        onDetachedSessionHudsChanged(updatedDetached)
                        hudHydrator.hydrateMissing(newlyDetached)
                        hudPanelStatusMessage = (result as? OutfitActionResult.Success)?.detail
                        hudPanelStatusIsError = false
                    } else {
                        hudPanelStatusMessage = errorMessage
                        hudPanelStatusIsError = true
                    }
                },
                canDropHud = { option ->
                    host.session.scene.get(option.localId)?.isTemporaryOnRez != true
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
                        hudPanelStatusMessage = ctx.getString(R.string.world_hud_status_drop_requested, option.label)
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
            )
        }
    }
}

@Composable
internal fun WorldToolsTeleportHistoryPanel(
    entries: List<TeleportHistoryEntry>,
    canTeleport: Boolean,
    rlvaBlocked: Boolean,
    isOffline: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onTeleport: (TeleportHistoryEntry) -> Unit,
    onOpenFullHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedToolPanel(
        title = stringResource(R.string.world_tools_teleport_history_title),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "world_tools_close_button",
        closeContentDescription = stringResource(R.string.world_tools_close_cd),
        scrollableBody = true,
        embeddedInSheet = true,
        modifier = modifier.testTag("world_tools_teleport_history_panel"),
    ) {
        ThemedFlowActionRow(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onBack,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_tools_teleport_history_back"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.Back,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_tools_teleport_history_back))
            }
            ThemedButton(
                onClick = onOpenFullHistory,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_tools_open_full_places_history"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.Compass,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_tools_teleport_history_open_full))
            }
        }

        if (rlvaBlocked) {
            Text(
                text = stringResource(R.string.world_tools_teleport_history_rlva_blocked),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier.testTag("world_tools_teleport_history_rlva_notice"),
            )
        } else if (isOffline) {
            Text(
                text = stringResource(R.string.world_area_search_teleport_disconnected),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_tools_teleport_history_offline_notice"),
            )
        }

        if (entries.isEmpty()) {
            Text(
                text = stringResource(R.string.world_places_empty_history),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .testTag("world_tools_teleport_history_empty"),
            )
        } else {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            Column(
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                for ((index, entry) in entries.withIndex()) {
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_tools_teleport_history_row_$index"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp), // guardrail-allow-literal-spacing: tight micro-gap between compact inline elements
                            ) {
                                Text(
                                    text = entry.regionName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = entry.coordinatesLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                            ThemedButton(
                                onClick = { onTeleport(entry) },
                                enabled = canTeleport,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("world_tools_teleport_history_go_$index"),
                            ) {
                                Text(stringResource(R.string.world_area_search_action_teleport))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
    }
}
