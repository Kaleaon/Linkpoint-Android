package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
internal fun InventoryDestinationFolderPickerDialog(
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
            ) { Text(stringResource(R.string.action_cancel)) }
        },
    ) {
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (isUnifiedScroll) Modifier else Modifier.heightIn(max = 380.dp)),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!errorMessage.isNullOrBlank()) {
                val errorColors = MaterialTheme.colorScheme.opaqueContainerColors(ContainerTone.ERROR)
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = errorColors.container,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointAssertiveAlert()
                        .let { if (errorTestTag != null) it.testTag(errorTestTag) else it },
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = errorColors.content,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                    )
                }
            }
            if (!statusNotice.isNullOrBlank()) {
                Text(
                    text = statusNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .let { if (statusNoticeTestTag != null) it.testTag(statusNoticeTestTag) else it },
                )
            }
            ThemedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.social_info_filter_destination_folders)) },
                placeholder = { Text(stringResource(R.string.social_info_filter_destination_folders_2)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(worldInput)
                    .testTag(filterTestTag),
            )
            if (destinations.isEmpty()) {
                Text(
                    text = stringResource(R.string.social_info_no_matching_destination_folders),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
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
                                text = dest.name.ifBlank { stringResource(R.string.social_info_my_inventory) },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = if (isCurrentParent) {
                                    stringResource(
                                        R.string.social_info_breadcrumb_current_folder,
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
                            Icon(LinkpointIcons.Inventory.Folder, contentDescription = stringResource(R.string.notecard_asset_type_folder))
                        },
                        modifier = if (isCurrentParent && disableCurrentParent) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .themedEnabledState(enabled)
                                .audioClickable(enabled = enabled, role = Role.Button) {
                                    if (!enabled) return@audioClickable
                                    onSelectFolder(dest)
                                }
                        },
                    )
                }
            }
        }
    }
}
