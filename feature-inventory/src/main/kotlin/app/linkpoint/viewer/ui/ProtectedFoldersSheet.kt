package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import java.util.Locale
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Material 3 modal bottom sheet listing all user-protected personal inventory folders for the
 * active account, with live name/path filtering, tap-to-open navigation, and immediate Unprotect.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProtectedFoldersSheet(
    inv: InventoryState,
    onOpenFolder: (InventoryFolder) -> Unit,
    onUnprotectFolder: (InventoryFolder) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    var query by rememberSaveable { mutableStateOf("") }
    val folderFallback = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_folder_fallback", "Folder"))
    val allProtected = remember(inv, activeLocaleTags, activeLocale, folderFallback) {
        InventoryActionLogic.filterProtectedFolders(
            inv,
            query = "",
            locale = activeLocale,
            folderFallback = folderFallback,
        )
    }
    val filteredEntries = remember(inv, query, activeLocaleTags, activeLocale, folderFallback) {
        if (query.isBlank()) {
            allProtected
        } else {
            InventoryActionLogic.filterProtectedFolders(
                inv,
                query = query,
                locale = activeLocale,
                folderFallback = folderFallback,
            )
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(ViewerResourceBridge.stringResByName("inventory_protected_folders_title", "Protected Folders")),
        sheetState = sheetState,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        compactBodyHeaderReserve = 220.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        delegateHeaderFocus = true,
        modifier = Modifier.testTag("protected_folders_sheet"),
    ) {
        ProtectedFoldersSheetContent(
            entries = filteredEntries,
            totalProtectedCount = allProtected.size,
            query = query,
            onQueryChange = { query = it },
            onOpenFolder = onOpenFolder,
            onUnprotectFolder = onUnprotectFolder,
            onDismiss = onDismiss,
        )
    }
}

@Composable
fun ProtectedFoldersSheetContent(
    entries: List<InventoryActionLogic.ProtectedFolderEntry>,
    totalProtectedCount: Int,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenFolder: (InventoryFolder) -> Unit,
    onUnprotectFolder: (InventoryFolder) -> Unit,
    onDismiss: () -> Unit,
) {
    val headerFocusRequester = LocalPanelHeaderFocusRequester.current
    val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
    val parentUnifiedScroll = LocalCompactChromeUnifiedScroll.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availableMaxHeight = maxHeight
        val useUnifiedScroll =
            parentUnifiedScroll ||
                (constraints.hasBoundedHeight && availableMaxHeight < 260.dp * currentEffectiveFontScale().coerceAtLeast(1f))
        // Reserve header + search + helper caption space so the weighted list
        // cannot push the caption below the fold at compact heights.
        val listMaxHeight = if (constraints.hasBoundedHeight) {
            minOf(360.dp, (availableMaxHeight - 220.dp).coerceAtLeast(48.dp))
        } else {
            360.dp
        }
        val containerModifier = if (useUnifiedScroll && !parentUnifiedScroll) {
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }
        Column(
            modifier = containerModifier
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
        ) {
            // Sheet header: title, dynamic count subtitle, close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = LocalLinkpointDensity.current.cardPadding),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("inventory_protected_folders_title", "Protected Folders")),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = if (headerFocusRequester != null) {
                            Modifier.linkpointFocusableHeader(headerFocusRequester)
                        } else {
                            Modifier.linkpointHeading()
                        },
                    )
                    Text(
                        text = pluralStringResource(
                            FeatureInventoryR.plurals.inventory_protected_folders_count,
                            entries.size,
                            entries.size,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .testTag("protected_folders_count"),
                    )
                }
                ThemedIconButton(
                    onClick = {
                        emitModalCloseAudio?.invoke()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("protected_folders_close"),
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folders_close_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Filter search field
            ThemedSearchTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                accessibilityLabel = stringResource(FeatureInventoryR.string.inventory_protected_folders_search_placeholder),
                placeholder = {
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_protected_folders_search_placeholder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("protected_folders_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_share_clear_search_cd", "Clear search")),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = LocalLinkpointDensity.current.cardPadding)
                    .testTag("protected_folders_search_input"),
            )

            // Protected folders list or empty state
            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.controlHorizontalPadding + LocalLinkpointDensity.current.listSpacing, horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .testTag("protected_folders_empty_state"),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (totalProtectedCount == 0) {
                                FeatureInventoryR.string.inventory_protected_folders_empty
                            } else {
                                FeatureInventoryR.string.inventory_protected_folders_empty_search
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (useUnifiedScroll) {
                                Modifier
                            } else {
                                Modifier.weight(1f, fill = false)
                            },
                        )
                        .viewportBoundedHeightIn(
                            availableMaxHeight = availableMaxHeight,
                            maxHeight = if (useUnifiedScroll) 360.dp else listMaxHeight,
                        )
                        .testTag("protected_folders_list"),
                ) {
                    itemsIndexed(
                        items = entries,
                        key = { _, entry -> entry.folder.id },
                    ) { index, entry ->
                        if (index > 0) {
                            ThemedHorizontalDivider()
                        }
                        ProtectedFolderRow(
                            entry = entry,
                            onOpen = { onOpenFolder(entry.folder) },
                            onUnprotect = { onUnprotectFolder(entry.folder) },
                        )
                    }
                }
            }

            Spacer(Modifier.size(LocalLinkpointDensity.current.sectionSpacing))

            // Bottom helper caption
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_protected_folders_helper),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("protected_folders_helper_caption"),
            )
        }
    }
}

@Composable
private fun ProtectedFolderRow(
    entry: InventoryActionLogic.ProtectedFolderEntry,
    onOpen: () -> Unit,
    onUnprotect: () -> Unit,
) {
    val unprotectCd = stringResource(
        FeatureInventoryR.string.inventory_protected_folders_unprotect_cd,
        LocaleFormatters.isolateBidi(entry.folder.name),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onOpen)
            .padding(vertical = LocalLinkpointDensity.current.rowVerticalPadding)
            .testTag("protected_folder_row_${entry.folder.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = LocalLinkpointLook.current.cardShape,
            modifier = Modifier.size(40.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
        ) {
            Text(
                text = entry.folder.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.parentPath.isNotBlank()) {
                Text(
                    text = entry.parentPath,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ThemedButton(
            onClick = onUnprotect,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = unprotectCd }
                .testTag("protected_folder_unprotect_${entry.folder.id}"),
        ) {
            Text(
                text = stringResource(FeatureInventoryR.string.inventory_protected_folders_unprotect),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
