package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OfflineLandmarksTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    onConnectAndTeleport: (OfflineLandmarkItem) -> Unit,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val slurlCopiedMsg = stringResource(R.string.offline_hub_landmarks_slurl_copied)

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var statusMessage by remember(account.canonicalScope) { mutableStateOf<String?>(null) }
    val listState = key(account.canonicalScope) { rememberLazyListState() }

    val loadedData by produceState<Pair<List<OfflineLandmarkItem>, List<OfflineLandmarkItem>>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = account.gridKey,
        key3 = account.residentName,
    ) {
        value = withContext(Dispatchers.IO) {
            val favs = host.prefs
                .loadCachedFavoriteLandmarks(account.gridKey, account.residentName)
                .mapNotNull(OfflineCompanionHubLogic::favoriteToOfflineItem)
            val recents = host.prefs
                .loadRecentTeleportLocations(account.gridKey)
                .mapNotNull(OfflineCompanionHubLogic::recentToOfflineItem)
            favs to recents
        }
    }

    val favorites = remember(loadedData, searchQuery) {
        OfflineCompanionHubLogic.filterLandmarks(loadedData?.first.orEmpty(), searchQuery)
    }
    val recents = remember(loadedData, searchQuery) {
        OfflineCompanionHubLogic.filterLandmarks(loadedData?.second.orEmpty(), searchQuery)
    }
    val totalUnfiltered = (loadedData?.first?.size ?: 0) + (loadedData?.second?.size ?: 0)
    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { listState.requestScrollToItem(0) },
    )

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.offline_hub_landmarks_search_label)) },
                placeholder = { Text(stringResource(R.string.offline_hub_landmarks_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_landmarks_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.offline_hub_landmarks_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_landmarks_search_input"),
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus(msg)
                        .testTag("offline_hub_landmarks_status"),
                )
            }
        }
    }

    val landmarkItems: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        if (favorites.isNotEmpty()) {
            item(key = "favorites_header") {
                ThemedSectionTitle(
                    title = stringResource(R.string.offline_hub_landmarks_favorites_header),
                    fillMaxWidth = true,
                    modifier = Modifier
                        .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = headerExtraBottomSpace)
                        .testTag("offline_hub_favorites_header"),
                )
            }
            items(
                items = favorites,
                key = { item -> "fav_${item.title}_${item.startLocationUri}" },
            ) { item ->
                OfflineLandmarkCard(
                    item = item,
                    onCopySlurl = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLURL", item.slurl).toClipEntry(),
                            )
                            statusMessage = slurlCopiedMsg
                        }
                    },
                    onConnectAndTeleport = { onConnectAndTeleport(item) },
                    testTagPrefix = "offline_hub_favorite_${item.regionName}",
                )
            }
        }
        if (recents.isNotEmpty()) {
            item(key = "recents_header") {
                ThemedSectionTitle(
                    title = stringResource(R.string.offline_hub_landmarks_recents_header),
                    fillMaxWidth = true,
                    colorOverride = cs.secondary,
                    modifier = Modifier
                        .padding(
                            top = LocalLinkpointDensity.current.menuItemVerticalPadding,
                            bottom = headerExtraBottomSpace,
                        )
                        .testTag("offline_hub_recents_header"),
                )
            }
            items(
                items = recents,
                key = { item -> "recent_${item.startLocationUri}" },
            ) { item ->
                OfflineLandmarkCard(
                    item = item,
                    onCopySlurl = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLURL", item.slurl).toClipEntry(),
                            )
                            statusMessage = slurlCopiedMsg
                        }
                    },
                    onConnectAndTeleport = { onConnectAndTeleport(item) },
                    testTagPrefix = "offline_hub_recent_${item.regionName}",
                )
            }
        }
    }

    val latestControlsContent by rememberUpdatedState(controlsContent)
    val controlsFocusController = rememberMovableFocusController(useUnifiedScroll)
    val currentControlsFocusController = rememberUpdatedState(controlsFocusController)
    val movableControlsContent = remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentControlsFocusController.value)) {
                latestControlsContent()
            }
        }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_landmarks_tab"),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_hub_landmarks_list"),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
            ) {
                if (hubHeaderContent != null) {
                    item(key = "offline_hub_header") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                        ) {
                            hubHeaderContent()
                        }
                    }
                }
                item(key = "offline_hub_landmarks_controls") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = headerExtraBottomSpace),
                    ) {
                        movableControlsContent()
                    }
                }
                if (loadedData == null) {
                    item(key = "offline_hub_landmarks_loading") {
                        SkeletonCardList(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                        )
                    }
                } else if (favorites.isEmpty() && recents.isEmpty()) {
                    item(key = "offline_hub_landmarks_empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                )
                                .testTag("offline_hub_landmarks_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (totalUnfiltered == 0) {
                                        R.string.offline_hub_landmarks_empty
                                    } else {
                                        R.string.offline_hub_landmarks_empty_search
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    landmarkItems()
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_landmarks_tab"),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            movableControlsContent()

            if (loadedData == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.TopStart,
                ) {
                    SkeletonCardList(modifier = Modifier.fillMaxWidth())
                }
            } else if (favorites.isEmpty() && recents.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("offline_hub_landmarks_empty"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (totalUnfiltered == 0) {
                                R.string.offline_hub_landmarks_empty
                            } else {
                                R.string.offline_hub_landmarks_empty_search
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("offline_hub_landmarks_list"),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                    content = landmarkItems,
                )
            }
        }
    }
}

@Composable
private fun OfflineLandmarkCard(
    item: OfflineLandmarkItem,
    onCopySlurl: () -> Unit,
    onConnectAndTeleport: () -> Unit,
    testTagPrefix: String,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = if (item.isFavorite) LinkpointIcons.Action.Favorite else LinkpointIcons.Nav.History,
                    contentDescription = null,
                    tint = if (item.isFavorite) contentCs.tertiary else contentCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.coordinatesLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.offline_hub_landmarks_copy_slurl),
                        onClick = onCopySlurl,
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.Action.Copy,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                        testTag = "${testTagPrefix}_copy_slurl",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.offline_hub_landmarks_connect_teleport),
                        onClick = onConnectAndTeleport,
                        variant = ThemedButtonVariant.PRIMARY,
                        icon = LinkpointIcons.System.Login,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                        testTag = "${testTagPrefix}_connect_teleport",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
        }
    }
}
