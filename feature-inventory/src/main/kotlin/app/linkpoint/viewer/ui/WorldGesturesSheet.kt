package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.data.GestureTileStyle
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToggleChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * In-world Gestures quick-play & soundboard sheet for the 3D view, opened from the World Tools
 * sheet's Avatar & Appearance category (`world_gestures_chip` in WorldScreen).
 *
 * Supports switching between **Soundboard** (adaptive 2/3-column grid of 48dp+ one-tap tiles
 * grouped by Favorites, Recent, and custom packs, with long-press to pin/customize) and **List**
 * (active and inventory gesture management with instant search), plus toggling the compact
 * Quick Soundboard bar above the chat composer. The canonical Gestures Manager under More
 * ([GesturesScreen]) remains accessible via [onOpenManager].
 */
@Composable
fun WorldGesturesSheet(
    host: ViewerHost,
    onOpenManager: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
    playActiveAction: (ActiveGesture) -> Unit = { host.session.playGesture(it) },
    playInventoryAction: (InventoryItem) -> Unit = { host.session.playGestureItem(it) },
    activateAction: (InventoryItem) -> Unit = { host.session.activateGesture(it) },
    deactivateAction: (UUID) -> Unit = { host.session.deactivateGesture(it) },
) {
    val context = LocalContext.current
    if (rememberRlvaInventoryLocked(host)) {
        RlvaLockedModalPlaceholder(
            title = stringResource(ViewerResourceBridge.stringResByName("world_gestures_title", "Gestures")),
            message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
            onEmergencyClear = { host.session.clearRlvaRestrictions() },
            onDisableRlva = { host.setRlvaEnabled(false) },
            onClose = onClose,
            closeTestTag = "world_gestures_close",
            embeddedInSheet = embeddedInSheet,
            modifier = modifier.testTag("world_gestures_rlva_locked"),
        )
        return
    }
    val activeGestures by host.session.activeGestures.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val gesturesEnabled by host.gesturesEnabled.collectAsStateWithLifecycle()
    val soundboardRevision by host.gestureSoundboardStore.revision.collectAsStateWithLifecycle()
    val accountScope = host.activeAccountKey()
    val soundboardState by produceState(
        initialValue = GestureSoundboardState(),
        key1 = accountScope,
        key2 = soundboardRevision,
    ) {
        value = withContext(GestureSoundboardIo.dispatcher) {
            host.gestureSoundboardStore.load(accountScope)
        }
    }
    var actionError by remember { mutableStateOf<String?>(null) }

    // Fetch the Gestures system folder (typeDefault == 21) automatically when opened.
    LaunchedEffect(inv.folders.size) {
        val gestureFolder = inv.personalSystemFolderId(21)
        if (gestureFolder != null && gestureFolder !in inv.loaded) {
            try {
                host.session.fetchInventoryFolder(gestureFolder)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort folder load; existing gestures remain usable.
            }
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var inventoryGestures by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    LaunchedEffect(inv.items, activeLocaleTags, defaultLocale) {
        inventoryGestures = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            items = inv.items,
            assetType = InventoryActionLogic.ASSET_GESTURE,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
    }

    // Prune deleted/deactivated gesture UUIDs once active gestures are present.
    LaunchedEffect(accountScope, activeGestures, inventoryGestures) {
        val validIds = buildSet {
            for (gesture in activeGestures) {
                val _ = add(gesture.itemId)
            }
            for (item in inventoryGestures) {
                val _ = add(item.id)
            }
        }
        if (validIds.isNotEmpty()) {
            withContext(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.pruneUnknownGestures(accountScope, validIds)
            }
        }
    }

    WorldGesturesSheetContent(
        activeGestures = activeGestures,
        inventoryGestures = inventoryGestures,
        gesturesEnabled = gesturesEnabled,
        soundboardState = soundboardState,
        initialMode = if (activeGestures.isNotEmpty()) WorldGesturesViewMode.SOUNDBOARD else WorldGesturesViewMode.LIST,
        actionError = actionError,
        onDismissActionError = { actionError = null },
        onPlayActive = { gesture ->
            runCatching { playActiveAction(gesture) }
                .onSuccess {
                    val usedAtMs = System.currentTimeMillis()
                    host.scope.launch(GestureSoundboardIo.dispatcher) {
                        val _ = host.gestureSoundboardStore.recordUsage(
                            accountScope = accountScope,
                            gestureId = gesture.itemId,
                            usedAtMs = usedAtMs,
                        )
                    }
                }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onPlayInventory = { item ->
            runCatching { playInventoryAction(item) }
                .onSuccess {
                    val usedAtMs = System.currentTimeMillis()
                    host.scope.launch(GestureSoundboardIo.dispatcher) {
                        val _ = host.gestureSoundboardStore.recordUsage(
                            accountScope = accountScope,
                            gestureId = item.id,
                            usedAtMs = usedAtMs,
                        )
                    }
                }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onActivate = { item ->
            runCatching { activateAction(item) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onDeactivate = { itemId ->
            runCatching { deactivateAction(itemId) }
                .onFailure { actionError = it.toUserFacingError(context) }
        },
        onToggleFavorite = { gestureId ->
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.toggleFavorite(accountScope, gestureId)
            }
        },
        onSetGestureInPack = { packId, gestureId, included ->
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.setGestureInPack(accountScope, packId, gestureId, included)
            }
        },
        onCreatePack = { name ->
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.upsertPack(accountScope, name = name)
            }
        },
        onDeletePack = { packId ->
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.deletePack(accountScope, packId)
            }
        },
        onSetTileStyle = { gestureId, style ->
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.setTileStyle(accountScope, gestureId, style)
            }
        },
        onToggleQuickStrip = {
            val nextVisible = !soundboardState.quickStripVisible
            host.scope.launch(GestureSoundboardIo.dispatcher) {
                val _ = host.gestureSoundboardStore.setQuickStripVisible(
                    accountScope = accountScope,
                    visible = nextVisible,
                )
            }
        },
        onOpenManager = onOpenManager,
        onClose = onClose,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier,
    )
}

@Composable
fun WorldGesturesSheetContent(
    activeGestures: List<ActiveGesture>,
    inventoryGestures: List<InventoryItem>,
    modifier: Modifier = Modifier,
    gesturesEnabled: Boolean = true,
    soundboardState: GestureSoundboardState = GestureSoundboardState(),
    initialMode: WorldGesturesViewMode = WorldGesturesViewMode.LIST,
    actionError: String? = null,
    onDismissActionError: () -> Unit = {},
    onPlayActive: (ActiveGesture) -> Unit = {},
    onPlayInventory: (InventoryItem) -> Unit = {},
    onActivate: (InventoryItem) -> Unit = {},
    onDeactivate: (UUID) -> Unit = {},
    onToggleFavorite: (UUID) -> Unit = {},
    onSetGestureInPack: (packId: String, gestureId: UUID, included: Boolean) -> Unit = { _, _, _ -> },
    onCreatePack: (String) -> Unit = {},
    onDeletePack: (String) -> Unit = {},
    onSetTileStyle: (UUID, GestureTileStyle) -> Unit = { _, _ -> },
    onToggleQuickStrip: () -> Unit = {},
    onOpenManager: () -> Unit = {},
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
) {
    val activeIds = remember(activeGestures) { activeGestures.map { it.itemId }.toSet() }
    var viewMode by remember(initialMode) { mutableStateOf(initialMode) }
    var searchQuery by remember { mutableStateOf("") }
    val density = LocalLinkpointLook.current.densityTokens

    val trimmedQuery = searchQuery.trim()
    val filteredActiveGestures = remember(activeGestures, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            activeGestures
        } else {
            activeGestures.filter { g ->
                g.name.contains(trimmedQuery, ignoreCase = true) ||
                    g.trigger.contains(trimmedQuery, ignoreCase = true) ||
                    g.replaceWith.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }
    val filteredInventoryGestures = remember(inventoryGestures, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            inventoryGestures
        } else {
            inventoryGestures.filter { item ->
                item.name.contains(trimmedQuery, ignoreCase = true) ||
                    item.description.contains(trimmedQuery, ignoreCase = true)
            }
        }
    }

    ThemedToolPanel(
        title = stringResource(ViewerResourceBridge.stringResByName("world_gestures_title", "Gestures")),
        subtitle = pluralStringResource(
            FeatureInventoryR.plurals.world_gestures_subtitle,
            activeGestures.size,
            activeGestures.size,
        ),
        accentColor = MaterialTheme.colorScheme.secondary,
        onClose = onClose,
        closeTestTag = "world_gestures_close",
        compactBodyHeaderReserve = 360.dp,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("world_gestures_sheet"),
    ) {
        // Mirror c1172 / iOS s2097: world-gestures status error
        // migrates to ThemedInline — ERROR tone (assertive by
        // default, explicit here), explicit bodySmall (footnote
        // analog), no bottom action; incumbent dismiss kept as
        // trailing action and testTag kept.
        actionError?.let { err ->
            ThemedInlineStatusBanner(
                message = err,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                trailingAction = {
                    ThemedIconButton(
                        onClick = onDismissActionError,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("world_gestures_action_error_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureInventoryR.string.world_gestures_dismiss_error_cd),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                modifier = Modifier.testTag("world_gestures_action_error_banner"),
            )
        }
        if (!gesturesEnabled) {
            ThemedInlineStatusBanner(
                message = stringResource(ViewerResourceBridge.stringResByName("world_gestures_disabled_banner", "Gestures are muted. Chat triggers and playback are paused while your active gestures stay saved.")),
                tone = StatusBadgeTone.NEUTRAL,
                icon = null,
                modifier = Modifier.testTag("world_gestures_disabled_banner"),
            )
        }

        // Mode toggle (Soundboard vs List) + Quick Soundboard strip toggle.
        ThemedFlowActionRow(
            modifier = Modifier.testTag("world_gestures_mode_bar"),
            horizontalSpacing = density.compactSpacing,
            verticalSpacing = density.compactSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedRadioChipGroup(
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
                fillMaxWidth = false,
                modifier = Modifier.testTag("world_gestures_mode_group"),
            ) {
                RadioChip(
                    onClick = { viewMode = WorldGesturesViewMode.SOUNDBOARD },
                    selected = viewMode == WorldGesturesViewMode.SOUNDBOARD,
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Nav.TilesGrid,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_mode_soundboard", "Soundboard"))) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_gestures_mode_soundboard"),
                )
                RadioChip(
                    onClick = { viewMode = WorldGesturesViewMode.LIST },
                    selected = viewMode == WorldGesturesViewMode.LIST,
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Layout.ListRows,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_mode_list", "List"))) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_gestures_mode_list"),
                )
            }
            ThemedToggleChip(
                onClick = onToggleQuickStrip,
                checked = soundboardState.quickStripVisible,
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Pin,
                        contentDescription = stringResource(FeatureInventoryR.string.world_gestures_soundboard_quick_strip_cd),
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(stringResource(FeatureInventoryR.string.world_gestures_soundboard_quick_strip_toggle)) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_gestures_quick_strip_toggle"),
            )
        }

        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        if (viewMode == WorldGesturesViewMode.SOUNDBOARD) {
            WorldGesturesSoundboardView(
                activeGestures = activeGestures,
                soundboardState = soundboardState,
                gesturesEnabled = gesturesEnabled,
                onPlayActive = onPlayActive,
                onToggleFavorite = onToggleFavorite,
                onSetGestureInPack = onSetGestureInPack,
                onCreatePack = onCreatePack,
                onDeletePack = onDeletePack,
                onSetTileStyle = onSetTileStyle,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false)),
            )
        } else {
            if (activeGestures.isNotEmpty() || inventoryGestures.isNotEmpty() || searchQuery.isNotEmpty()) {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.world_gestures_search_placeholder),
                    placeholder = { Text(stringResource(FeatureInventoryR.string.world_gestures_search_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("world_gestures_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(FeatureInventoryR.string.world_gestures_clear_search_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_gestures_search_input"),
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (unifiedScroll) {
                            Modifier.adaptiveSheetListHeight(
                                columnScope = this,
                                phoneMaxHeight = 240.dp,
                                useWeightOnBottomSheet = true,
                            )
                        } else {
                            Modifier.weight(1f, fill = false)
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                item(key = "sec_active") {
                    ThemedSectionTitle(
                        stringResource(ViewerResourceBridge.stringResByName("world_gestures_active_section", "Active Gestures (%1\$d)"), filteredActiveGestures.size),
                    )
                }
                if (filteredActiveGestures.isEmpty()) {
                    item(key = "empty_active") {
                        val isSearching = trimmedQuery.isNotEmpty()
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            surface = StateBlockSurface.INLINE,
                            icon = LinkpointIcons.Avatar.GestureHand,
                            title = stringResource(
                                if (isSearching) {
                                    FeatureInventoryR.string.world_gestures_empty_search_title
                                } else {
                                    FeatureInventoryR.string.world_gestures_empty_active_title
                                },
                            ),
                            message = if (isSearching) {
                                stringResource(FeatureInventoryR.string.world_gestures_no_search_matches, trimmedQuery)
                            } else {
                                stringResource(FeatureInventoryR.string.world_gestures_no_active_gestures_yet_activate)
                            },
                            actionLabel = if (isSearching) {
                                stringResource(FeatureInventoryR.string.world_gestures_clear_search_cd)
                            } else {
                                stringResource(ViewerResourceBridge.stringResByName("world_gestures_open_manager", "Open Gestures manager"))
                            },
                            onAction = if (isSearching) {
                                { searchQuery = "" }
                            } else {
                                onOpenManager
                            },
                            scrollable = false,
                            primaryActionTestTag = "world_gestures_active_empty_cta",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("world_gestures_active_empty"),
                        )
                    }
                } else {
                    items(filteredActiveGestures, key = { "world_active_${it.itemId}" }) { gesture ->
                        WorldActiveGestureRow(
                            gesture = gesture,
                            playEnabled = gesturesEnabled,
                            onPlay = { onPlayActive(gesture) },
                            onDeactivate = { onDeactivate(gesture.itemId) },
                        )
                    }
                }

                item(key = "sec_inv") {
                    Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                    ThemedSectionTitle(
                        stringResource(FeatureInventoryR.string.world_gestures_inventory_section, filteredInventoryGestures.size),
                    )
                }
                if (filteredInventoryGestures.isEmpty()) {
                    item(key = "empty_inv") {
                        val isSearching = trimmedQuery.isNotEmpty()
                        val showClearSearch = isSearching && filteredActiveGestures.isNotEmpty()
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            surface = StateBlockSurface.INLINE,
                            icon = LinkpointIcons.Inventory.FolderOpen,
                            title = stringResource(
                                if (isSearching) {
                                    FeatureInventoryR.string.world_gestures_empty_inventory_search_title
                                } else {
                                    FeatureInventoryR.string.world_gestures_empty_inventory_title
                                },
                            ),
                            message = if (isSearching) {
                                stringResource(FeatureInventoryR.string.world_gestures_no_search_matches, trimmedQuery)
                            } else {
                                stringResource(FeatureInventoryR.string.world_gestures_open_your_gestures_folder_in)
                            },
                            actionLabel = if (showClearSearch) {
                                stringResource(FeatureInventoryR.string.world_gestures_clear_search_cd)
                            } else {
                                null
                            },
                            onAction = if (showClearSearch) {
                                { searchQuery = "" }
                            } else {
                                null
                            },
                            scrollable = false,
                            primaryActionTestTag = "world_gestures_inventory_empty_cta",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("world_gestures_inventory_empty"),
                        )
                    }
                } else {
                    items(filteredInventoryGestures, key = { "world_inv_${it.id}" }) { item ->
                        WorldInventoryGestureRow(
                            item = item,
                            isActive = item.id in activeIds,
                            playEnabled = gesturesEnabled,
                            onPlay = { onPlayInventory(item) },
                            onToggleActive = {
                                if (item.id in activeIds) onDeactivate(item.id) else onActivate(item)
                            },
                        )
                    }
                }
            }
        }
        ThemedButton(
            onClick = onOpenManager,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_gestures_open_manager"),
        ) {
            Text(stringResource(ViewerResourceBridge.stringResByName("world_gestures_open_manager", "Open Gestures manager")))
        }
    }
}

@Composable
private fun WorldActiveGestureRow(
    gesture: ActiveGesture,
    playEnabled: Boolean,
    onPlay: () -> Unit,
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
    val triggerInfo = buildString {
        if (triggerLabel.isNotBlank()) append(triggerLabel)
        if (gesture.replaceWith.isNotBlank()) {
            if (isNotEmpty()) append(" ${LocaleFormatters.directionalArrow()} ")
            append(gesture.replaceWith)
        }
        if (isNotEmpty()) append(" · ")
        append(stepsOrLoadingLabel)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = gestureName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = triggerInfo.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedFilledTonalIconButton(
                onClick = onPlay,
                enabled = playEnabled,
                modifier = Modifier
                    .testTag("world_gesture_play_${gesture.itemId}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Media.Play,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), gestureName),
                )
            }
            ThemedIconButton(
                onClick = onDeactivate,
                modifier = Modifier
                    .testTag("world_gesture_deactivate_${gesture.itemId}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Action.Close,
                    contentDescription = stringResource(
                        FeatureInventoryR.string.world_gestures_deactivate_cd,
                        gestureName,
                    ),
                )
            }
        }
    }
}

@Composable
private fun WorldInventoryGestureRow(
    item: InventoryItem,
    isActive: Boolean,
    playEnabled: Boolean,
    onPlay: () -> Unit,
    onToggleActive: () -> Unit,
) {
    val fallbackItemName = stringResource(
        ViewerResourceBridge.stringResByName("world_gestures_fallback_name", "Gesture %1\$s"),
        item.id.toString().take(8),
    )
    val itemName = item.name.ifBlank { fallbackItemName }
    val activeLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_active_badge", "Active"))
    val inactiveLabel = stringResource(FeatureInventoryR.string.world_gestures_inactive_gesture)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Column(Modifier.weight(1f)) {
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
            ThemedIconButton(
                onClick = onPlay,
                enabled = playEnabled,
                modifier = Modifier
                    .testTag("world_gesture_item_play_${item.id}")
                    .minimumInteractiveComponentSize(),
            ) {
                Icon(
                    LinkpointIcons.Media.Play,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_gestures_play_cd", "Play %1\$s"), itemName),
                )
            }
            ThemedIconButton(
                onClick = onToggleActive,
                modifier = Modifier
                    .testTag("world_gesture_item_toggle_${item.id}")
                    .minimumInteractiveComponentSize(),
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
    }
}
