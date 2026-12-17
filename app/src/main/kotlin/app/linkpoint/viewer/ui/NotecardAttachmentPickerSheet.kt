package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/** Eligibility evaluation for attaching an inventory item to a notecard. */
internal data class NotecardAttachCandidateEvaluation(
    val canAttach: Boolean,
    val blockedReason: String?,
)

/**
 * Pure, JVM-testable filtering and validation logic for [NotecardAttachmentPickerSheet].
 */
internal object NotecardAttachmentPickerLogic {
    /** Resolves direct child folders and direct items inside [currentFolderId] without scanning other folders. */
    fun browseFolderEntries(
        state: InventoryState,
        currentFolderId: UUID,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = InventoryVisibleEntries(
        isGlobalSearch = false,
        folders = InventoryActionLogic.directChildren(state, currentFolderId, locale),
        items = state.items[currentFolderId].orEmpty()
            .sortedWith(InventoryActionLogic.itemNameComparator(locale = locale)),
    )

    fun filterEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        return if (trimmed.isEmpty()) {
            browseFolderEntries(state, currentFolderId, locale = locale)
        } else {
            val matchingFolders = ArrayList<InventoryFolder>()
            for (folder in state.folders.values) {
                if (folder.id != state.rootId && folder.name.contains(trimmed, ignoreCase = true)) {
                    val _ = matchingFolders.add(folder)
                }
            }
            if (matchingFolders.size > 1) {
                matchingFolders.sortWith(InventoryActionLogic.folderNameComparator(locale = locale))
            }

            val matchingItems = ArrayList<InventoryItem>()
            for (folderItems in state.items.values) {
                for (i in 0 until folderItems.size) {
                    val item = folderItems[i]
                    if (item.name.contains(trimmed, ignoreCase = true) ||
                        item.description.contains(trimmed, ignoreCase = true)
                    ) {
                        val _ = matchingItems.add(item)
                    }
                }
            }
            if (matchingItems.size > 1) {
                matchingItems.sortWith(InventoryActionLogic.itemNameComparator(locale = locale))
            }

            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = matchingFolders,
                items = matchingItems,
            )
        }
    }

    /** Runs [filterEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun filterEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries = withContext(dispatcher) {
        filterEntries(
            state = state,
            currentFolderId = currentFolderId,
            query = query,
            locale = locale,
        )
    }

    fun evaluateItem(
        state: InventoryState,
        item: InventoryItem,
    ): NotecardAttachCandidateEvaluation {
        val blockedReason = NotecardParser.embedEligibilityError(state, item)
        return NotecardAttachCandidateEvaluation(
            canAttach = blockedReason == null,
            blockedReason = blockedReason,
        )
    }
}

/**
 * Searchable modal bottom sheet backed by `session.inventory` for selecting copyable and
 * transferable inventory items to embed into a notecard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotecardAttachmentPickerSheet(
    host: ViewerHost,
    onSelectItem: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsState()
    val crawlProgress by session.inventoryCrawlProgress.collectAsState()
    val title = stringResource(R.string.notecard_attach_picker_title)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
        onClose = onDismiss,
        closeTestTag = "notecard_attach_picker_close_button",
        closeContentDescription = stringResource(R.string.notecard_close_cd),
        scrollableBody = false,
        modifier = modifier.testTag("notecard_attach_picker_sheet"),
    ) {
        NotecardAttachmentPickerSheetContent(
            inv = inv,
            onFetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            onSelectItem = { item ->
                onSelectItem(item)
                onDismiss()
            },
            isCrawling = crawlProgress.isCrawling,
            searchFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
        )
    }
}

@Composable
internal fun NotecardAttachmentPickerSheetContent(
    inv: InventoryState,
    onFetchFolder: suspend (UUID) -> Unit,
    onSelectItem: (InventoryItem) -> Unit,
    modifier: Modifier = Modifier,
    isCrawling: Boolean = false,
    searchFieldModifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val rootId = inv.rootId

    var currentFolderId by remember(rootId) { mutableStateOf(rootId) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(currentFolderId) {
        val folderId = currentFolderId ?: return@LaunchedEffect
        if (folderId !in inv.loaded) {
            try {
                onFetchFolder(folderId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep showing cached entries if fetch fails.
            }
        }
    }

    val activeFolderId = currentFolderId ?: rootId
    val trimmedQuery = searchQuery.trim()
    val isBlankQuery = trimmedQuery.isEmpty()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val browseVisible = remember(inv, activeFolderId, isBlankQuery, activeLocaleTags, defaultLocale) {
        if (!isBlankQuery || activeFolderId == null) {
            InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())
        } else {
            NotecardAttachmentPickerLogic.browseFolderEntries(inv, activeFolderId, locale = defaultLocale)
        }
    }
    var asyncVisible by remember { mutableStateOf<InventoryVisibleEntries?>(null) }
    var lastAsyncQuery by remember { mutableStateOf(trimmedQuery) }
    LaunchedEffect(inv, activeFolderId, trimmedQuery, isCrawling, activeLocaleTags, defaultLocale) {
        if (trimmedQuery.isEmpty() || activeFolderId == null) {
            asyncVisible = null
            lastAsyncQuery = ""
            return@LaunchedEffect
        }
        val queryChanged = trimmedQuery != lastAsyncQuery
        lastAsyncQuery = trimmedQuery
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = isCrawling,
            hasPreviousResult = asyncVisible != null,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        asyncVisible = NotecardAttachmentPickerLogic.filterEntriesOffMainThread(
            state = inv,
            currentFolderId = activeFolderId,
            query = trimmedQuery,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
    }
    val visible = if (isBlankQuery) {
        browseVisible
    } else {
        asyncVisible ?: InventoryVisibleEntries(
            isGlobalSearch = true,
            folders = emptyList(),
            items = emptyList(),
        )
    }
    val currentFolder = activeFolderId?.let { inv.folders[it] }
    val canNavigateUp = !visible.isGlobalSearch &&
        activeFolderId != null &&
        activeFolderId != rootId &&
        currentFolder != null &&
        currentFolder.parentId in inv.folders

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp, max = 540.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ThemedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text(stringResource(R.string.notecard_attach_picker_search_label)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = searchFieldModifier
                .fillMaxWidth()
                .testTag("notecard_attach_picker_search"),
        )

        if (!visible.isGlobalSearch && currentFolder != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canNavigateUp) {
                    ThemedIconButton(
                        onClick = { currentFolderId = currentFolder.parentId },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("notecard_attach_picker_up_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.notecard_attach_picker_back_cd),
                        )
                    }
                }
                Text(
                    text = currentFolder.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        HorizontalDivider(color = cs.outlineVariant)

        if (visible.folders.isEmpty() && visible.items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (visible.isGlobalSearch) {
                            R.string.notecard_attach_picker_no_matches
                        } else {
                            R.string.notecard_attach_picker_empty
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("notecard_attach_picker_empty_state"),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible.folders, key = { "folder_${it.id}" }) { folder ->
                    Surface(
                        shape = look.cardShape,
                        color = cs.surfaceContainerLow,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clickable(role = Role.Button) {
                                currentFolderId = folder.id
                                searchQuery = ""
                            }
                            .testTag("notecard_attach_picker_folder_${folder.id}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Folder,
                                contentDescription = null,
                                tint = cs.primary,
                            )
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                items(visible.items, key = { "item_${it.id}" }) { item ->
                    val eval = remember(inv, item) {
                        NotecardAttachmentPickerLogic.evaluateItem(inv, item)
                    }
                    Surface(
                        shape = look.cardShape,
                        color = if (eval.canAttach) cs.surfaceContainerLow else cs.surfaceContainerLowest,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("notecard_attach_picker_row_${item.id}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = NotecardReaderLogic.iconForAssetType(item.assetType),
                                contentDescription = null,
                                tint = if (eval.canAttach) cs.onSurfaceVariant else cs.outline,
                                modifier = Modifier.size(22.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (eval.canAttach) cs.onSurface else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = eval.blockedReason ?: item.permissionSummary(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (eval.blockedReason != null) cs.error else cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("notecard_attach_picker_reason_${item.id}"),
                                )
                            }
                            ThemedButton(
                                onClick = { onSelectItem(item) },
                                enabled = eval.canAttach,
                                // Emphasis is constant; enabled=canAttach already
                                // conveys attachability (disabled styling + semantics).
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("notecard_attach_picker_item_${item.id}"),
                            ) {
                                Text(stringResource(R.string.notecard_attach_picker_attach))
                            }
                        }
                    }
                }
            }
        }
    }
}
