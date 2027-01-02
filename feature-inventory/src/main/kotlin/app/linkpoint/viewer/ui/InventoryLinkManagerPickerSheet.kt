package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

enum class LinkManagerPickerMode {
    SOURCE,
    REPLACEMENT,
}

private data class PickerScanResult(
    val items: List<Pair<InventoryItem, String>> = emptyList(),
    val totalMatchCount: Int = 0,
)

private const val PICKER_MAX_RESULTS: Int = 200

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkManagerItemPickerSheet(
    inv: InventoryState,
    title: String,
    allowLinks: Boolean,
    allowFolderLinks: Boolean = allowLinks,
    allowLibraryItems: Boolean = true,
    excludeItemId: UUID?,
    scanDispatcher: CoroutineDispatcher,
    onSelect: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }
    var scanResult by remember { mutableStateOf(PickerScanResult()) }

    LaunchedEffect(inv, query, allowLinks, allowFolderLinks, allowLibraryItems, excludeItemId) {
        val q = query.trim().lowercase()
        scanResult = withContext(scanDispatcher) {
            val matched = ArrayList<InventoryItem>()
            val seenItemIds = HashSet<UUID>()
            for ((_, items) in inv.items) {
                for (item in items) {
                    if (!allowLibraryItems) {
                        if (!inv.canCreateLinkTo(item)) continue
                    } else {
                        if (!allowLinks && item.isLink) continue
                        if (!allowFolderLinks && item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER) continue
                        if (inv.isItemInTrash(item) || inv.isItemInCurrentOutfit(item)) continue
                    }
                    if (excludeItemId != null && item.id == excludeItemId) continue
                    if (q.isNotEmpty() && !item.name.lowercase().contains(q)) continue
                    if (!seenItemIds.add(item.id)) continue
                    matched += item
                }
            }
            val nameComparator = LocaleFormatters.stringComparator()
            matched.sortWith(
                compareBy(nameComparator) { item: InventoryItem -> item.name }
                    .thenBy { it.id.toString() },
            )
            val totalMatches = matched.size
            val breadcrumbCache = HashMap<UUID, String>()
            val topItems = matched.take(PICKER_MAX_RESULTS).map { item ->
                val crumb = breadcrumbCache.getOrPut(item.parentId) {
                    InventoryLinkScanner.folderBreadcrumb(inv, item.parentId)
                }
                item to crumb
            }
            PickerScanResult(items = topItems, totalMatchCount = totalMatches)
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = title,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 160.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        modifier = Modifier.testTag("link_manager_item_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                ThemedIconButton(
                    onClick = {
                        emitModalCloseAudio?.invoke()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("link_manager_picker_close"),
                    // ui-audio-quiet: closing link manager sheet emits modal close transition audio
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.link_manager_close_cd),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }

            ThemedSearchTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(FeatureInventoryR.string.link_manager_picker_search_hint)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_manager_picker_search"),
            )

            val pickerCardSpacing = LocalLinkpointLook.current.compactCardStackSpacing
            val capNotice: @Composable () -> Unit = {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics(mergeDescendants = true) {}
                        .linkpointPoliteStatus()
                        .testTag("link_manager_picker_cap_notice"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Info,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("link_manager_picker_cap_notice", "Showing the first %1\$d of %2\$d matching item. Refine your search to narrow results.", "Showing the first %1\$d of %2\$d matching items. Refine your search to narrow results."),
                                scanResult.totalMatchCount,
                                scanResult.items.size,
                                scanResult.totalMatchCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurface,
                        )
                    }
                }
            }
            val pickerItemRow: @Composable (Pair<InventoryItem, String>) -> Unit = { (item, breadcrumb) ->
                ThemedCard(
                    onClick = { onSelect(item) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("link_manager_picker_item_${item.id}"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Object,
                            contentDescription = null,
                            tint = contentCs.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = breadcrumb,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            val latestCapNotice by rememberUpdatedState(capNotice)
            val movableCapNotice = remember {
                movableContentOf { latestCapNotice() }
            }
            val latestEmptyState by rememberUpdatedState<@Composable () -> Unit> {
                EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_picker_empty))
            }
            val movableEmptyState = remember {
                movableContentOf { latestEmptyState() }
            }

            if (unifiedScroll && scanResult.items.size <= LINK_MANAGER_UNIFIED_NON_LAZY_CAP) {
                if (scanResult.items.isNotEmpty() && scanResult.totalMatchCount > PICKER_MAX_RESULTS) {
                    movableCapNotice()
                }
                CompactChromeAdaptiveList(
                    items = scanResult.items,
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(pickerCardSpacing),
                    key = { it.first.id },
                    emptyContent = { movableEmptyState() },
                    itemContent = pickerItemRow,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (unifiedScroll) {
                                Modifier.heightIn(
                                    min = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MIN_HEIGHT,
                                    max = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MAX_HEIGHT,
                                )
                            } else {
                                Modifier.weight(1f, fill = false)
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(pickerCardSpacing),
                ) {
                    if (scanResult.items.isEmpty()) {
                        item(key = "picker_empty") {
                            movableEmptyState()
                        }
                    } else {
                        if (scanResult.totalMatchCount > PICKER_MAX_RESULTS) {
                            item(key = "picker_cap_notice") {
                                movableCapNotice()
                            }
                        }
                        items(items = scanResult.items, key = { it.first.id }) { entry ->
                            pickerItemRow(entry)
                        }
                    }
                }
            }
        }
    }
}
