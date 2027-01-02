package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.RegionTrackerUiState
import app.linkpoint.viewer.data.RegionTrackerReducer
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ColumnScope.PlacesRegionTrackerTabContent(
    state: RegionTrackerUiState,
    isConnected: Boolean,
    canTeleport: Boolean,
    onVisibilityChanged: (visible: Boolean, isConnected: Boolean) -> Unit,
    onRefreshNow: () -> Unit,
    onSelectSortMode: (RegionTrackerSortMode) -> Unit,
    onAddRegion: (regionName: String, customLabel: String) -> TrackRegionResult,
    onEditLabel: (regionName: String, customLabel: String) -> Unit,
    onRemoveRegion: (regionName: String) -> Unit,
    onTeleportRegion: (TrackedRegionItem) -> Unit,
    onOpenOnMap: (TrackedRegionItem) -> Unit,
    onStatusMessage: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()

    var isLifecycleStarted by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> isLifecycleStarted = true
                Lifecycle.Event.ON_STOP -> isLifecycleStarted = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onVisibilityChanged(false, false)
        }
    }
    LaunchedEffect(isLifecycleStarted, isConnected) {
        onVisibilityChanged(isLifecycleStarted, isConnected)
    }

    var sortMenuExpanded by remember { mutableStateOf(false) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<TrackedRegionEntry?>(null) }

    val addedTemplate = stringResource(ViewerResourceBridge.stringResByName("region_tracker_added_status", "Tracking %1\$s."))
    val updatedTemplate = stringResource(ViewerResourceBridge.stringResByName("region_tracker_updated_status", "Updated %1\$s."))
    val limitReachedMsg = stringResource(ViewerResourceBridge.stringResByName("region_tracker_limit_reached", "Region tracker limit reached (%1\$d)."), state.maxTrackedRegions)
    val invalidRegionMsg = stringResource(ViewerResourceBridge.stringResByName("region_tracker_invalid_region_name", "Enter a valid region name."))

    val sortLabel = when (state.sortMode) {
        RegionTrackerSortMode.AGENTS -> stringResource(FeatureWorldToolsR.string.region_tracker_sort_agents)
        RegionTrackerSortMode.LABEL -> stringResource(FeatureWorldToolsR.string.region_tracker_sort_label)
        RegionTrackerSortMode.REGION_NAME -> stringResource(FeatureWorldToolsR.string.region_tracker_sort_region_name)
    }

    val refreshSubtitle = when {
        !isConnected -> stringResource(FeatureWorldToolsR.string.region_tracker_auto_refresh_paused)

        state.isRefreshing -> stringResource(
            FeatureWorldToolsR.string.region_tracker_refreshing_status,
            state.autoRefreshIntervalSec,
        )

        state.lastRefreshedAtMs != null -> stringResource(
            FeatureWorldToolsR.string.region_tracker_updated_status_auto,
            state.autoRefreshIntervalSec,
        )

        else -> stringResource(
            FeatureWorldToolsR.string.region_tracker_auto_refresh_idle,
            state.autoRefreshIntervalSec,
        )
    }

    AdaptiveContentActionRow(
        modifier = modifier.testTag("region_tracker_header"),
        horizontalSpacing = density.compactSpacing,
        verticalSpacing = density.compactSpacing,
        content = {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Box {
                    ThemedButton(
                        onClick = { sortMenuExpanded = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("region_tracker_sort_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.region_tracker_sort_chip, sortLabel),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(density.compactSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Nav.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    ThemedDropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_sort_agents)) },
                            onClick = {
                                sortMenuExpanded = false
                                onSelectSortMode(RegionTrackerSortMode.AGENTS)
                            },
                            modifier = Modifier.testTag("region_tracker_sort_option_agents"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_sort_label)) },
                            onClick = {
                                sortMenuExpanded = false
                                onSelectSortMode(RegionTrackerSortMode.LABEL)
                            },
                            modifier = Modifier.testTag("region_tracker_sort_option_label"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_sort_region_name)) },
                            onClick = {
                                sortMenuExpanded = false
                                onSelectSortMode(RegionTrackerSortMode.REGION_NAME)
                            },
                            modifier = Modifier.testTag("region_tracker_sort_option_region"),
                        )
                    }
                }
                Text(
                    text = refreshSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("region_tracker_refresh_status"),
                )
            }
        },
        actions = {
            val stateTokens = rememberThemedControlStateTokens()
            ThemedIconButton(
                onClick = onRefreshNow,
                enabled = isConnected && !state.isRefreshing && state.items.isNotEmpty(),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("region_tracker_refresh_button"),
            ) {
                val refreshEnabled = isConnected && !state.isRefreshing && state.items.isNotEmpty()
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_refresh_action),
                    tint = if (refreshEnabled) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
            ThemedButton(
                onClick = { showAddDialog = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("region_tracker_add_button"),
                playInteractionSound = false,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(
                    text = stringResource(FeatureWorldToolsR.string.region_tracker_add_action),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )

    Spacer(Modifier.height(density.itemSpacing))

    if (state.items.isEmpty()) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("region_tracker_empty_state"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.region_tracker_empty_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.region_tracker_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    } else {
        val cardStackSpacing = look.cardStackSpacing
        val bottomPadding = density.cardPadding
        val renderCard = remember(canTeleport, onTeleportRegion, onOpenOnMap, onRemoveRegion) {
            movableContentOf<TrackedRegionItem> { item ->
                TrackedRegionCard(
                    item = item,
                    canTeleport = canTeleport,
                    onTeleport = { onTeleportRegion(item) },
                    onOpenOnMap = { onOpenOnMap(item) },
                    onEditLabel = { editingEntry = item.entry },
                    onRemove = { onRemoveRegion(item.entry.regionName) },
                )
            }
        }
        if (LocalCompactChromeUnifiedScroll.current) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = bottomPadding)
                    .testTag("region_tracker_list"),
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
            ) {
                state.items.forEach { item ->
                    renderCard(item)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("region_tracker_list"),
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                contentPadding = PaddingValues(bottom = bottomPadding),
            ) {
                items(
                    items = state.items,
                    key = { RegionTrackerReducer.regionKey(it.entry.regionName) },
                ) { item ->
                    renderCard(item)
                }
            }
        }
    }

    if (showAddDialog) {
        RegionTrackerAddDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { regionName, customLabel ->
                val result = onAddRegion(regionName, customLabel)
                when (result) {
                    TrackRegionResult.ADDED -> {
                        onStatusMessage(LocaleFormatters.format(addedTemplate, regionName.trim(), locale = activeLocale), false)
                        showAddDialog = false
                    }

                    TrackRegionResult.UPDATED -> {
                        onStatusMessage(LocaleFormatters.format(updatedTemplate, regionName.trim(), locale = activeLocale), false)
                        showAddDialog = false
                    }

                    TrackRegionResult.LIMIT_REACHED -> {
                        onStatusMessage(limitReachedMsg, true)
                        showAddDialog = false
                    }

                    TrackRegionResult.INVALID_NAME -> {
                        onStatusMessage(invalidRegionMsg, true)
                    }
                }
            },
        )
    }

    editingEntry?.let { target ->
        RegionTrackerTrackDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("region_tracker_edit_label_title", "Edit Tracked Region Label")),
            regionName = target.regionName,
            initialLabel = target.customLabel,
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_map_bookmark_save", "Save")),
            onDismiss = { editingEntry = null },
            onConfirm = { newLabel ->
                onEditLabel(target.regionName, newLabel)
                editingEntry = null
            },
        )
    }
}

