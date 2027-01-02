package app.linkpoint.viewer.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.AoSlotConfig
import app.linkpoint.core.tools.AoStepDirection
import app.linkpoint.core.tools.ZhaoAoImportResult
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.rememberBevelRaised
import app.linkpoint.viewer.ui.components.resolveInventoryPickerLoadState
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.usesFlatThemedAccordionBody
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private enum class AoDrawerTab(val id: String) {
    AO_SLOTS("slots"),
    DANCE_DECK("dance_deck"),
}

private enum class AoAnimPickerTarget {
    AO_SLOT,
    DANCE_DECK,
}

/**
 * In-world **Client-Side Animation Overrider (AO)** manager sheet docked directly in the World HUD.
 * Drives `AgentAnimation` natively without script lag or HUD attachment slots, and follows all
 * Linkpoint themes and layout packs via [ThemedToolPanel] and Material 3 color tokens.
 */
@Composable
fun WorldAoDrawer(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val profile by host.aoProfile.collectAsStateWithLifecycle()
    val runtime by host.aoRuntime.collectAsStateWithLifecycle()
    val beatClock by host.beatClock.collectAsStateWithLifecycle()
    val danceDeck by host.danceDeckState.collectAsStateWithLifecycle()
    val syncedDance by host.syncedGroupDanceState.collectAsStateWithLifecycle()
    val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = rememberRlvaInventoryLocked(host)
    val scope = rememberCoroutineScope()

    val activeSet = profile.activeSet()
    var selectedTab by rememberSaveable { mutableStateOf(AoDrawerTab.AO_SLOTS) }
    var selectedSlot by remember { mutableStateOf(AoSlot.STAND) }
    var animPickerTarget by remember { mutableStateOf(AoAnimPickerTarget.AO_SLOT) }
    var showInviteNearbyDialog by remember { mutableStateOf(false) }
    var previewAnimNameHint by remember { mutableStateOf<String?>(null) }
    var showCreateSetDialog by remember { mutableStateOf(false) }
    var showRenameSetDialog by remember { mutableStateOf(false) }
    var showDeleteSetConfirm by remember { mutableStateOf(false) }
    var newSetName by remember { mutableStateOf("") }
    var renameSetName by remember { mutableStateOf("") }
    var showAnimPicker by remember { mutableStateOf(false) }
    var animSearch by remember { mutableStateOf("") }
    var animFolderState by remember { mutableStateOf<AsyncLoadState<Unit>>(AsyncLoadState.Idle) }
    var showNotecardPicker by remember { mutableStateOf(false) }
    var notecardSearch by remember { mutableStateOf("") }
    var notecardFolderState by remember { mutableStateOf<AsyncLoadState<Unit>>(AsyncLoadState.Idle) }
    var importingNotecard by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var importResult by remember { mutableStateOf<ZhaoAoImportResult?>(null) }

    val selfId = host.session.selfId ?: Messages.NULL_UUID
    val activePreviewAnimId = remember(appearanceRevision, selfId) {
        if (selfId != Messages.NULL_UUID) {
            host.session.scene.localPreviewAnimation(selfId)
        } else {
            null
        }
    }
    val activePreviewName = remember(activePreviewAnimId, activeSet, danceDeck.queue, previewAnimNameHint) {
        val targetId = activePreviewAnimId ?: return@remember null
        activeSet.slots.values.firstNotNullOfOrNull { list ->
            list.firstOrNull { it.assetId == targetId }
        }?.name
            ?: danceDeck.queue.firstOrNull { it.assetId == targetId }?.name
            ?: previewAnimNameHint
            ?: "—"
    }

    fun toggleLocalPreview(assetId: UUID, name: String) {
        val started = host.toggleLocalPreviewAnimation(assetId)
        previewAnimNameHint = if (started) name else null
    }

    DisposableEffect(host) {
        onDispose {
            host.clearLocalPreviewAnimationForSelf()
            host.danceDeck.setDanceDeckVisible(false)
        }
    }

    val loadingAnimsMsg = stringResource(FeatureWorldToolsR.string.world_world_ao_loading_animations_folder)
    val loadAnimsFailedMsg = stringResource(ViewerResourceBridge.stringResByName("world_ao_load_animations_failed"))
    val loadingNotecardsMsg = stringResource(FeatureWorldToolsR.string.world_world_ao_loading_notecards_folder)
    val loadNotecardsFailedMsg = stringResource(ViewerResourceBridge.stringResByName("world_ao_load_notecards_failed"))

    fun loadAnimFolder(folderId: java.util.UUID) {
        if (host.rlvaEnabled.value && !host.session.rlva.canOpenInventory()) return
        scope.launch {
            animFolderState = AsyncLoadState.Loading(loadingAnimsMsg)
            try {
                host.session.fetchInventoryFolder(folderId)
                animFolderState = AsyncLoadState.Loaded(Unit)
            } catch (e: CancellationException) {
                animFolderState = AsyncLoadState.Idle
                throw e
            } catch (_: Exception) {
                animFolderState = AsyncLoadState.Error(loadAnimsFailedMsg)
            }
        }
    }

    fun loadNotecardFolder(folderId: java.util.UUID) {
        if (host.rlvaEnabled.value && !host.session.rlva.canOpenInventory()) return
        scope.launch {
            notecardFolderState = AsyncLoadState.Loading(loadingNotecardsMsg)
            try {
                host.session.fetchInventoryFolder(folderId)
                notecardFolderState = AsyncLoadState.Loaded(Unit)
            } catch (e: CancellationException) {
                notecardFolderState = AsyncLoadState.Idle
                throw e
            } catch (_: Exception) {
                notecardFolderState = AsyncLoadState.Error(loadNotecardsFailedMsg)
            }
        }
    }

    val liveSubtitle = when (selectedTab) {
        AoDrawerTab.AO_SLOTS -> resolveAoLiveSubtitle(runtime = runtime, activeSet = activeSet)
        AoDrawerTab.DANCE_DECK -> resolveDanceDeckSubtitle(beatClock = beatClock)
    }

    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }

    LaunchedEffect(collapsed, selectedTab) {
        host.danceDeck.setDanceDeckVisible(!collapsed && selectedTab == AoDrawerTab.DANCE_DECK)
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var loadedAnimations by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedAnimations by remember { mutableStateOf(false) }
    LaunchedEffect(collapsed, showAnimPicker, rlvaInventoryLocked, inv.items, activeLocaleTags, defaultLocale) {
        if (collapsed || !showAnimPicker || rlvaInventoryLocked) {
            if (rlvaInventoryLocked) {
                loadedAnimations = emptyList()
            }
            hasLoadedAnimations = false
            return@LaunchedEffect
        }
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = false,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedAnimations,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        loadedAnimations = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            items = inv.items,
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
        hasLoadedAnimations = true
    }

    var loadedNotecards by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedNotecards by remember { mutableStateOf(false) }
    LaunchedEffect(collapsed, showNotecardPicker, rlvaInventoryLocked, inv.items, activeLocaleTags, defaultLocale) {
        if (collapsed || !showNotecardPicker || rlvaInventoryLocked) {
            if (rlvaInventoryLocked) {
                loadedNotecards = emptyList()
            }
            hasLoadedNotecards = false
            return@LaunchedEffect
        }
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = false,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedNotecards,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        loadedNotecards = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            items = inv.items,
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
        hasLoadedNotecards = true
    }

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_ao_panel_title),
        subtitle = liveSubtitle,
        accentColor = cs.primary,
        onClose = {
            host.clearLocalPreviewAnimationForSelf()
            host.danceDeck.setDanceDeckVisible(false)
            onClose()
        },
        showBody = !collapsed,
        headerActions = {
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "ao_collapse_toggle",
            )
        },
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        stargateChevronIndex = selectedTab.ordinal,
        modifier = modifier.testTag("world_ao_drawer"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val tabSlotsLabel = stringResource(FeatureWorldToolsR.string.world_ao_tab_slots)
            val tabDanceDeckLabel = stringResource(FeatureWorldToolsR.string.world_ao_tab_dance_deck)
            val drawerTabEntries = remember(tabSlotsLabel, tabDanceDeckLabel) {
                listOf(
                    SubViewEntry(id = AoDrawerTab.AO_SLOTS.id, label = tabSlotsLabel),
                    SubViewEntry(id = AoDrawerTab.DANCE_DECK.id, label = tabDanceDeckLabel),
                )
            }
            ThemedSegmentedSubViewBar(
                entries = drawerTabEntries,
                selectedId = selectedTab.id,
                onSelect = { tabId ->
                    selectedTab = AoDrawerTab.entries.firstOrNull { it.id == tabId } ?: AoDrawerTab.AO_SLOTS
                },
                compact = true,
                hideOnLcars = false,
                testTagProvider = { entry -> "ao_tab_${entry.id}" },
            )

            if (activePreviewAnimId != null && activePreviewName != null) {
                AoLocalPreviewBanner(
                    previewName = activePreviewName,
                    onStopPreview = {
                        host.clearLocalPreviewAnimationForSelf()
                        previewAnimNameHint = null
                    },
                )
            }

            if (selectedTab == AoDrawerTab.DANCE_DECK) {
                AoDanceDeckPane(
                    beatClock = beatClock,
                    danceDeck = danceDeck,
                    syncedDance = syncedDance,
                    activePreviewAnimId = activePreviewAnimId,
                    onTapTempo = host.danceDeck::recordTapTempo,
                    onClearManualTempo = host.danceDeck::clearManualTempo,
                    onSelectBarInterval = host.danceDeck::setBarInterval,
                    onTogglePlayback = host.danceDeck::togglePlayback,
                    onStartSyncedGroup = host.danceDeck::startSyncedGroupDance,
                    onOpenInviteNearby = { showInviteNearbyDialog = true },
                    onAcceptSyncInvite = host.danceDeck::acceptSyncedDanceInvite,
                    onDeclineSyncInvite = host.danceDeck::declineSyncedDanceInvite,
                    onLeaveSyncedGroup = host.danceDeck::leaveSyncedGroupDance,
                    onAddDance = {
                        animPickerTarget = AoAnimPickerTarget.DANCE_DECK
                        animSearch = ""
                        animFolderState = AsyncLoadState.Idle
                        showAnimPicker = true
                        if (!rlvaInventoryLocked) {
                            val animFolder = inv.personalSystemFolder(20)
                            if (animFolder != null && animFolder.id !in inv.loaded) {
                                loadAnimFolder(animFolder.id)
                            }
                        }
                    },
                    onPlayDanceNow = host.danceDeck::playDanceNow,
                    onTogglePreviewDance = ::toggleLocalPreview,
                    onMoveDance = host.danceDeck::moveDance,
                    onRemoveDance = host.danceDeck::removeDance,
                )
            } else {
                AoTransportBar(
                    enabled = profile.enabled,
                    activeSet = activeSet,
                    runtime = runtime,
                    onStep = host::stepAoSlotNow,
                )

                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.world_ao_client_enabled_title),
                    summary = stringResource(FeatureWorldToolsR.string.world_ao_client_enabled_summary),
                    checked = profile.enabled,
                    onCheckedChange = host::setAoEnabled,
                    modifier = Modifier.testTag("ao_master_toggle"),
                )

                WorldAoSecondaryAccordions(
                    profile = profile,
                    activeSet = activeSet,
                    selectedSlot = selectedSlot,
                    runtime = runtime,
                    activePreviewAnimId = activePreviewAnimId,
                    onSelectSet = host::selectAoSet,
                    onRenameSet = {
                        renameSetName = activeSet.name
                        showRenameSetDialog = true
                    },
                    onDeleteSet = { showDeleteSetConfirm = true },
                    onCreateSet = {
                        newSetName = ""
                        showCreateSetDialog = true
                    },
                    onImportNotecard = {
                        notecardSearch = ""
                        importError = null
                        notecardFolderState = AsyncLoadState.Idle
                        showNotecardPicker = true
                        if (!rlvaInventoryLocked) {
                            val notecardFolder = inv.personalSystemFolder(InventoryActionLogic.ASSET_NOTECARD)
                            if (notecardFolder != null && notecardFolder.id !in inv.loaded) {
                                loadNotecardFolder(notecardFolder.id)
                            }
                        }
                    },
                    onSelectSitOverrideMode = { mode -> host.updateAoSetOptions(activeSet.id, sitOverrideMode = mode) },
                    onToggleMouselookStandDisable = { host.updateAoSetOptions(activeSet.id, mouselookStandDisable = it) },
                    onToggleYieldToHud = { host.updateAoSetOptions(activeSet.id, yieldToHudAo = it) },
                    onSelectSlot = { selectedSlot = it },
                    onAddAnimation = {
                        animPickerTarget = AoAnimPickerTarget.AO_SLOT
                        animSearch = ""
                        animFolderState = AsyncLoadState.Idle
                        showAnimPicker = true
                        if (!rlvaInventoryLocked) {
                            val animFolder = inv.personalSystemFolder(20)
                            if (animFolder != null && animFolder.id !in inv.loaded) {
                                loadAnimFolder(animFolder.id)
                            }
                        }
                    },
                    onUpdateSlotConfig = { cycleEnabled, randomize, cycleSeconds ->
                        host.updateAoSlotConfig(
                            setId = activeSet.id,
                            slot = selectedSlot,
                            cycleEnabled = cycleEnabled,
                            randomize = randomize,
                            cycleSeconds = cycleSeconds,
                        )
                    },
                    onPlayAnimation = { assetId -> host.selectAoSlotAnimation(selectedSlot, assetId) },
                    onTogglePreviewAnimation = ::toggleLocalPreview,
                    onMoveAnimation = { from, to -> host.moveAoAnimation(selectedSlot, from, to) },
                    onRemoveAnimation = { assetId -> host.removeAnimationFromAo(selectedSlot, assetId) },
                )
            }
        }
    }

    if (showInviteNearbyDialog) {
        DanceSyncInviteNearbyDialog(
            nearbyAvatars = nearbyAvatars,
            selfId = host.session.selfId,
            alreadyJoinedIds = syncedDance.participants.map { it.agentId }.toSet(),
            canShowNames = privacyPolicy.canShowNames,
            onInvite = host.danceDeck::inviteNearbyToSyncedDance,
            onDismiss = { showInviteNearbyDialog = false },
        )
    }

    if (showRenameSetDialog) {
        AoRenameSetDialog(
            name = renameSetName,
            onNameChange = { renameSetName = it },
            worldInput = host.worldInput,
            onSave = {
                host.renameAoSet(activeSet.id, renameSetName)
                showRenameSetDialog = false
            },
            onDismiss = { showRenameSetDialog = false },
        )
    }

    if (showDeleteSetConfirm && profile.sets.size > 1) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_ao_confirm_delete_set_title),
            message = stringResource(FeatureWorldToolsR.string.world_ao_confirm_delete_set_message, activeSet.name),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_delete_action")),
            onConfirm = {
                showDeleteSetConfirm = false
                host.deleteAoSet(activeSet.id)
            },
            onDismiss = { showDeleteSetConfirm = false },
            confirmTestTag = "ao_delete_set_confirm",
        )
    }

    if (showCreateSetDialog) {
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.world_world_ao_new_ao_set),
            onDismissRequest = { showCreateSetDialog = false },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        host.createAoSet(newSetName)
                        showCreateSetDialog = false
                    },
                    enabled = newSetName.trim().isNotEmpty(),
                ) { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_create)) }
            },
            dismissButton = {
                ThemedButton(onClick = {
                    showCreateSetDialog = false
                }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_cancel)) }
            },
        ) {
            ThemedTextField(
                value = newSetName,
                onValueChange = { newSetName = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_set_name)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_e_g_formal_club_casual)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("ao_new_set_name_input"),
            )
        }
    }

    if (showAnimPicker) {
        val animPickerTitle = when (animPickerTarget) {
            AoAnimPickerTarget.AO_SLOT ->
                stringResource(FeatureWorldToolsR.string.world_world_ao_add_animation, stringResource(selectedSlot.labelRes()))

            AoAnimPickerTarget.DANCE_DECK ->
                stringResource(FeatureWorldToolsR.string.world_ao_dance_add_picker_title)
        }
        if (rlvaInventoryLocked) {
            RlvaInventoryLockedModalDialog(
                host = host,
                title = animPickerTitle,
                testTag = "ao_anim_picker_rlva_locked",
                onDismiss = { showAnimPicker = false },
            )
        } else {
            val filtered =
                remember(loadedAnimations, animSearch) {
                    val q = animSearch.trim().lowercase()
                    if (q.isEmpty()) {
                        loadedAnimations
                    } else {
                        loadedAnimations.filter { it.name.lowercase().contains(q) }
                    }
                }
            ThemedDialog(
                title = animPickerTitle,
                onDismissRequest = { showAnimPicker = false },
                modifier = Modifier.testTag("ao_anim_picker_dialog"),
                scrollableBody = false,
                confirmButton = {
                    ThemedButton(onClick = {
                        showAnimPicker = false
                    }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(ViewerResourceBridge.stringResByName("world_world_ao_done"))) }
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSearchTextField(
                        value = animSearch,
                        onValueChange = { animSearch = it },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_filter_animations)) },
                        singleLine = true,
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("ao_anim_picker_search"),
                    )
                    val animFolder = inv.personalSystemFolder(20)
                    val animPickerState = resolveInventoryPickerLoadState(animFolderState, filtered)
                    LinkpointAsyncStateContainer(
                        state = animPickerState,
                        modifier = Modifier.fillMaxWidth(),
                        loadingLabel = loadingAnimsMsg,
                        loadingLayout = LinkpointLoadingLayout.Block,
                        emptyMessage = stringResource(FeatureWorldToolsR.string.world_world_ao_no_loaded_animations_found_browse),
                        emptyAction = if (animFolder != null) {
                            {
                                ThemedButton(
                                    onClick = { loadAnimFolder(animFolder.id) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(FeatureWorldToolsR.string.world_world_ao_load_animations_folder))
                                }
                            }
                        } else {
                            null
                        },
                        errorMessage = loadAnimsFailedMsg,
                        onRetry = animFolder?.let { folder -> { loadAnimFolder(folder.id) } },
                        testTagPrefix = "ao_anim_picker",
                    ) { animItems ->
                        Column(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .adaptiveViewportMaxHeight(
                                    viewportFraction = 0.45f,
                                    fallbackMaxHeight = 280.dp,
                                )
                                .compactChromeAdaptiveVerticalScroll(),
                        ) {
                            for (item in animItems.take(80)) {
                                val itemAssetId = item.assetId ?: item.id
                                val isItemPreviewing = activePreviewAnimId == itemAssetId
                                SafeListItem(
                                    headlineContent = {
                                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent =
                                    item.description.takeIf { it.isNotBlank() }?.let { desc ->
                                        { Text(desc, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    },
                                    trailingContent = {
                                        ThemedIconButton(
                                            onClick = { toggleLocalPreview(itemAssetId, item.name) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("ao_picker_preview_anim_$itemAssetId"),
                                        ) {
                                            Icon(
                                                imageVector = if (isItemPreviewing) {
                                                    LinkpointIcons.Action.VisibilityOff
                                                } else {
                                                    LinkpointIcons.Action.VisibilityOn
                                                },
                                                contentDescription = if (isItemPreviewing) {
                                                    stringResource(FeatureWorldToolsR.string.world_ao_stop_preview_anim_cd, item.name)
                                                } else {
                                                    stringResource(FeatureWorldToolsR.string.world_ao_preview_anim_cd, item.name)
                                                },
                                                tint = if (isItemPreviewing) contentCs.primary else contentCs.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    role = Role.Button,
                                    onClick = {
                                        when (animPickerTarget) {
                                            AoAnimPickerTarget.AO_SLOT -> host.addAnimationToAo(selectedSlot, item)
                                            AoAnimPickerTarget.DANCE_DECK -> host.danceDeck.addDance(item)
                                        }
                                        showAnimPicker = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNotecardPicker) {
        if (rlvaInventoryLocked) {
            RlvaInventoryLockedModalDialog(
                host = host,
                title = stringResource(FeatureWorldToolsR.string.world_world_ao_import_zhao_title),
                testTag = "ao_notecard_picker_rlva_locked",
                onDismiss = { showNotecardPicker = false },
            )
        } else {
            val filteredNotecards =
                remember(loadedNotecards, notecardSearch) {
                    val q = notecardSearch.trim().lowercase()
                    if (q.isEmpty()) {
                        loadedNotecards
                    } else {
                        loadedNotecards.filter { it.name.lowercase().contains(q) }
                    }
                }
            ThemedDialog(
                title = stringResource(FeatureWorldToolsR.string.world_world_ao_import_zhao_title),
                onDismissRequest = {
                    if (!importingNotecard) {
                        showNotecardPicker = false
                    }
                },
                canDismiss = !importingNotecard,
                modifier = Modifier.testTag("ao_notecard_picker_dialog"),
                scrollableBody = false,
                confirmButton = {
                    ThemedButton(
                        onClick = { showNotecardPicker = false },
                        enabled = !importingNotecard,
                        variant = ThemedButtonVariant.TEXT,
                    ) { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_cancel)) }
                },
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSearchTextField(
                        value = notecardSearch,
                        onValueChange = { notecardSearch = it },
                        label = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_filter_notecards)) },
                        singleLine = true,
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("ao_notecard_picker_search"),
                    )
                    AoNotecardImportStatus(importingNotecard = importingNotecard, importError = importError)
                    val notecardFolder = inv.personalSystemFolder(InventoryActionLogic.ASSET_NOTECARD)
                    val notecardPickerState = resolveInventoryPickerLoadState(notecardFolderState, filteredNotecards)
                    LinkpointAsyncStateContainer(
                        state = notecardPickerState,
                        modifier = Modifier.fillMaxWidth(),
                        loadingLabel = loadingNotecardsMsg,
                        loadingLayout = LinkpointLoadingLayout.Block,
                        emptyMessage = stringResource(FeatureWorldToolsR.string.world_world_ao_no_loaded_notecards_found),
                        emptyAction = if (notecardFolder != null) {
                            {
                                ThemedButton(
                                    onClick = { loadNotecardFolder(notecardFolder.id) },
                                    enabled = !importingNotecard,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text(stringResource(FeatureWorldToolsR.string.world_world_ao_load_notecards_folder))
                                }
                            }
                        } else {
                            null
                        },
                        errorMessage = loadNotecardsFailedMsg,
                        onRetry = notecardFolder?.let { folder -> { loadNotecardFolder(folder.id) } },
                        testTagPrefix = "ao_notecard_picker",
                    ) { notecardItems ->
                        Column(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .adaptiveViewportMaxHeight(
                                    viewportFraction = 0.45f,
                                    fallbackMaxHeight = 280.dp,
                                )
                                .compactChromeAdaptiveVerticalScroll(),
                        ) {
                            val genericImportError = stringResource(FeatureWorldToolsR.string.world_ao_import_generic_error)
                            for (item in notecardItems.take(80)) {
                                val folderName = inv.folders[item.parentId]?.name?.takeIf { it.isNotBlank() }
                                SafeListItem(
                                    headlineContent = {
                                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent =
                                    folderName?.let { folder ->
                                        { Text(folder, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    },
                                    modifier = Modifier.themedEnabledState(!importingNotecard),
                                    enabled = !importingNotecard,
                                    role = Role.Button,
                                    onClick = {
                                        scope.launch {
                                            importingNotecard = true
                                            importError = null
                                            try {
                                                val res = host.importZhaoAoNotecard(item)
                                                showNotecardPicker = false
                                                importResult = res
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                importError = e.toUserFacingError(
                                                    context = context,
                                                    fallbackMessage = genericImportError,
                                                    logTag = "WorldAoDrawer",
                                                )
                                            } finally {
                                                importingNotecard = false
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    importResult?.let { result ->
        AoImportResultDialog(
            setName = result.setName,
            importedCount = result.importedCount,
            populatedSlotCount = result.populatedSlotCount,
            missingAnimations = result.missingAnimations,
            onDismiss = { importResult = null },
        )
    }
}

@Composable
fun AoImportResultDialog(
    setName: String,
    importedCount: Int,
    populatedSlotCount: Int,
    missingAnimations: List<String>,
    onDismiss: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_world_ao_import_result_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ao_import_result_dialog"),
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("ao_import_result_done"),
            ) { Text(stringResource(ViewerResourceBridge.stringResByName("world_world_ao_done"))) }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (importedCount > 0) {
                val animCountLabel =
                    pluralStringResource(
                        ViewerResourceBridge.pluralResByName("world_world_ao_animation_count"),
                        importedCount,
                        importedCount,
                    )
                val slotCountLabel =
                    pluralStringResource(
                        ViewerResourceBridge.pluralResByName("world_world_ao_slot_count"),
                        populatedSlotCount,
                        populatedSlotCount,
                    )
                Text(
                    text =
                    stringResource(
                        FeatureWorldToolsR.string.world_world_ao_import_summary,
                        animCountLabel,
                        slotCountLabel,
                        setName,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_world_ao_import_none_matched, setName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.error,
                )
            }
            if (missingAnimations.isNotEmpty()) {
                Text(
                    text =
                    stringResource(
                        FeatureWorldToolsR.string.world_world_ao_import_missing_heading,
                        missingAnimations.size,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Column(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(columnScope = this),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    for (missingName in missingAnimations) {
                        Text(
                            text = "• $missingName",
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_world_ao_import_missing_hint")),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Reusable themed dialog invoked from the Inventory tab to assign an Animation item directly to
 * any slot in the active client-side AO set.
 */
@Composable
fun AddAnimationToAoDialog(
    host: ViewerHost,
    item: InventoryItem,
    onDismiss: () -> Unit,
) {
    val profile by host.aoProfile.collectAsStateWithLifecycle()
    val activeSet = profile.activeSet()
    var chosenSlot by remember { mutableStateOf(AoSlot.STAND) }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_world_ao_add_to_client_side_ao),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("inventory_add_to_ao_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = {
                    host.addAnimationToAo(chosenSlot, item)
                    if (!profile.enabled) host.setAoEnabled(true)
                    onDismiss()
                },
                modifier = Modifier.testTag("add_to_ao_confirm"),
            ) { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_add_to, stringResource(chosenSlot.shortLabelRes()))) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) {
                Text(stringResource(FeatureWorldToolsR.string.world_world_ao_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = "\"${LocaleFormatters.isolateBidi(item.name)}\" ${LocaleFormatters.directionalArrow()} ${LocaleFormatters.isolateBidi(activeSet.name)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_world_ao_choose_which_locomotion_slot_this),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
            ) {
                for (slot in AoSlot.entries) {
                    ThemedChip(
                        selected = chosenSlot == slot,
                        onClick = { chosenSlot = slot },
                        label = { Text(stringResource(slot.shortLabelRes())) },
                        modifier = Modifier.testTag("add_to_ao_slot_${slot.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

@Composable
fun AoNotecardImportStatus(
    importingNotecard: Boolean,
    importError: String?,
) {
    val cs = MaterialTheme.colorScheme
    if (importingNotecard) {
        LinkpointLoadingState(
            layout = LinkpointLoadingLayout.Inline,
            size = 16.dp,
            label = stringResource(FeatureWorldToolsR.string.world_world_ao_importing_notecard),
            labelStyle = MaterialTheme.typography.bodySmall,
            labelColor = cs.primary,
            contentPadding = PaddingValues(),
            modifier = Modifier.testTag("ao_notecard_importing"),
        )
    }
    importError?.let { err ->
        ThemedInlineStatusBanner(
            message = stringResource(FeatureWorldToolsR.string.world_world_ao_import_failed, err),
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("ao_notecard_import_error"),
        )
    }
}

@Composable
private fun resolveExternalAoFallbackLabel(kind: app.linkpoint.core.tools.ExternalAoConflictKind?): String = when (kind) {
    app.linkpoint.core.tools.ExternalAoConflictKind.BODY_ATTACHMENT ->
        stringResource(ViewerResourceBridge.stringResByName("world_ao_body_attachment_fallback"))

    app.linkpoint.core.tools.ExternalAoConflictKind.SERVER_OVERRIDE ->
        stringResource(ViewerResourceBridge.stringResByName("world_ao_server_override_fallback"))

    app.linkpoint.core.tools.ExternalAoConflictKind.HUD, null ->
        stringResource(FeatureWorldToolsR.string.world_ao_hud_fallback)
}

@Composable
private fun resolveAoLiveSubtitle(
    runtime: app.linkpoint.core.tools.AoRuntimeState,
    activeSet: app.linkpoint.core.tools.AoSet,
): String {
    val externalAoFallback = resolveExternalAoFallbackLabel(runtime.externalAoConflictKind)
    val activePlayingName = runtime.playingName
    return when {
        !runtime.enabled -> {
            val animationCount = activeSet.totalAnimationCount()
            pluralStringResource(
                FeatureWorldToolsR.plurals.world_ao_subtitle_off,
                animationCount,
                activeSet.name,
                animationCount,
            )
        }

        runtime.yieldedToHudAo -> {
            val src = runtime.hudAoConflictSourceName?.takeIf { it.isNotBlank() } ?: externalAoFallback
            stringResource(FeatureWorldToolsR.string.world_ao_subtitle_yielded, src)
        }

        runtime.mouselookSuppressed -> stringResource(FeatureWorldToolsR.string.world_ao_subtitle_mouselook_paused)

        runtime.yieldedToFurnitureSit -> resolveFurnitureYieldSubtitle(runtime.furnitureSitSourceName)

        runtime.externalAoConflictDetected && activePlayingName != null -> {
            val src = runtime.hudAoConflictSourceName?.takeIf { it.isNotBlank() } ?: externalAoFallback
            val conflictRes = when (runtime.externalAoConflictKind) {
                app.linkpoint.core.tools.ExternalAoConflictKind.BODY_ATTACHMENT -> FeatureWorldToolsR.string.world_ao_subtitle_body_ao_conflict
                app.linkpoint.core.tools.ExternalAoConflictKind.SERVER_OVERRIDE -> FeatureWorldToolsR.string.world_ao_subtitle_server_ao_conflict
                app.linkpoint.core.tools.ExternalAoConflictKind.HUD, null -> FeatureWorldToolsR.string.world_ao_subtitle_hud_conflict
            }
            stringResource(
                conflictRes,
                stringResource(runtime.detectedSlot.shortLabelRes()),
                activePlayingName,
                src,
            )
        }

        activePlayingName != null -> "${stringResource(runtime.detectedSlot.shortLabelRes())} · $activePlayingName"

        runtime.detectedSlot == AoSlot.SIT && activeSet.sitOverrideMode == AoSitOverrideMode.OFF ->
            stringResource(FeatureWorldToolsR.string.world_ao_subtitle_paused_furniture_sit)

        else -> stringResource(
            FeatureWorldToolsR.string.world_ao_subtitle_no_override,
            stringResource(runtime.detectedSlot.shortLabelRes()),
        )
    }
}

@Composable
private fun resolveFurnitureYieldSubtitle(sourceName: String?): String {
    val src = sourceName?.takeIf { it.isNotBlank() }
    return if (src != null) {
        stringResource(FeatureWorldToolsR.string.world_ao_subtitle_yielded_furniture_named, src)
    } else {
        stringResource(FeatureWorldToolsR.string.world_ao_subtitle_yielded_furniture)
    }
}

@Composable
private fun AoSitOverrideModeSelector(
    selectedMode: AoSitOverrideMode,
    onSelectMode: (AoSitOverrideMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ao_sit_override_selector"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_ao_override_furniture_title),
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
        )
        Text(
            text = stringResource(selectedMode.summaryRes()),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (mode in AoSitOverrideMode.entries) {
                ThemedChip(
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = { Text(stringResource(mode.labelRes())) },
                    modifier = Modifier.testTag("ao_sit_override_mode_${mode.key}"),
                )
            }
        }
    }
}

@Composable
private fun WorldAoSecondaryAccordions(
    profile: AoProfile,
    activeSet: AoSet,
    selectedSlot: AoSlot,
    runtime: AoRuntimeState,
    activePreviewAnimId: UUID?,
    onSelectSet: (String) -> Unit,
    onRenameSet: () -> Unit,
    onDeleteSet: () -> Unit,
    onCreateSet: () -> Unit,
    onImportNotecard: () -> Unit,
    onSelectSitOverrideMode: (AoSitOverrideMode) -> Unit,
    onToggleMouselookStandDisable: (Boolean) -> Unit,
    onToggleYieldToHud: (Boolean) -> Unit,
    onSelectSlot: (AoSlot) -> Unit,
    onAddAnimation: () -> Unit,
    onUpdateSlotConfig: (cycleEnabled: Boolean?, randomize: Boolean?, cycleSeconds: Int?) -> Unit,
    onPlayAnimation: (UUID) -> Unit,
    onTogglePreviewAnimation: (UUID, String) -> Unit,
    onMoveAnimation: (Int, Int) -> Unit,
    onRemoveAnimation: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val hasSetOverride = profile.sets.size > 1 ||
        activeSet.sitOverrideMode != AoSitOverrideMode.SMART ||
        activeSet.mouselookStandDisable ||
        !activeSet.yieldToHudAo

    var setMgmtExpanded by rememberSaveable {
        mutableStateOf(isWorldAoSectionDefaultExpanded(WorldAoSectionIds.AO_SET_MANAGEMENT))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_ao_section_sets),
        expanded = setMgmtExpanded,
        onToggle = { setMgmtExpanded = !setMgmtExpanded },
        modifier = Modifier.testTag("ao_set_management_accordion_header"),
        containerModifier = Modifier.testTag("ao_set_management_accordion"),
        count = profile.sets.size,
        hasActiveOverride = hasSetOverride,
        activeBadgeTestTag = "ao_set_management_accordion_override_badge",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedIconButton(
                onClick = onRenameSet,
                // ui-audio-quiet: opens rename set dialog which emits DRAWER_OPEN
                playInteractionSound = false,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("ao_rename_set_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Edit,
                    contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_rename_set_cd),
                )
            }
            if (profile.sets.size > 1) {
                ThemedIconButton(
                    onClick = onDeleteSet,
                    // ui-audio-quiet: opens delete set confirmation dialog which emits DRAWER_OPEN
                    playInteractionSound = false,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("ao_delete_set_button"),
                ) {
                    Icon(
                        LinkpointIcons.Action.DeleteOutline,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_delete_active_set_cd),
                        tint = cs.error,
                    )
                }
            }
        }
        val aoSetEntries = remember(profile.sets) {
            profile.sets.map { set ->
                SubViewEntry(
                    id = set.id,
                    label = "${set.name} (${set.totalAnimationCount()})",
                )
            }
        }
        ThemedSegmentedSubViewBar(
            entries = aoSetEntries,
            selectedId = activeSet.id,
            onSelect = onSelectSet,
            compact = true,
            hideOnLcars = false,
            testTagProvider = { entry -> "ao_set_chip_${entry.id}" },
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_ao_new_set_chip),
                icon = LinkpointIcons.Action.Add,
                // ui-audio-quiet: opens create set dialog which emits DRAWER_OPEN
                playInteractionSound = false,
                onClick = onCreateSet,
                modifier = Modifier.testTag("ao_new_set_button"),
            )
            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.world_world_ao_import_notecard),
                icon = LinkpointIcons.Inventory.Notecard,
                // ui-audio-quiet: opens notecard picker sheet which emits DRAWER_OPEN
                playInteractionSound = false,
                onClick = onImportNotecard,
                modifier = Modifier.testTag("ao_import_notecard_button"),
            )
        }

        AoSitOverrideModeSelector(
            selectedMode = activeSet.sitOverrideMode,
            onSelectMode = onSelectSitOverrideMode,
        )

        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.world_ao_mouselook_stand_disable_title),
            summary = stringResource(FeatureWorldToolsR.string.world_ao_mouselook_stand_disable_summary),
            checked = activeSet.mouselookStandDisable,
            onCheckedChange = onToggleMouselookStandDisable,
            modifier = Modifier.testTag("ao_mouselook_stand_disable_switch"),
        )

        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.world_ao_yield_hud_title),
            summary = stringResource(FeatureWorldToolsR.string.world_ao_yield_hud_summary),
            checked = activeSet.yieldToHudAo,
            onCheckedChange = onToggleYieldToHud,
            modifier = Modifier.testTag("ao_yield_hud_switch"),
        )
    }

    var slotDetailsExpanded by rememberSaveable {
        mutableStateOf(isWorldAoSectionDefaultExpanded(WorldAoSectionIds.AO_SLOT_DETAILS))
    }
    ThemedAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_ao_section_animation_slots),
        expanded = slotDetailsExpanded,
        onToggle = { slotDetailsExpanded = !slotDetailsExpanded },
        modifier = Modifier.testTag("ao_slot_details_accordion_header"),
        containerModifier = Modifier.testTag("ao_slot_details_accordion"),
        count = activeSet.totalAnimationCount(),
        hasActiveOverride = activeSet.totalAnimationCount() > 0,
        activeBadgeTestTag = "ao_slot_details_accordion_override_badge",
    ) {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (slot in AoSlot.entries) {
                val count = activeSet.animationsFor(slot).size
                val suffix = if (count > 0) " ($count)" else ""
                ThemedChip(
                    selected = selectedSlot == slot,
                    onClick = { onSelectSlot(slot) },
                    label = { Text("${stringResource(slot.shortLabelRes())}$suffix") },
                    modifier = Modifier.testTag("ao_slot_${slot.name.lowercase()}"),
                )
            }
        }

        AoSelectedSlotPane(
            activeSet = activeSet,
            selectedSlot = selectedSlot,
            runtime = runtime,
            activePreviewAnimId = activePreviewAnimId,
            onAddAnimation = onAddAnimation,
            onUpdateSlotConfig = onUpdateSlotConfig,
            onPlayAnimation = onPlayAnimation,
            onTogglePreviewAnimation = onTogglePreviewAnimation,
            onMoveAnimation = onMoveAnimation,
            onRemoveAnimation = onRemoveAnimation,
        )
    }
}

@Composable
internal fun AoTransportBar(
    enabled: Boolean,
    activeSet: AoSet,
    runtime: AoRuntimeState,
    onStep: (AoStepDirection) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val activeSlot = runtime.detectedSlot
    val canStep = enabled && activeSet.animationsFor(activeSlot).size > 1
    val transportLabel = when {
        !enabled -> stringResource(FeatureWorldToolsR.string.world_ao_transport_off)

        runtime.mouselookSuppressed -> stringResource(FeatureWorldToolsR.string.world_ao_subtitle_mouselook_paused)

        runtime.yieldedToFurnitureSit -> resolveFurnitureYieldSubtitle(runtime.furnitureSitSourceName)

        runtime.playingName != null ->
            stringResource(
                FeatureWorldToolsR.string.world_ao_now_playing_format,
                stringResource(activeSlot.shortLabelRes()),
                runtime.playingName.orEmpty(),
            )

        else -> stringResource(FeatureWorldToolsR.string.world_ao_transport_idle_format, activeSet.name)
    }

    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("ao_transport_bar"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Media.AudioEqualizer,
                contentDescription = null,
                tint = if (enabled && runtime.playingAssetId != null) contentCs.primary else contentCs.onSurfaceVariant,
            )
            Text(
                text = transportLabel,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ThemedIconButton(
                onClick = { onStep(AoStepDirection.PREVIOUS) },
                enabled = canStep,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("ao_prev_anim_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.SkipPrevious,
                    contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_prev_anim_cd),
                )
            }
            ThemedIconButton(
                onClick = { onStep(AoStepDirection.NEXT) },
                enabled = canStep,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("ao_next_anim_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Media.SkipNext,
                    contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_next_anim_cd),
                )
            }
        }
    }
}

@Composable
private fun AoSelectedSlotPane(
    activeSet: AoSet,
    selectedSlot: AoSlot,
    runtime: AoRuntimeState,
    activePreviewAnimId: UUID?,
    onAddAnimation: () -> Unit,
    onUpdateSlotConfig: (cycleEnabled: Boolean?, randomize: Boolean?, cycleSeconds: Int?) -> Unit,
    onPlayAnimation: (UUID) -> Unit,
    onTogglePreviewAnimation: (assetId: UUID, name: String) -> Unit,
    onMoveAnimation: (fromIndex: Int, toIndex: Int) -> Unit,
    onRemoveAnimation: (UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val slotAnims = activeSet.animationsFor(selectedSlot)
    val slotConfig = activeSet.slotConfigFor(selectedSlot)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Declutter slice 11 (#2444): the slot title yields width to the
        // add-animation chip instead of pushing it off narrow drawers;
        // long localized slot labels ellipsize. Device-width proof pending.
        Text(
            text = "${stringResource(selectedSlot.labelRes())} (${slotAnims.size})",
            style = MaterialTheme.typography.titleSmall,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_ao_add_animation_chip),
            icon = LinkpointIcons.Action.Add,
            // ui-audio-quiet: opens animation picker sheet which emits DRAWER_OPEN
            playInteractionSound = false,
            onClick = onAddAnimation,
            modifier = Modifier.testTag("ao_add_animation_button"),
        )
    }

    ThemedFlowActionRow(horizontalSpacing = 6.dp) {
        ThemedChip(
            selected = slotConfig.cycleEnabled,
            onClick = { onUpdateSlotConfig(!slotConfig.cycleEnabled, null, null) },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_ao_cycle_chip)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("ao_slot_cycle_toggle"),
        )
        ThemedChip(
            selected = slotConfig.randomize,
            onClick = { onUpdateSlotConfig(null, !slotConfig.randomize, null) },
            label = { Text(stringResource(FeatureWorldToolsR.string.world_ao_shuffle_chip)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("ao_slot_shuffle_toggle"),
        )
    }

    if (slotConfig.cycleEnabled) {
        ThemedLabeledSlider(
            label = stringResource(FeatureWorldToolsR.string.world_ao_cycle_interval_label),
            value = slotConfig.cycleSeconds.coerceIn(AoSlotConfig.MIN_CYCLE_SECONDS, 180).toFloat(),
            valueRange = AoSlotConfig.MIN_CYCLE_SECONDS.toFloat()..180f,
            steps = (180 - AoSlotConfig.MIN_CYCLE_SECONDS) / 5 - 1,
            onValueChange = { onUpdateSlotConfig(null, null, it.toInt()) },
            unit = SliderValueUnit.INTEGER,
            valueFormatter = { "${it.toInt()}s" },
            modifier = Modifier.testTag("ao_slot_cycle_slider"),
        )
    }

    if (slotAnims.isEmpty()) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_world_ao_no_animation_assigned_yet_tap,
                stringResource(selectedSlot.labelRes()).lowercase(),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.microSpacing),
        )
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val playingColors = cs.opaqueContainerColors(ContainerTone.PRIMARY)
            val isFlatAccordionBody = usesFlatThemedAccordionBody(LocalLinkpointLook.current)
            slotAnims.forEachIndexed { index, anim ->
                val isPlaying = runtime.playingAssetId == anim.assetId
                val isPreviewing = activePreviewAnimId == anim.assetId
                val look = LocalLinkpointLook.current
                val rowInteractionSource = remember(anim.assetId) { MutableInteractionSource() }
                val rowBevelRaised = rememberBevelRaised(
                    look = look,
                    interactionSource = rowInteractionSource,
                    selectedOrActive = isPlaying,
                )
                ThemedAccordionBodyContainer(
                    shape = look.tileShape,
                    containerColor = if (isPlaying) playingColors.container else cs.surfaceContainerLow,
                    contentColor = if (isPlaying) playingColors.content else cs.onSurface,
                    borderColor = when {
                        isPlaying -> cs.primary
                        isPreviewing -> cs.tertiary
                        else -> null
                    },
                    bevelRaised = rowBevelRaised,
                    boxedContentPadding = PaddingValues(2.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ao_anim_row_${anim.assetId}"),
                ) { contentPadding ->
                    val contentCs = MaterialTheme.colorScheme
                    val playingContentColor = if (isFlatAccordionBody) contentCs.primary else playingColors.content
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(contentPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedAudioClickable(
                                    drawBorder = false,
                                    role = Role.Button,
                                    interactionSource = rowInteractionSource,
                                    onClickLabel = stringResource(FeatureWorldToolsR.string.world_ao_play_anim_cd, anim.name),
                                ) { onPlayAnimation(anim.assetId) }
                                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                                .testTag("ao_play_anim_${anim.assetId}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Icon(
                                imageVector = if (isPlaying) LinkpointIcons.Media.PlayCircle else LinkpointIcons.Media.Play,
                                contentDescription = null,
                                tint = if (isPlaying) playingContentColor else contentCs.onSurfaceVariant,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = anim.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isPlaying) {
                                    Text(
                                        text = stringResource(FeatureWorldToolsR.string.world_world_ao_playing_now),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = playingContentColor,
                                    )
                                } else if (isPreviewing) {
                                    Text(
                                        text = stringResource(FeatureWorldToolsR.string.world_ao_dance_status_previewing),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.tertiary,
                                    )
                                }
                            }
                        }
                        ThemedFlowActionRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                            verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                        ) {
                            ThemedIconButton(
                                onClick = { onTogglePreviewAnimation(anim.assetId, anim.name) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("ao_preview_anim_${anim.assetId}"),
                            ) {
                                Icon(
                                    imageVector = if (isPreviewing) {
                                        LinkpointIcons.Action.VisibilityOff
                                    } else {
                                        LinkpointIcons.Action.VisibilityOn
                                    },
                                    contentDescription = if (isPreviewing) {
                                        stringResource(FeatureWorldToolsR.string.world_ao_stop_preview_anim_cd, anim.name)
                                    } else {
                                        stringResource(FeatureWorldToolsR.string.world_ao_preview_anim_cd, anim.name)
                                    },
                                    tint = if (isPreviewing) contentCs.primary else contentCs.onSurfaceVariant,
                                )
                            }
                            if (slotAnims.size > 1) {
                                ThemedIconButton(
                                    onClick = { onMoveAnimation(index, index - 1) },
                                    enabled = index > 0,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("ao_move_up_anim_${anim.assetId}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronUp,
                                        contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_move_up_cd, anim.name),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onMoveAnimation(index, index + 1) },
                                    enabled = index < slotAnims.lastIndex,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("ao_move_down_anim_${anim.assetId}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronDown,
                                        contentDescription = stringResource(FeatureWorldToolsR.string.world_ao_move_down_cd, anim.name),
                                    )
                                }
                            }
                            ThemedIconButton(
                                onClick = { onRemoveAnimation(anim.assetId) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("ao_remove_anim_${anim.assetId}"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(
                                        FeatureWorldToolsR.string.world_ao_remove_from_slot_cd,
                                        anim.name,
                                        stringResource(selectedSlot.labelRes()),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AoRenameSetDialog(
    name: String,
    onNameChange: (String) -> Unit,
    worldInput: WorldInputController,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_ao_rename_set_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onSave,
                enabled = name.trim().isNotEmpty(),
                modifier = Modifier.testTag("ao_rename_set_confirm"),
            ) { Text(stringResource(FeatureWorldToolsR.string.world_ao_rename_set_save)) }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_cancel)) }
        },
    ) {
        ThemedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_set_name)) },
            placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_world_ao_e_g_formal_club_casual)) },
            singleLine = true,
            modifier =
            Modifier
                .fillMaxWidth()
                .worldTextInputFocus(worldInput)
                .testTag("ao_rename_set_name_input"),
        )
    }
}
