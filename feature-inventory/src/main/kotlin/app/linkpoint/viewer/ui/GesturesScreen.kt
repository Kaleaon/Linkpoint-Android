package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureAuthoringError
import app.linkpoint.core.tools.GestureAuthoringFailure
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Theme-matched Gestures Manager: master gestures enable switch, off-main-thread inline search,
 * filter & sort chips (All / Active only, A–Z / Active first), long-press multi-select with
 * contextual bulk Activate/Deactivate bar, 1-tap Play/Edit, and New Gesture creation.
 */
@Composable
fun GesturesScreen(host: ViewerHost) {
    GesturesScreenInternal(host = host)
}

@Composable
fun GesturesScreenInternal(
    host: ViewerHost,
    playActiveAction: (ActiveGesture) -> Unit = { host.session.playGesture(it) },
    playInventoryAction: (InventoryItem) -> Unit = { host.session.playGestureItem(it) },
    activateSingleAction: (InventoryItem) -> Unit = { host.session.activateGesture(it) },
    deactivateSingleAction: (UUID) -> Unit = { host.session.deactivateGesture(it) },
    activateBatchAction: (List<InventoryItem>) -> Unit = { val _ = host.session.activateGesturesBatch(it) },
    deactivateBatchAction: (Set<UUID>) -> Unit = { host.session.deactivateGesturesBatch(it) },
) {
    val context = LocalContext.current
    val rlvaInventoryLocked = rememberRlvaInventoryLocked(host)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GESTURES] ?: "list"
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val gesturesEnabled by host.gesturesEnabled.collectAsStateWithLifecycle()
    val targetGestureFolderId = remember(inv) { GestureEditorLogic.resolveTargetGestureFolderId(inv) }

    var displayedSubView by remember { mutableStateOf(activeSubView) }
    var creatingGestureFolderId by remember { mutableStateOf<UUID?>(null) }
    var editingGestureTarget by remember { mutableStateOf<GestureEditorTarget?>(null) }
    var editorHasUnsavedEdits by remember { mutableStateOf(false) }
    var editorSaving by remember { mutableStateOf(false) }
    var externalEditorDismissNonce by remember { mutableIntStateOf(0) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val closeInlineEditorToList: () -> Unit = {
        creatingGestureFolderId = null
        editingGestureTarget = null
        editorHasUnsavedEdits = false
        editorSaving = false
        displayedSubView = "list"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "list")
    }

    LaunchedEffect(activeSubView) {
        if (activeSubView == "editor") {
            displayedSubView = "editor"
        } else if (displayedSubView == "editor") {
            if (editorHasUnsavedEdits || editorSaving) {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
                if (!editorSaving) {
                    externalEditorDismissNonce++
                }
            } else {
                creatingGestureFolderId = null
                editingGestureTarget = null
                displayedSubView = "list"
            }
        } else {
            displayedSubView = "list"
        }
    }

    LaunchedEffect(rlvaInventoryLocked) {
        if (rlvaInventoryLocked) {
            closeInlineEditorToList()
        }
    }

    val canReportMainShellWidthPolicy = !LocalEmbeddedInFloater.current && !LocalInSplitCockpitPane.current
    val isExpandedViewport = isGesturesTwoColumnEligible(rememberWindowWidthDp())
    val reportedWidthPolicy = when {
        rlvaInventoryLocked -> SubViewBarWidthPolicy.READING
        displayedSubView == "editor" -> SubViewBarWidthPolicy.READING
        isExpandedViewport -> SubViewBarWidthPolicy.WIDE_GRID
        else -> SubViewBarWidthPolicy.READING
    }
    if (canReportMainShellWidthPolicy) {
        DisposableEffect(host, reportedWidthPolicy) {
            host.subViews.setActiveWidthPolicy(
                ScreenSubViewRegistry.SCREEN_GESTURES,
                reportedWidthPolicy,
            )
            onDispose {
                host.subViews.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_GESTURES)
            }
        }
    }

    // Fetch the Gestures system folder (typeDefault == 21) automatically when opened.
    LaunchedEffect(inv.folders.size, rlvaInventoryLocked) {
        if (rlvaInventoryLocked) return@LaunchedEffect
        val gestureFolder = inv.personalSystemFolderId(21)
        if (gestureFolder != null && gestureFolder !in inv.loaded) {
            try {
                host.session.fetchInventoryFolder(gestureFolder)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort folder load; existing gestures remain usable.
            }
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var inventoryGestures by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedGestures by remember { mutableStateOf(false) }
    LaunchedEffect(
        inv.items,
        inv.folders,
        inv.libraryRootId,
        inv.libraryOwnerId,
        activeLocaleTags,
        defaultLocale,
        rlvaInventoryLocked,
    ) {
        if (rlvaInventoryLocked) {
            inventoryGestures = emptyList()
            hasLoadedGestures = false
            return@LaunchedEffect
        }
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = false,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = hasLoadedGestures,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        inventoryGestures = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            state = inv,
            assetType = InventoryActionLogic.ASSET_GESTURE,
            excludeTrash = true,
            excludeLibrary = true,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
        hasLoadedGestures = true
    }

    if (rlvaInventoryLocked) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(ViewerResourceBridge.stringResByName("world_gestures_title", "Gestures")),
            message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
            onEmergencyClear = { host.session.clearRlvaRestrictions() },
            onDisableRlva = { host.setRlvaEnabled(false) },
            modifier = Modifier.testTag("gestures_rlva_locked"),
        )
        return
    }

    if (displayedSubView == "editor") {
        val currentEditTarget = editingGestureTarget
        val currentCreateFolderId = creatingGestureFolderId ?: targetGestureFolderId
        when {
            currentEditTarget != null -> {
                GestureEditorLoaderDialog(
                    host = host,
                    target = currentEditTarget,
                    onDismiss = closeInlineEditorToList,
                    inlineInToolPanel = true,
                    onUnsavedEditsChanged = { editorHasUnsavedEdits = it },
                    onSavingChanged = { editorSaving = it },
                    externalDismissRequestNonce = externalEditorDismissNonce,
                )
            }

            currentCreateFolderId != null -> {
                GestureEditorDialog(
                    host = host,
                    mode = GestureEditMode.Create(folderId = currentCreateFolderId),
                    onSaved = closeInlineEditorToList,
                    onDismiss = closeInlineEditorToList,
                    inlineInToolPanel = true,
                    onUnsavedEditsChanged = { editorHasUnsavedEdits = it },
                    onSavingChanged = { editorSaving = it },
                    externalDismissRequestNonce = externalEditorDismissNonce,
                )
            }

            else -> {
                GesturesEditorUnavailablePanel(onBackToList = closeInlineEditorToList)
            }
        }
        return
    }

    GesturesScreenContent(
        activeGestures = activeGestures,
        inventoryGestures = inventoryGestures,
        isCrawling = crawlProgress.isCrawling,
        gesturesEnabled = gesturesEnabled,
        canCreateGesture = targetGestureFolderId != null,
        actionError = actionError,
        onDismissActionError = { actionError = null },
        onSetGesturesEnabled = { host.setGesturesEnabled(it) },
        onNewGesture = {
            targetGestureFolderId?.let { folderId ->
                editingGestureTarget = null
                creatingGestureFolderId = folderId
                displayedSubView = "editor"
                host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
            }
        },
        onPlayActive = { gesture ->
            runCatching { playActiveAction(gesture) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onPlayInventory = { item ->
            runCatching { playInventoryAction(item) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onEditActive = { gesture, displayName ->
            val cached = inv.findItem(gesture.itemId)
            creatingGestureFolderId = null
            editingGestureTarget = if (cached != null) {
                GestureEditorTarget.Item(cached)
            } else {
                GestureEditorTarget.ActiveItem(
                    itemId = gesture.itemId,
                    displayName = displayName,
                    assetId = gesture.assetId,
                )
            }
            displayedSubView = "editor"
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
        },
        onEditInventory = { item ->
            creatingGestureFolderId = null
            editingGestureTarget = GestureEditorTarget.Item(item)
            displayedSubView = "editor"
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
        },
        onActivateSingle = { item ->
            runCatching { activateSingleAction(item) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onDeactivateSingle = { itemId ->
            runCatching { deactivateSingleAction(itemId) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onActivateBatch = { selectedIds ->
            val itemsToActivate = GesturesManagerLogic.resolveItemsForBatchActivation(
                selectedIds = selectedIds,
                inventoryGestures = inventoryGestures,
                fallbackLookup = { id -> inv.findItem(id) },
            )
            if (itemsToActivate.isNotEmpty()) {
                runCatching {
                    activateBatchAction(itemsToActivate)
                }.onFailure { actionError = it.toUserFacingError(context) }
            }
        },
        onDeactivateBatch = { selectedIds ->
            if (selectedIds.isNotEmpty()) {
                runCatching { deactivateBatchAction(selectedIds) }
                    .onFailure { actionError = it.toUserFacingError(context) }
            }
        },
    )
}

private val GESTURES_TWO_COLUMN_MIN_WIDTH = 600.dp
private const val GESTURES_TWO_COLUMN_MAX_FONT_SCALE = 1.5f

@Composable
private fun isGesturesTwoColumnEligible(availableWidth: Dp): Boolean {
    val ambientLayout = LocalWindowLayoutClass.current
    val isCompactHeight = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.isCompactHeight
    } else {
        currentLinkpointWindowClass().isCompactHeight
    }
    return availableWidth >= GESTURES_TWO_COLUMN_MIN_WIDTH &&
        !isCompactHeight &&
        currentEffectiveFontScale() < GESTURES_TWO_COLUMN_MAX_FONT_SCALE
}

@Composable
private fun GesturesEditorUnavailablePanel(
    onBackToList: () -> Unit,
) {
    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        widthPolicy = PanelContentWidthPolicy.READING,
    ) {
        ThemedToolPanel(
            title = stringResource(FeatureInventoryR.string.world_gesture_editor_new_gesture),
            widthPolicy = PanelContentWidthPolicy.READING,
            modifier = Modifier
                .fillMaxSize()
                .testTag("gesture_editor_unavailable_panel"),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureInventoryR.string.world_gestures_create_unavailable_banner),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("gestures_editor_unavailable_banner"),
                )
                ThemedButton(
                    onClick = onBackToList,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gestures_editor_back_to_list"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_info_close", "Close")))
                }
            }
        }
    }
}

