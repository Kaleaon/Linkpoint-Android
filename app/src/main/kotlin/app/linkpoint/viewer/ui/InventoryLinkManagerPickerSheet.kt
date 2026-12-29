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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.UUID

internal enum class LinkManagerPickerMode {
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
internal fun LinkManagerItemPickerSheet(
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
    val cs = MaterialTheme.colorScheme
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
        modifier = Modifier.testTag("link_manager_item_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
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
                    color = cs.onSurface,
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
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.link_manager_close_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            ThemedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.link_manager_picker_search_hint)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("link_manager_picker_search"),
            )

            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            val renderUnifiedNonLazy = unifiedScroll && scanResult.items.size <= LINK_MANAGER_UNIFIED_NON_LAZY_LIMIT
            val renderCapNotice: @Composable () -> Unit = {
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
                            tint = cs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.link_manager_picker_cap_notice,
                                scanResult.totalMatchCount,
                                scanResult.items.size,
                                scanResult.totalMatchCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                        )
                    }
                }
            }
            val renderPickerRow: @Composable (InventoryItem, String) -> Unit = { item, breadcrumb ->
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
                            tint = cs.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = breadcrumb,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (renderUnifiedNonLazy) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.compactCardStackSpacing),
                ) {
                    if (scanResult.items.isEmpty()) {
                        EmptyStateNote(text = stringResource(R.string.link_manager_picker_empty))
                    } else {
                        if (scanResult.totalMatchCount > PICKER_MAX_RESULTS) {
                            renderCapNotice()
                        }
                        scanResult.items.forEach { (item, breadcrumb) ->
                            key(item.id) {
                                renderPickerRow(item, breadcrumb)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = (if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f, fill = false))
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.compactCardStackSpacing),
                ) {
                    if (scanResult.items.isEmpty()) {
                        item(key = "picker_empty") {
                            EmptyStateNote(text = stringResource(R.string.link_manager_picker_empty))
                        }
                    } else {
                        if (scanResult.totalMatchCount > PICKER_MAX_RESULTS) {
                            item(key = "picker_cap_notice") {
                                renderCapNotice()
                            }
                        }
                        items(items = scanResult.items, key = { it.first.id }) { (item, breadcrumb) ->
                            renderPickerRow(item, breadcrumb)
                        }
                    }
                }
            }
        }
    }
}
