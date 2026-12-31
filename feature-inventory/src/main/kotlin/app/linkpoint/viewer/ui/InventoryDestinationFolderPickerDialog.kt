package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun InventoryDestinationFolderPickerDialog(
    title: String,
    inv: InventoryState,
    worldInput: WorldInputController,
    candidateFolders: List<InventoryFolder>,
    currentParentId: UUID? = null,
    disableCurrentParent: Boolean = false,
    filterTestTag: String,
    dialogTestTag: String? = null,
    errorMessage: String? = null,
    errorTestTag: String? = null,
    enabled: Boolean = true,
    statusNotice: String? = null,
    statusNoticeTestTag: String? = "inventory_mutation_gate_notice",
    onSelectFolder: (InventoryFolder) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val destinations = remember(inv, candidateFolders, searchQuery) {
        val q = searchQuery.trim()
        candidateFolders.filter { dest ->
            q.isEmpty() ||
                dest.name.contains(q, ignoreCase = true) ||
                inv.folderBreadcrumb(dest.id).contains(q, ignoreCase = true)
        }
    }
    val bodyHeaderReserve = 120.dp +
        (if (!errorMessage.isNullOrBlank()) 56.dp else 0.dp) +
        (if (!statusNotice.isNullOrBlank()) 32.dp else 0.dp)
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        modifier = if (dialogTestTag != null) Modifier.testTag(dialogTestTag) else Modifier,
        scrollableBody = false,
        compactBodyHeaderReserve = bodyHeaderReserve,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel"))) }
        },
    ) {
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isUnifiedScroll) {
                        Modifier
                    } else {
                        Modifier.adaptiveViewportMaxHeight(
                            viewportFraction = 0.65f,
                            minCapFloor = 200.dp,
                            maxHeight = 640.dp,
                            fallbackMaxHeight = 380.dp,
                        )
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!errorMessage.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = errorMessage,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (errorTestTag != null) it.testTag(errorTestTag) else it },
                )
            }
            if (!statusNotice.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = statusNotice,
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (statusNoticeTestTag != null) it.testTag(statusNoticeTestTag) else it },
                )
            }
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(FeatureInventoryR.string.social_info_filter_destination_folders)) },
                placeholder = { Text(stringResource(FeatureInventoryR.string.social_info_filter_destination_folders_2)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(worldInput)
                    .testTag(filterTestTag),
            )
            if (destinations.isEmpty()) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureInventoryR.string.social_info_no_matching_destination_folders),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                )
            } else {
                CompactChromeAdaptiveList(
                    items = destinations,
                    key = { it.id },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isUnifiedScroll) Modifier else Modifier.weight(1f, fill = false)),
                ) { dest ->
                    val isCurrentParent = currentParentId != null && dest.id == currentParentId
                    SafeListItem(
                        headlineContent = {
                            Text(
                                text = dest.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_info_my_inventory", "My Inventory")) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = if (isCurrentParent) {
                                    stringResource(
                                        FeatureInventoryR.string.social_info_breadcrumb_current_folder,
                                        inv.folderBreadcrumb(dest.id),
                                    )
                                } else {
                                    inv.folderBreadcrumb(dest.id)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingContent = {
                            Icon(LinkpointIcons.Inventory.Folder, contentDescription = stringResource(ViewerResourceBridge.stringResByName("notecard_asset_type_folder", "Folder")))
                        },
                        modifier = if (isCurrentParent && disableCurrentParent) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.fillMaxWidth()
                                .themedEnabledState(enabled)
                        },
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            if (!enabled) return@SafeListItem
                            onSelectFolder(dest)
                        },
                    )
                }
            }
        }
    }
}