@Composable
fun GesturesScreenContent(
    activeGestures: List<ActiveGesture>,
    inventoryGestures: List<InventoryItem>,
    isCrawling: Boolean = false,
    gesturesEnabled: Boolean = true,
    canCreateGesture: Boolean = true,
    actionError: String? = null,
    onDismissActionError: () -> Unit = {},
    onSetGesturesEnabled: (Boolean) -> Unit = {},
    onNewGesture: () -> Unit = {},
    onPlayActive: (ActiveGesture) -> Unit = {},
    onPlayInventory: (InventoryItem) -> Unit = {},
    onEditActive: (ActiveGesture, String) -> Unit = { _, _ -> },
    onEditInventory: (InventoryItem) -> Unit = {},
    onActivateSingle: (InventoryItem) -> Unit = {},
    onDeactivateSingle: (UUID) -> Unit = {},
    onActivateBatch: (Set<UUID>) -> Unit = {},
    onDeactivateBatch: (Set<UUID>) -> Unit = {},
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val activeIds = remember(activeGestures) { activeGestures.map { it.itemId }.toSet() }
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf(GestureFilterMode.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(GestureSortOrder.A_TO_Z) }
    var selectionMode by remember { mutableStateOf(false) }
    val selectedIdsState = remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var selectedIds by selectedIdsState

    var lastFilterQuery by remember { mutableStateOf("") }
    var hasFilteredOnce by remember { mutableStateOf(false) }
    var filtered by remember {
        mutableStateOf(
            FilteredGesturesResult(
                activeGestures = activeGestures,
                inventoryGestures = inventoryGestures,
            ),
        )
    }

    LaunchedEffect(
        activeGestures,
        inventoryGestures,
        activeIds,
        searchQuery,
        filterMode,
        sortOrder,
        activeLocaleTags,
        defaultLocale,
    ) {
        val queryChanged = searchQuery != lastFilterQuery
        lastFilterQuery = searchQuery
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = isCrawling,
            hasPreviousResult = hasFilteredOnce,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        filtered = GesturesManagerLogic.filterAndSortOffMainThread(
            activeGestures = activeGestures,
            inventoryGestures = inventoryGestures,
            activeIds = activeIds,
            query = searchQuery,
            filterMode = filterMode,
            sortOrder = sortOrder,
            locale = defaultLocale,
            dispatcher = filterDispatcher,
        )
        hasFilteredOnce = true
    }

    val visibleIds = remember(filtered) { filtered.visibleIds }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

    // Read/write through the state holder so row lambdas captured by
    // LazyColumn items never act on a stale selectedIds snapshot.
    val toggleItemSelection: (UUID) -> Unit = { id ->
        val current = selectedIdsState.value
        selectedIdsState.value = if (id in current) current - id else current + id
    }
    val enterSelectionWith: (UUID) -> Unit = { id ->
        selectionMode = true
        selectedIdsState.value = selectedIdsState.value + id
    }
    val exitSelection: () -> Unit = {
        selectionMode = false
        selectedIds = emptySet()
    }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val headerExtraBottomSpace = (densityTokens.compactSpacing - look.compactCardStackSpacing).coerceAtLeast(0.dp)
    val isExpandedViewport = isGesturesTwoColumnEligible(rememberWindowWidthDp())
    val containerWidthPolicy = if (isExpandedViewport) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }

    ResponsiveScreenContainer(
        modifier = Modifier.fillMaxSize(),
        widthPolicy = containerWidthPolicy,
    ) {
        ThemedToolPanel(
            title = stringResource(ViewerResourceBridge.stringResByName("world_gestures_title", "Gestures")),
            subtitle = pluralStringResource(FeatureInventoryR.plurals.world_gestures_subtitle, activeGestures.size, activeGestures.size),
            widthPolicy = containerWidthPolicy,
            modifier = Modifier.fillMaxSize().testTag("gestures_screen"),
        ) {
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            Column(modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize()) {
                BoxWithConstraints(
                    modifier = Modifier
                        .then(if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                        .fillMaxWidth(),
                ) {
                    val isTwoColumn = isGesturesTwoColumnEligible(maxWidth)
                    val columnCount = if (isTwoColumn) 2 else 1
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columnCount),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("gestures_list"),
                        contentPadding = PaddingValues().withShellOverlayBottom(),
                        horizontalArrangement = if (isTwoColumn) Arrangement.spacedBy(densityTokens.compactSpacing) else Arrangement.Start,
                        verticalArrangement = Arrangement.spacedBy(if (isTwoColumn) densityTokens.compactSpacing else look.compactCardStackSpacing),
                    ) {
                        item(key = "gestures_controls", span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = headerExtraBottomSpace),
                                verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                            ) {
                                GesturesControlBar(
                                    gesturesEnabled = gesturesEnabled,
                                    selectionMode = selectionMode,
                                    canCreateGesture = canCreateGesture,
                                    onSetGesturesEnabled = onSetGesturesEnabled,
                                    onToggleSelectionMode = {
                                        if (selectionMode) exitSelection() else selectionMode = true
                                    },
                                    onNewGesture = onNewGesture,
                                )

                                actionError?.let { err ->
                                    LinkpointInlineStatusBanner(
                                        feedback = AsyncActionFeedback.Error(err),
                                        onDismiss = onDismissActionError,
                                        testTag = "gestures_action_error_banner",
                                    )
                                }

                                // Mirror c1171 / iOS s2096: create-capability
                                // warning. Android cause is the target
                                // gestures folder being unavailable, which
                                // previously only disabled New silently.
                                // Warning tone with assertive override
                                // (warning defaults polite), explicit
                                // bodySmall (footnote analog), no action.
                                if (!canCreateGesture) {
                                    ThemedInlineStatusBanner(
                                        message = stringResource(FeatureInventoryR.string.world_gestures_create_unavailable_banner),
                                        tone = StatusBadgeTone.WARNING,
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        liveRegionMode = LiveRegionMode.Assertive,
                                        modifier = Modifier.testTag("gestures_create_capability_banner"),
                                    )
                                }

                                if (!gesturesEnabled) {
                                    ThemedInlineStatusBanner(
                                        message = stringResource(ViewerResourceBridge.stringResByName("world_gestures_disabled_banner", "Gestures are muted. Chat triggers and playback are paused while your active gestures stay saved.")),
                                        tone = StatusBadgeTone.NEUTRAL,
                                        icon = null,
                                        modifier = Modifier.testTag("gestures_disabled_banner"),
                                        bottomAction = {
                                            ThemedButton(
                                                onClick = { onSetGesturesEnabled(true) },
                                                variant = ThemedButtonVariant.PRIMARY,
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("gestures_enable_banner_button"),
                                            ) {
                                                Text(stringResource(FeatureInventoryR.string.world_gestures_enable_action))
                                            }
                                        },
                                    )
                                }

                                GesturesSearchAndFilterBar(
                                    searchQuery = searchQuery,
                                    onSearchQueryChange = { searchQuery = it },
                                    filterMode = filterMode,
                                    onFilterModeChange = { filterMode = it },
                                    sortOrder = sortOrder,
                                    onSortOrderChange = { sortOrder = it },
                                )
                            }
                        }

                        item(key = "sec_active", span = { GridItemSpan(maxLineSpan) }) {
                            ThemedSectionTitle(
                                title = stringResource(ViewerResourceBridge.stringResByName("world_gestures_active_section", "Active Gestures (%1\$d)"), filtered.activeGestures.size),
                                modifier = Modifier.padding(bottom = headerExtraBottomSpace),
                            )
                        }
                        if (filtered.activeGestures.isEmpty()) {
                            item(key = "empty_active", span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    text = if (searchQuery.isNotBlank()) {
                                        stringResource(FeatureInventoryR.string.world_gestures_no_search_matches, searchQuery.trim())
                                    } else {
                                        stringResource(FeatureInventoryR.string.world_gestures_no_active_gestures_yet_activate)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            items(filtered.activeGestures, key = { "active_${it.itemId}" }) { g ->
                                ActiveGestureRow(
                                    gesture = g,
                                    gesturesEnabled = gesturesEnabled,
                                    selectionMode = selectionMode,
                                    isSelected = g.itemId in selectedIds,
                                    onToggleSelection = { toggleItemSelection(g.itemId) },
                                    onLongPressSelect = { enterSelectionWith(g.itemId) },
                                    onPlay = { onPlayActive(g) },
                                    onEdit = { displayName -> onEditActive(g, displayName) },
                                    onDeactivate = { onDeactivateSingle(g.itemId) },
                                )
                            }
                        }

                        if (filterMode == GestureFilterMode.ALL) {
                            item(key = "sec_inv", span = { GridItemSpan(maxLineSpan) }) {
                                Column {
                                    Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                                    ThemedSectionTitle(
                                        title = stringResource(FeatureInventoryR.string.world_gestures_inventory_section, filtered.inventoryGestures.size),
                                        modifier = Modifier.padding(bottom = headerExtraBottomSpace),
                                    )
                                }
                            }
                            if (filtered.inventoryGestures.isEmpty()) {
                                item(key = "empty_inv", span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        text = if (searchQuery.isNotBlank()) {
                                            stringResource(FeatureInventoryR.string.world_gestures_no_search_matches, searchQuery.trim())
                                        } else {
                                            stringResource(FeatureInventoryR.string.world_gestures_open_your_gestures_folder_in)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                items(filtered.inventoryGestures, key = { "inv_${it.id}" }) { item ->
                                    InventoryGestureRow(
                                        item = item,
                                        isActive = item.id in activeIds,
                                        gesturesEnabled = gesturesEnabled,
                                        selectionMode = selectionMode,
                                        isSelected = item.id in selectedIds,
                                        onToggleSelection = { toggleItemSelection(item.id) },
                                        onLongPressSelect = { enterSelectionWith(item.id) },
                                        onPlay = { onPlayInventory(item) },
                                        onEdit = { onEditInventory(item) },
                                        onActivate = { onActivateSingle(item) },
                                        onDeactivate = { onDeactivateSingle(item.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                val motion = rememberEffectiveLinkpointMotion()
                AnimatedVisibility(
                    visible = selectionMode,
                    enter = motion.expandEnterTransition(),
                    exit = motion.shrinkExitTransition(),
                ) {
                    GesturesBulkActionBar(
                        selectedCount = selectedIds.size,
                        hasVisibleItems = visibleIds.isNotEmpty(),
                        allVisibleSelected = allVisibleSelected,
                        onToggleSelectAll = {
                            selectedIds = GesturesManagerLogic.toggleSelectAllVisible(
                                selectedIds = selectedIds,
                                visibleIds = visibleIds,
                            )
                        },
                        onActivate = {
                            val batch = selectedIds
                            onActivateBatch(batch)
                            exitSelection()
                        },
                        onDeactivate = {
                            val batch = selectedIds
                            onDeactivateBatch(batch)
                            exitSelection()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GesturesControlBar(
    gesturesEnabled: Boolean,
    selectionMode: Boolean,
    canCreateGesture: Boolean,
    onSetGesturesEnabled: (Boolean) -> Unit,
    onToggleSelectionMode: () -> Unit,
    onNewGesture: () -> Unit,
) {
    val enabledLabel = stringResource(FeatureInventoryR.string.world_gestures_enabled_label)
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gestures_control_bar"),
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) {
            Text(
                text = enabledLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedSwitch(
                checked = gesturesEnabled,
                onCheckedChange = onSetGesturesEnabled,
                modifier = Modifier
                    .semantics { contentDescription = enabledLabel }
                    .testTag("gestures_master_switch"),
            )
        }
        ThemedButton(
            onClick = onToggleSelectionMode,
            variant = if (selectionMode) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
            selected = selectionMode,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("gestures_select_toggle_button"),
        ) {
            Text(
                if (selectionMode) {
                    stringResource(ViewerResourceBridge.stringResByName("world_gestures_done_selecting", "Done"))
                } else {
                    stringResource(FeatureInventoryR.string.world_gestures_select_action)
                },
            )
        }
        ThemedButton(
            enabled = canCreateGesture,
            onClick = onNewGesture,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("gestures_new_button"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
            Text(stringResource(FeatureInventoryR.string.world_gesture_editor_new_gesture))
        }
    }
}

@Composable
private fun GesturesSearchAndFilterBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    filterMode: GestureFilterMode,
    onFilterModeChange: (GestureFilterMode) -> Unit,
    sortOrder: GestureSortOrder,
    onSortOrderChange: (GestureSortOrder) -> Unit,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }

    ThemedSearchTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        accessibilityLabel = stringResource(FeatureInventoryR.string.world_gestures_search_placeholder),
        placeholder = { Text(stringResource(FeatureInventoryR.string.world_gestures_search_placeholder)) },
        leadingIcon = {
            Icon(
                LinkpointIcons.Action.Search,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = if (searchQuery.isNotEmpty()) {
            {
                ThemedIconButton(
                    onClick = { onSearchQueryChange("") },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("gestures_search_clear"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.world_gestures_clear_search_cd),
                    )
                }
            }
        } else {
            null
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gestures_search_input"),
    )

    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = 8.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = filterMode == GestureFilterMode.ALL,
            onClick = { onFilterModeChange(GestureFilterMode.ALL) },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_filter_all", "All"))) },
            modifier = Modifier.testTag("gestures_filter_all"),
        )
        ThemedChip(
            selected = filterMode == GestureFilterMode.ACTIVE_ONLY,
            onClick = { onFilterModeChange(GestureFilterMode.ACTIVE_ONLY) },
            leadingIcon = if (filterMode == GestureFilterMode.ACTIVE_ONLY) {
                {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                null
            },
            label = { Text(stringResource(FeatureInventoryR.string.world_gestures_filter_active_only)) },
            modifier = Modifier.testTag("gestures_filter_active_only"),
        )
        Box {
            val sortLabel = when (sortOrder) {
                GestureSortOrder.A_TO_Z -> stringResource(FeatureInventoryR.string.world_gestures_sort_az)
                GestureSortOrder.ACTIVE_FIRST -> stringResource(FeatureInventoryR.string.world_gestures_sort_active_first)
            }
            ThemedChip(
                onClick = { sortMenuExpanded = true },
                label = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.world_gestures_sort_chip, sortLabel))
                        Icon(
                            LinkpointIcons.Nav.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                },
                modifier = Modifier.testTag("gestures_sort_chip"),
            )
            ThemedDropdownMenu(
                expanded = sortMenuExpanded,
                onDismissRequest = { sortMenuExpanded = false },
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureInventoryR.string.world_gestures_sort_az)) },
                    selected = sortOrder == GestureSortOrder.A_TO_Z,
                    onClick = {
                        onSortOrderChange(GestureSortOrder.A_TO_Z)
                        sortMenuExpanded = false
                    },
                    modifier = Modifier.testTag("gestures_sort_az"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureInventoryR.string.world_gestures_sort_active_first)) },
                    selected = sortOrder == GestureSortOrder.ACTIVE_FIRST,
                    onClick = {
                        onSortOrderChange(GestureSortOrder.ACTIVE_FIRST)
                        sortMenuExpanded = false
                    },
                    modifier = Modifier.testTag("gestures_sort_active_first"),
                )
            }
        }
    }
}

@Composable
private fun ActiveGestureRow(
    gesture: ActiveGesture,
    gesturesEnabled: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelection: () -> Unit,
    onLongPressSelect: () -> Unit,
    onPlay: () -> Unit,
    onEdit: (String) -> Unit,
    onDeactivate: () -> Unit,
) {
    val fallbackGestureName = stringResource(
        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
        gesture.itemId.toString().take(8),
    )
    val gestureName = gesture.name.ifBlank { gesture.trigger.ifBlank { fallbackGestureName } }
    val triggerLabel = if (gesture.trigger.isNotBlank()) {
        stringResource(FeatureInventoryR.string.world_gestures_trigger_prefix, gesture.trigger)
    } else {
        ""
    }
    val stepsOrLoadingLabel = if (gesture.loaded) {
        pluralStringResource(FeatureInventoryR.plurals.world_gestures_steps_count, gesture.steps.size, gesture.steps.size)
    } else {
        stringResource(FeatureInventoryR.string.world_gestures_loading_asset)
    }
    val selectItemCd = stringResource(ViewerResourceBridge.stringResByName("world_gestures_select_item_cd", "Select %1\$s"), gestureName)
    val playItemCd = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), gestureName)
    val hotkeyLabel = GestureEngine.formatHotkeyLabel(gesture.key, gesture.mask)
    val hotkeyBadgeCd = hotkeyLabel?.let { stringResource(FeatureInventoryR.string.world_gestures_hotkey_badge_cd, it) }

    ThemedCard(
        containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gesture_active_card_${gesture.itemId}"),
    ) {
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        AdaptiveContentActionRow(
            horizontalSpacing = listSpacing,
            content = {
                if (selectionMode) {
                    ThemedCheckbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelection() },
                        modifier = Modifier
                            .semantics { contentDescription = selectItemCd }
                            .testTag("gesture_select_checkbox_${gesture.itemId}"),
                    )
                    Spacer(Modifier.width(listSpacing))
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { selected = isSelected }
                        .themedAudioCombinedClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = if (selectionMode) selectItemCd else playItemCd,
                            onLongClickLabel = if (selectionMode) null else selectItemCd,
                            sound = if (selectionMode) UiInteractionSound.SELECTION_TICK else UiInteractionSound.BUTTON_TAP,
                            longClickSound = UiInteractionSound.SELECTION_TICK,
                            onClick = if (selectionMode) onToggleSelection else onPlay,
                            onLongClick = if (selectionMode) null else onLongPressSelect,
                        )
                        .testTag("gesture_active_row_${gesture.itemId}"),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = gestureName,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (hotkeyLabel != null) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier
                                    .semantics(mergeDescendants = true) {
                                        if (hotkeyBadgeCd != null) {
                                            contentDescription = hotkeyBadgeCd
                                        }
                                    }
                                    .testTag("gesture_active_hotkey_${gesture.itemId}"),
                            ) {
                                Text(
                                    text = hotkeyLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    val triggerInfo = buildString {
                        if (triggerLabel.isNotBlank()) append(triggerLabel)
                        if (gesture.replaceWith.isNotBlank()) {
                            if (isNotEmpty()) append(" ${LocaleFormatters.directionalArrow()} ")
                            append(gesture.replaceWith)
                        }
                        if (isNotEmpty()) append(" · ")
                        append(stepsOrLoadingLabel)
                    }
                    Text(
                        text = triggerInfo.ifBlank { "—" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedFilledTonalIconButton(
                    onClick = onPlay,
                    enabled = gesturesEnabled,
                    modifier = Modifier
                        .testTag("gesture_play_${gesture.itemId}")
                        .minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        LinkpointIcons.Media.Play,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), gestureName),
                    )
                }
                ThemedIconButton(
                    onClick = { onEdit(gestureName) },
                    modifier = Modifier
                        .testTag("gesture_edit_${gesture.itemId}")
                        .minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_edit_item_cd, gestureName),
                    )
                }
                if (!selectionMode) {
                    ThemedIconButton(
                        onClick = onDeactivate,
                        modifier = Modifier
                            .testTag("gesture_deactivate_${gesture.itemId}")
                            .minimumInteractiveComponentSize(),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureInventoryR.string.world_gestures_deactivate_cd, gestureName),
                        )
                    }
                }
            },
        )
    }
}

