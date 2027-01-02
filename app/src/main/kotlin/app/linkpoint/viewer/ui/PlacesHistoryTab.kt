package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun ColumnScope.PlacesHistoryTabContent(
    host: ViewerHost,
    recentLocations: List<TeleportHistoryEntry>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    historySearchQuery: String,
    onHistorySearchQueryChange: (String) -> Unit,
    historySections: List<HistoryDateSection>,
    canLocationTeleport: Boolean,
    canSaveHere: Boolean,
    onDismiss: () -> Unit,
    onCopyHistorySlurl: (TeleportHistoryEntry) -> Unit,
    onSaveHistoryAsLandmark: (TeleportHistoryEntry) -> Unit,
    onShareHistoryQr: (label: String, slurl: String) -> Unit,
    headerContent: @Composable () -> Unit,
    onAddHistoryToTour: (TeleportHistoryEntry) -> Unit = {},
    hideLocation: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    LazyColumn(
        modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
            .fillMaxWidth()
            .testTag("places_history_list"),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        item(key = "places_history_quick_header") {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = headerExtraBottomSpace)) {
                headerContent()
            }
        }
        if (hideLocation) {
            item(key = "places_history_hidden") {
                LinkpointStateBlock(
                    message = stringResource(FeatureWorldToolsR.string.shell_topbar_parcel_location_hidden_note),
                    scrollable = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("places_history_hidden_state"),
                )
            }
        } else {
            item(key = "places_history_search") {
                ThemedSearchTextField(
                    value = historySearchQuery,
                    onValueChange = onHistorySearchQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = headerExtraBottomSpace)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("places_history_search"),
                    accessibilityLabel = stringResource(R.string.world_teleport_history_search_cd),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.shell_teleport_history_dropd_search_region_or_coords),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        if (historySearchQuery.isNotEmpty()) {
                            ThemedIconButton(
                                onClick = { onHistorySearchQueryChange("") },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("places_history_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.ClearInput,
                                    contentDescription = stringResource(R.string.world_tp_history_clear_search_cd),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    },
                    singleLine = true,
                )
            }
            if (recentLocations.isEmpty()) {
                item(key = "places_history_empty") {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_empty_history),
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("places_history_empty_state"),
                    )
                }
            } else if (historySections.isEmpty()) {
                item(key = "places_history_empty_filter") {
                    LinkpointStateBlock(
                        message = stringResource(R.string.world_places_history_empty_filter),
                        actionLabel = stringResource(R.string.world_places_clear_search),
                        onAction = { onHistorySearchQueryChange("") },
                        scrollable = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("places_history_empty_state"),
                    )
                }
            } else {
                historySections.forEach { section ->
                    item(key = "history_header_${section.bucket.name}") {
                        val headerLabel = when (section.bucket) {
                            HistoryDateBucket.TODAY -> stringResource(R.string.world_places_history_section_today)
                            HistoryDateBucket.YESTERDAY -> stringResource(R.string.world_places_history_section_yesterday)
                            HistoryDateBucket.EARLIER -> stringResource(R.string.world_places_history_section_earlier)
                        }
                        ThemedSectionTitle(
                            title = headerLabel,
                            fillMaxWidth = true,
                            modifier = Modifier
                                .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp, start = LocalLinkpointDensity.current.microSpacing)
                                .testTag("places_history_section_${section.bucket.name.lowercase()}"),
                        )
                    }
                    items(
                        items = section.entries,
                        key = { "${it.regionName}_${it.x}_${it.y}_${it.z}_${it.timestampMs}" },
                    ) { entry ->
                        PlacesHistoryRow(
                            entry = entry,
                            canTeleport = canLocationTeleport,
                            canSaveLandmark = canSaveHere,
                            regionHealth = placesHistoryRegionHealth(entry, mapBlocks, mapBlocksFetchedAtMs),
                            onTeleport = {
                                if (canLocationTeleport) {
                                    host.teleportToHistoryLocation(entry)
                                    onDismiss()
                                }
                            },
                            onCopySlurl = {
                                if (!hideLocation) {
                                    onCopyHistorySlurl(entry)
                                }
                            },
                            onSaveAsLandmark = {
                                if (!hideLocation) {
                                    onSaveHistoryAsLandmark(entry)
                                }
                            },
                            onPreviewOnMap = {
                                if (!hideLocation) {
                                    host.previewRegionOnMap(entry.regionName)
                                }
                            },
                            onShowQr = {
                                if (!hideLocation) {
                                    val sx = entry.x.toInt()
                                    val sy = entry.y.toInt()
                                    val sz = entry.z.toInt()
                                    val slurl = PairingPayloadCodec.encodeSlurl(entry.regionName, sx, sy, sz)
                                    if (slurl != null) {
                                        onShareHistoryQr("${entry.regionName} ($sx, $sy, $sz)", slurl)
                                    }
                                }
                            },
                            onAddToTour = {
                                if (!hideLocation) {
                                    onAddHistoryToTour(entry)
                                }
                            },
                        )
                    }
                }
                item(key = "places_clear_history") {
                    val ctx = LocalContext.current
                    val snack = LocalSnackbarHostState.current
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        ThemedButton(
                            onClick = {
                                if (snack != null) {
                                    clearRecentTeleportHistoryWithUndo(host, ctx, snack)
                                } else {
                                    host.clearRecentTeleportLocations()
                                }
                            },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("places_clear_history"),
                        ) {
                            Text(stringResource(R.string.world_places_clear_history))
                        }
                    }
                }
            }
        }
    }
}