@Composable
private fun TrackedRegionCard(
    item: TrackedRegionItem,
    canTeleport: Boolean,
    onTeleport: () -> Unit,
    onOpenOnMap: () -> Unit,
    onEditLabel: () -> Unit,
    onRemove: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val isOffline = item.live.status == RegionTrackerStatus.OFFLINE
    val isOnline = item.live.status == RegionTrackerStatus.ONLINE
    val regionTagSuffix = remember(item.entry.regionName) {
        RegionTrackerReducer.regionKey(item.entry.regionName).replace(Regex("[^a-z0-9]+"), "_")
    }
    val offlineAccentWidth = 4.dp
    var menuExpanded by remember { mutableStateOf(false) }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        borderColor = if (isOffline) cs.error else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("region_tracker_card_$regionTagSuffix"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val cardHorizontalPadding = resolveThemedCardRuleAwareHorizontalPadding(
            look = look,
            defaultHorizontal = density.cardPadding,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (isOffline) cardHorizontalPadding + density.compactSpacing else cardHorizontalPadding,
                        top = density.cardPadding,
                        end = cardHorizontalPadding,
                        bottom = density.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        ) {
                            Text(
                                text = item.entry.displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (isOnline) {
                                TrackerMaturityBadge(
                                    rating = item.live.rating,
                                    badgeShape = look.badgeShape,
                                )
                            }
                        }
                        if (item.entry.hasCustomLabel) {
                            Text(
                                text = item.entry.regionName,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(density.itemSpacing))
                    val statusColor = when (item.live.status) {
                        RegionTrackerStatus.ONLINE -> contentCs.secondary
                        RegionTrackerStatus.OFFLINE -> contentCs.error
                        RegionTrackerStatus.UNKNOWN -> contentCs.onSurfaceVariant
                    }
                    val statusText = when (item.live.status) {
                        RegionTrackerStatus.ONLINE -> stringResource(FeatureWorldToolsR.string.region_tracker_status_online)
                        RegionTrackerStatus.OFFLINE -> stringResource(FeatureWorldToolsR.string.region_tracker_status_offline)
                        RegionTrackerStatus.UNKNOWN -> stringResource(FeatureWorldToolsR.string.region_tracker_status_unknown)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                        modifier = Modifier.testTag("region_tracker_status_$regionTagSuffix"),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(look.hudStatusIndicatorShape)
                                .background(statusColor),
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = statusColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                AdaptiveContentActionRow(
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.compactSpacing,
                    content = {
                        val agents = item.live.agents
                        val agentsText = if (agents != null) {
                            pluralStringResource(FeatureWorldToolsR.plurals.region_tracker_agents_count, agents, agents)
                        } else {
                            stringResource(FeatureWorldToolsR.string.region_tracker_agents_unknown)
                        }
                        Text(
                            text = agentsText,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isOffline) contentCs.onSurfaceVariant else contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("region_tracker_agents_$regionTagSuffix"),
                        )
                    },
                    actions = {
                        ThemedIconButton(
                            onClick = onOpenOnMap,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("region_tracker_map_$regionTagSuffix"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.WorldMap,
                                contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_open_on_map),
                                tint = contentCs.onSurfaceVariant,
                            )
                        }
                        Box {
                            ThemedIconButton(
                                onClick = { menuExpanded = true },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("region_tracker_more_$regionTagSuffix"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.MoreVertical,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_more_options),
                                    tint = contentCs.onSurfaceVariant,
                                )
                            }
                            ThemedDropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false },
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_edit_label_action)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Edit,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onEditLabel()
                                    },
                                    modifier = Modifier.testTag("region_tracker_edit_$regionTagSuffix"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_remove_action)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Trash,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onRemove()
                                    },
                                    modifier = Modifier.testTag("region_tracker_remove_$regionTagSuffix"),
                                )
                            }
                        }
                        ThemedButton(
                            onClick = onTeleport,
                            enabled = canTeleport && !isOffline,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("region_tracker_teleport_$regionTagSuffix"),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.region_tracker_teleport_action),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                )
            }
            if (isOffline) {
                Box(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(offlineAccentWidth)
                            .fillMaxHeight()
                            .background(contentCs.error)
                            .testTag("region_tracker_offline_accent_$regionTagSuffix"),
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackerMaturityBadge(
    rating: RegionRatingKind,
    badgeShape: androidx.compose.ui.graphics.Shape,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val (code, tint, tone) = when (rating) {
        RegionRatingKind.GENERAL -> Triple("G", cs.secondary, ContainerTone.SECONDARY)
        RegionRatingKind.MODERATE -> Triple("M", cs.tertiary, ContainerTone.TERTIARY)
        RegionRatingKind.ADULT -> Triple("A", cs.error, ContainerTone.ERROR)
        else -> return
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = badgeShape,
        containerColor = cs.themedSubtleContainerTint(tone),
        borderColor = tint,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val contentTint = when (rating) {
            RegionRatingKind.GENERAL -> contentCs.secondary
            RegionRatingKind.MODERATE -> contentCs.tertiary
            RegionRatingKind.ADULT -> contentCs.error
        }
        Text(
            text = code,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = density.compactSpacing, vertical = 2.dp),
        )
    }
}

@Composable
private fun RegionTrackerAddDialog(
    onDismiss: () -> Unit,
    onConfirm: (regionName: String, customLabel: String) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    var regionName by rememberSaveable { mutableStateOf("") }
    var customLabel by rememberSaveable { mutableStateOf("") }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.region_tracker_add_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("region_tracker_add_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(regionName.trim(), customLabel.trim()) },
                enabled = regionName.trim().isNotEmpty(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("region_tracker_add_confirm"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("region_tracker_add_confirm", "Track")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.itemSpacing)) {
            ThemedTextField(
                value = regionName,
                onValueChange = { regionName = it.take(RegionTrackerReducer.MAX_REGION_NAME_LENGTH) },
                label = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_region_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("region_tracker_add_region_input"),
            )
            ThemedTextField(
                value = customLabel,
                onValueChange = { customLabel = it.take(RegionTrackerReducer.MAX_LABEL_LENGTH) },
                label = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_custom_label_optional)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("region_tracker_add_label_input"),
            )
        }
    }
}

@Composable
fun RegionTrackerTrackDialog(
    title: String,
    regionName: String,
    initialLabel: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (customLabel: String) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    var customLabel by rememberSaveable(regionName, initialLabel) { mutableStateOf(initialLabel) }

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("region_tracker_label_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(customLabel.trim()) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("region_tracker_label_confirm"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.itemSpacing)) {
            Text(
                text = regionName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ThemedTextField(
                value = customLabel,
                onValueChange = { customLabel = it.take(RegionTrackerReducer.MAX_LABEL_LENGTH) },
                label = { Text(stringResource(FeatureWorldToolsR.string.region_tracker_custom_label_optional)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("region_tracker_label_input"),
            )
        }
    }
}