@Composable
fun InventoryGestureRow(
    item: InventoryItem,
    isActive: Boolean,
    gesturesEnabled: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onToggleSelection: () -> Unit,
    onLongPressSelect: () -> Unit,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onActivate: () -> Unit,
    onDeactivate: () -> Unit,
) {
    val fallbackItemName = stringResource(
        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
        item.id.toString().take(8),
    )
    val itemName = item.name.ifBlank { fallbackItemName }
    val activeLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_active_badge", "Active"))
    val inactiveLabel = stringResource(FeatureInventoryR.string.world_gestures_inactive_gesture)
    val selectItemCd = stringResource(ViewerResourceBridge.stringResByName("world_gestures_select_item_cd", "Select %1\$s"), itemName)
    val playItemCd = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), itemName)

    ThemedCard(
        containerColor = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        AdaptiveContentActionRow(
            horizontalSpacing = listSpacing,
            content = {
                if (selectionMode) {
                    ThemedCheckbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelection() },
                        modifier = Modifier
                            .semantics { contentDescription = selectItemCd }
                            .testTag("gesture_inv_select_checkbox_${item.id}"),
                    )
                    Spacer(Modifier.width(listSpacing))
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { selected = isSelected }
                        .themedAudioCombinedClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = if (selectionMode) selectItemCd else playItemCd,
                            onLongClickLabel = if (selectionMode) null else selectItemCd,
                            sound = if (selectionMode) UiInteractionSound.SELECTION_TICK else UiInteractionSound.BUTTON_TAP,
                            longClickSound = UiInteractionSound.SELECTION_TICK,
                            onClick = if (selectionMode) onToggleSelection else onPlay,
                            onLongClick = if (selectionMode) null else onLongPressSelect,
                        )
                        .testTag("gesture_inv_row_${item.id}"),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        itemName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (isActive) activeLabel else item.description.ifBlank { inactiveLabel },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedIconButton(
                    onClick = onPlay,
                    enabled = gesturesEnabled,
                    modifier = Modifier
                        .testTag("gesture_inv_play_${item.id}")
                        .minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        LinkpointIcons.Media.Play,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), itemName),
                    )
                }
                ThemedIconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .testTag("gesture_inv_edit_${item.id}")
                        .minimumInteractiveComponentSize(),
                ) {
                    Icon(
                        LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_edit_item_cd, itemName),
                    )
                }
                if (!selectionMode) {
                    ThemedIconButton(
                        onClick = if (isActive) onDeactivate else onActivate,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    ) {
                        Icon(
                            LinkpointIcons.System.PowerDisconnect,
                            contentDescription = stringResource(
                                if (isActive) {
                                    FeatureInventoryR.string.world_gestures_deactivate_cd
                                } else {
                                    FeatureInventoryR.string.world_gestures_activate_cd
                                },
                                itemName,
                            ),
                            tint = if (isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun GesturesBulkActionBar(
    selectedCount: Int,
    hasVisibleItems: Boolean,
    allVisibleSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onActivate: () -> Unit,
    onDeactivate: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSelectionActionBar(
        role = ThemedSurfaceRole.PANEL,
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentPadding = PaddingValues(
            horizontal = densityTokens.cardPadding,
            vertical = densityTokens.rowVerticalPadding,
        ),
        horizontalSpacing = densityTokens.listSpacing,
        verticalSpacing = densityTokens.listSpacing,
        modifier = Modifier
            .shellOverlayBottomPadding()
            .testTag("gestures_bulk_action_bar"),
        summary = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(
                        FeatureInventoryR.plurals.world_gestures_bulk_selected_count,
                        selectedCount,
                        selectedCount,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("gestures_bulk_selected_count"),
                )
                ThemedButton(
                    enabled = hasVisibleItems,
                    onClick = onToggleSelectAll,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gestures_bulk_select_all"),
                ) {
                    Text(
                        if (allVisibleSelected) {
                            stringResource(FeatureInventoryR.string.world_gestures_bulk_deselect_all)
                        } else {
                            stringResource(FeatureInventoryR.string.world_gestures_bulk_select_all)
                        },
                    )
                }
            }
        },
        actions = {
            ThemedButton(
                enabled = selectedCount > 0,
                onClick = onActivate,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gestures_bulk_activate"),
            ) {
                Text(stringResource(FeatureInventoryR.string.world_gestures_bulk_activate))
            }
            ThemedButton(
                enabled = selectedCount > 0,
                onClick = onDeactivate,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gestures_bulk_deactivate"),
            ) {
                Text(stringResource(FeatureInventoryR.string.world_gestures_bulk_deactivate))
            }
        },
    )
}

fun GestureAuthoringFailure.formatLocalized(context: Context): String = when (error) {
    GestureAuthoringError.LINK_TARGET_NOT_LOADED -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_link_not_loaded)

    GestureAuthoringError.LIBRARY_GESTURE_READ_ONLY -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_library_readonly)

    GestureAuthoringError.GESTURE_IN_TRASH -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_in_trash)

    GestureAuthoringError.NO_MODIFY_PERMISSION -> context.getString(
        FeatureInventoryR.string.world_gesture_editor_error_no_modify,
        itemName.orEmpty(),
    )

    GestureAuthoringError.LIBRARY_FOLDER_READ_ONLY -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_library_folder)

    GestureAuthoringError.TRASH_FOLDER_READ_ONLY -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_trash_folder)

    GestureAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY -> context.getString(ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_cof", "Cannot create items inside Current Outfit."))

    GestureAuthoringError.CAPABILITY_UNAVAILABLE -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_capability_unavailable)

    GestureAuthoringError.UPDATE_REQUEST_HTTP_ERROR -> context.getString(
        FeatureInventoryR.string.world_gesture_editor_error_update_request_http,
        httpStatus ?: 0,
    )

    GestureAuthoringError.MALFORMED_UPDATE_RESPONSE -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_malformed_response)

    GestureAuthoringError.UPLOAD_DENIED_BY_REGION -> {
        val reason = detail?.takeIf { it.isNotBlank() }
        if (reason != null) {
            context.getString(FeatureInventoryR.string.world_gesture_editor_error_upload_denied_detail, reason)
        } else {
            context.getString(FeatureInventoryR.string.world_gesture_editor_error_upload_denied)
        }
    }

    GestureAuthoringError.UPLOAD_HTTP_ERROR -> context.getString(
        FeatureInventoryR.string.world_gesture_editor_error_upload_http,
        httpStatus ?: 0,
    )

    GestureAuthoringError.SAVE_FAILED_STATE -> context.getString(
        FeatureInventoryR.string.world_gesture_editor_error_save_state,
        detail.orEmpty(),
    )

    GestureAuthoringError.INVALID_ASSET_ID -> context.getString(FeatureInventoryR.string.world_gesture_editor_error_invalid_asset_id)

    GestureAuthoringError.CREATE_TIMEOUT -> context.getString(
        FeatureInventoryR.string.world_gesture_editor_error_create_timeout,
        itemName.orEmpty(),
    )
}
