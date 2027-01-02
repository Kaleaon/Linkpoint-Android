package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Pure filtering, sorting, and viewport pin projection logic for World Map Landmarks. */
object WorldMapLandmarksLogic {
    fun buildDisplayList(
        resolved: Map<UUID, ResolvedLandmark>,
        favorites: List<InventoryItem>,
        allLandmarks: List<InventoryItem>,
        inv: InventoryState,
        locale: Locale = Locale.getDefault(),
    ): List<ResolvedLandmark> {
        val combined = LinkedHashMap<UUID, ResolvedLandmark>(favorites.size + allLandmarks.size)
        fun addItem(
            item: InventoryItem,
            isFavorite: Boolean,
        ) {
            if (item.id in combined) return
            val resolvedTarget = inv.resolveLandmarkItem(item)
            val assetId = resolvedTarget.assetId ?: item.assetId
            val existing = resolved[item.id] ?: resolved[resolvedTarget.id]
            combined[item.id] = if (existing != null) {
                existing.copy(
                    itemId = item.id,
                    assetId = assetId ?: existing.assetId,
                    name = item.name,
                    description = item.description,
                    isFavorite = isFavorite,
                )
            } else {
                ResolvedLandmark(
                    itemId = item.id,
                    assetId = assetId,
                    name = item.name,
                    description = item.description,
                    isFavorite = isFavorite,
                    status = ResolvedLandmark.Status.PENDING,
                )
            }
        }
        for (item in favorites) {
            addItem(item, isFavorite = true)
        }
        for (item in allLandmarks) {
            addItem(item, isFavorite = false)
        }
        return combined.values.sortedWith(
            compareByDescending<ResolvedLandmark> { it.isFavorite }
                .thenBy(LocaleFormatters.stringComparator(locale = locale)) { it.name }
                .thenBy { it.itemId },
        )
    }

    fun filterLandmarks(
        landmarks: List<ResolvedLandmark>,
        query: String,
        favoritesOnly: Boolean,
    ): List<ResolvedLandmark> {
        val q = query.trim()
        return landmarks.filter { lm ->
            (!favoritesOnly || lm.isFavorite) &&
                (
                    q.isEmpty() ||
                        lm.name.contains(q, ignoreCase = true) ||
                        lm.description.contains(q, ignoreCase = true) ||
                        (lm.regionName?.contains(q, ignoreCase = true) == true)
                    )
        }
    }

    /** Return resolved landmarks whose grid coordinates fall inside [bounds] for map pin rendering. */
    fun visibleLandmarkPins(
        landmarks: List<ResolvedLandmark>,
        bounds: GridBounds,
    ): List<ResolvedLandmark> = landmarks.filter { lm ->
        lm.status == ResolvedLandmark.Status.RESOLVED &&
            lm.gridX != null &&
            lm.gridY != null &&
            lm.gridX in bounds.minX..bounds.maxX &&
            lm.gridY in bounds.minY..bounds.maxY
    }
}

@Composable
fun WorldMapLandmarksPanel(
    landmarks: List<ResolvedLandmark>,
    onLocateLandmark: (ResolvedLandmark) -> Unit,
    onTeleportLandmark: (ResolvedLandmark) -> Unit,
    onRefreshLandmarks: () -> Unit,
    modifier: Modifier = Modifier,
    onShareSlurl: ((ResolvedLandmark) -> Unit)? = null,
    onEditLandmark: ((ResolvedLandmark) -> Unit)? = null,
    onDeleteLandmark: ((ResolvedLandmark) -> Unit)? = null,
    canMutateLandmark: (ResolvedLandmark) -> Boolean = { true },
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo> = emptyMap(),
    mapBlocksFetchedAtMs: Long = 0L,
) {
    val cs = MaterialTheme.colorScheme
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }

    val filtered = remember(landmarks, filterQuery, favoritesOnly) {
        WorldMapLandmarksLogic.filterLandmarks(landmarks, filterQuery, favoritesOnly)
    }

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_map_landmarks_panel"),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainer,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedSearchTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_filter)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("world_map_landmarks_filter_input"),
                )
                ThemedIconButton(
                    onClick = onRefreshLandmarks,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_map_landmarks_refresh_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_map_landmarks_refresh),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) {
                ThemedChip(
                    selected = !favoritesOnly,
                    onClick = { favoritesOnly = false },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_all)) },
                    modifier = Modifier.testTag("world_map_landmarks_filter_all"),
                )
                ThemedChip(
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = true },
                    label = { Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_favorites)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.Favorite, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("world_map_landmarks_filter_favorites"),
                )
            }

            when {
                landmarks.isEmpty() -> {
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.INLINE,
                        icon = LinkpointIcons.World.LandmarkPin,
                        title = stringResource(FeatureWorldToolsR.string.world_map_landmarks_empty_title),
                        message = stringResource(FeatureWorldToolsR.string.world_map_landmarks_empty),
                        actionLabel = stringResource(FeatureWorldToolsR.string.world_map_landmarks_refresh),
                        onAction = onRefreshLandmarks,
                        scrollable = false,
                        primaryActionTestTag = "world_map_landmarks_empty_refresh",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_map_landmarks_empty"),
                    )
                }

                filtered.isEmpty() -> {
                    val trimmedFilter = filterQuery.trim()
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.INLINE,
                        icon = LinkpointIcons.Status.NoResults,
                        title = stringResource(FeatureWorldToolsR.string.world_map_landmarks_empty_filtered_title),
                        message = if (trimmedFilter.isNotEmpty()) {
                            stringResource(FeatureWorldToolsR.string.world_map_landmarks_empty_filtered, trimmedFilter)
                        } else {
                            stringResource(FeatureWorldToolsR.string.world_map_landmarks_empty_favorites)
                        },
                        actionLabel = stringResource(FeatureWorldToolsR.string.world_places_clear_filter),
                        onAction = {
                            filterQuery = ""
                            favoritesOnly = false
                        },
                        scrollable = false,
                        primaryActionTestTag = "world_map_landmarks_clear_filter",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_map_landmarks_filtered_empty"),
                    )
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveViewportMaxHeight(
                                viewportFraction = 0.45f,
                                fallbackMaxHeight = 260.dp,
                            ),
                    ) {
                        itemsIndexed(
                            items = filtered,
                            key = { _, lm -> lm.itemId },
                        ) { idx, lm ->
                            val subtitle = when (lm.status) {
                                ResolvedLandmark.Status.RESOLVED -> {
                                    val regionLabel = lm.regionName?.takeIf { it.isNotBlank() }
                                        ?: stringResource(FeatureWorldToolsR.string.world_map_grid_coords_fallback, lm.gridX ?: 0, lm.gridY ?: 0)
                                    "$regionLabel (${lm.localX.toInt()}, ${lm.localY.toInt()}, ${lm.localZ.toInt()})"
                                }

                                ResolvedLandmark.Status.PENDING -> stringResource(FeatureWorldToolsR.string.world_map_landmarks_resolving)

                                ResolvedLandmark.Status.UNRESOLVED -> lm.regionName?.takeIf { it.isNotBlank() }
                                    ?: stringResource(FeatureWorldToolsR.string.world_map_landmarks_unresolved)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                                    .testTag("world_map_landmark_row_${lm.itemId}"),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                ) {
                                    if (lm.isFavorite) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Favorite,
                                            contentDescription = null,
                                            tint = contentCs.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = LinkpointIcons.World.LandmarkPin,
                                            contentDescription = null,
                                            tint = contentCs.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = lm.name,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = contentCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val regionHealth = if (
                                        lm.status == ResolvedLandmark.Status.RESOLVED &&
                                        lm.gridX != null &&
                                        lm.gridY != null
                                    ) {
                                        MapTiles.regionHealth(
                                            mapBlocks[lm.gridX to lm.gridY],
                                            mapBlocksFetchedAtMs,
                                            System.currentTimeMillis(),
                                        )
                                    } else {
                                        MapTiles.RegionHealth.UNKNOWN
                                    }
                                    RegionHealthBadge(
                                        health = regionHealth,
                                        testTag = "world_map_landmark_health_${lm.itemId}",
                                    )
                                }
                                ThemedFlowActionRow(
                                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ThemedButton(
                                        enabled = lm.status == ResolvedLandmark.Status.RESOLVED && lm.gridX != null && lm.gridY != null,
                                        onClick = { onLocateLandmark(lm) },
                                        variant = ThemedButtonVariant.TONAL,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 40.dp)
                                            .testTag("world_map_landmark_locate_${lm.itemId}"),
                                    ) {
                                        Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_locate))
                                    }
                                    ThemedButton(
                                        enabled = (lm.assetId != null) || (lm.regionHandle != null),
                                        onClick = { onTeleportLandmark(lm) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 40.dp)
                                            .testTag("world_map_landmark_tp_${lm.itemId}"),
                                    ) {
                                        Icon(LinkpointIcons.World.TeleportZap, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_teleport))
                                    }
                                    if (onShareSlurl != null || onEditLandmark != null || onDeleteLandmark != null) {
                                        var menuExpanded by remember(lm.itemId) { mutableStateOf(false) }
                                        Box {
                                            ThemedIconButton(
                                                onClick = { menuExpanded = true },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("world_map_landmark_more_${lm.itemId}"),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.MoreVertical,
                                                    contentDescription = stringResource(
                                                        FeatureWorldToolsR.string.world_places_landmark_actions_cd,
                                                        lm.name,
                                                    ),
                                                    tint = contentCs.onSurfaceVariant,
                                                )
                                            }
                                            ThemedDropdownMenu(
                                                expanded = menuExpanded,
                                                onDismissRequest = { menuExpanded = false },
                                            ) {
                                                val canMutate = if (menuExpanded && (onEditLandmark != null || onDeleteLandmark != null)) {
                                                    canMutateLandmark(lm)
                                                } else {
                                                    false
                                                }
                                                if (onShareSlurl != null) {
                                                    ThemedDropdownMenuItem(
                                                        text = {
                                                            Text(stringResource(FeatureWorldToolsR.string.world_places_action_share_slurl))
                                                        },
                                                        leadingIcon = {
                                                            Icon(
                                                                imageVector = LinkpointIcons.Action.QrCode,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        },
                                                        onClick = {
                                                            menuExpanded = false
                                                            onShareSlurl(lm)
                                                        },
                                                        modifier = Modifier.testTag("world_map_landmark_action_share_${lm.itemId}"),
                                                    )
                                                }
                                                if (onEditLandmark != null) {
                                                    ThemedDropdownMenuItem(
                                                        text = {
                                                            Text(stringResource(FeatureWorldToolsR.string.world_places_action_edit))
                                                        },
                                                        leadingIcon = {
                                                            Icon(
                                                                imageVector = LinkpointIcons.Action.Edit,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        },
                                                        enabled = canMutate,
                                                        onClick = {
                                                            menuExpanded = false
                                                            onEditLandmark(lm)
                                                        },
                                                        modifier = Modifier.testTag("world_map_landmark_action_edit_${lm.itemId}"),
                                                    )
                                                }
                                                if (onDeleteLandmark != null) {
                                                    val stateTokens = rememberThemedControlStateTokens()
                                                    ThemedDropdownMenuItem(
                                                        text = {
                                                            Text(
                                                                text = stringResource(FeatureWorldToolsR.string.world_places_action_delete),
                                                                color = if (canMutate) contentCs.error else stateTokens.destructiveDisabledContentColor,
                                                            )
                                                        },
                                                        leadingIcon = {
                                                            Icon(
                                                                imageVector = LinkpointIcons.Action.Trash,
                                                                contentDescription = null,
                                                                tint = if (canMutate) contentCs.error else stateTokens.destructiveDisabledContentColor,
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        },
                                                        enabled = canMutate,
                                                        onClick = {
                                                            menuExpanded = false
                                                            onDeleteLandmark(lm)
                                                        },
                                                        modifier = Modifier.testTag("world_map_landmark_action_delete_${lm.itemId}"),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (idx < filtered.lastIndex) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            }
                        }
                    }
                }
            }
        }
    }
}
