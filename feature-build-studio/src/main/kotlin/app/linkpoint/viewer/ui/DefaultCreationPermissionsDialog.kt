package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.CreationPermissionCategory
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@StringRes
fun CreationPermissionCategory.labelRes(): Int = when (this) {
    CreationPermissionCategory.OBJECTS -> BuildStudioR.string.world_build_default_perms_category_objects
    CreationPermissionCategory.UPLOADS -> ViewerResourceBridge.stringResByName("world_build_default_perms_category_uploads", "Uploads")
    CreationPermissionCategory.SCRIPTS -> ViewerResourceBridge.stringResByName("world_build_default_perms_category_scripts", "Scripts")
    CreationPermissionCategory.NOTECARDS -> BuildStudioR.string.world_build_default_perms_category_notecards
    CreationPermissionCategory.GESTURES -> BuildStudioR.string.world_build_default_perms_category_gestures
    CreationPermissionCategory.WEARABLES -> BuildStudioR.string.world_build_default_perms_category_wearables
}

/**
 * Decoupled per-category Default Creation Permissions dialog matching the Build Studio
 * [BuildStudioGridOptionsDialog] pattern and Second Life `LLFloaterPermsDefault`.
 */
@Composable
fun DefaultCreationPermissionsDialog(
    permissions: DefaultCreationPermissions,
    onDismiss: () -> Unit,
    onSave: (DefaultCreationPermissions) -> Unit,
    modifier: Modifier = Modifier,
    initialCategory: CreationPermissionCategory = CreationPermissionCategory.OBJECTS,
) {
    var draft by remember(permissions) { mutableStateOf(permissions.sanitized()) }
    var selectedCategory by remember { mutableStateOf(initialCategory) }
    val activePerms = draft.forCategory(selectedCategory)

    fun updateActive(transform: (CategoryDefaultPermissions) -> CategoryDefaultPermissions) {
        draft = draft.withCategory(selectedCategory, transform(draft.forCategory(selectedCategory)))
    }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_default_perms_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
        showCloseButton = false,
        equalWidthButtons = true,
        headerActions = {
            ThemedButton(
                onClick = { draft = DefaultCreationPermissions.DEFAULT },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("default_perms_reset"),
            ) {
                Text(stringResource(BuildStudioR.string.world_build_default_perms_reset))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("default_perms_cancel"),
            ) {
                Text(viewerStringResource("action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onSave(draft.sanitized()) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("default_perms_save"),
            ) {
                Text(viewerStringResource("automation_save_button", "Save"))
            }
        },
    ) {
        val cs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val spacing = look.densityTokens.listSpacing

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("default_creation_permissions_dialog"),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            ThemedSegmentedSelector(
                options = CreationPermissionCategory.entries.map { category ->
                    ThemedSegmentedOption(
                        value = category,
                        label = stringResource(category.labelRes()),
                        testTag = "default_perms_category_${category.storageKey}",
                    )
                },
                selectedValue = selectedCategory,
                onSelect = { selectedCategory = it },
                compact = true,
                scrollable = true,
                containerTestTag = "default_perms_category_strip",
            )

            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = cs.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(look.densityTokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_default_perms_section_next_owner))

                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_default_perms_modify),
                        checked = activePerms.nextOwnerModify,
                        onCheckedChange = { checked -> updateActive { it.withNextOwnerModify(checked) } },
                        modifier = Modifier.testTag("default_perms_next_modify"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_default_perms_copy),
                        checked = activePerms.nextOwnerCopy,
                        onCheckedChange = { checked -> updateActive { it.withNextOwnerCopy(checked) } },
                        modifier = Modifier.testTag("default_perms_next_copy"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_default_perms_transfer),
                        checked = activePerms.nextOwnerTransfer,
                        onCheckedChange = { checked -> updateActive { it.withNextOwnerTransfer(checked) } },
                        modifier = Modifier.testTag("default_perms_next_transfer"),
                    )

                    Text(
                        text = stringResource(BuildStudioR.string.world_build_default_perms_next_owner_rule),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("default_perms_next_owner_rule"),
                    )

                    ThemedHorizontalDivider()

                    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_default_perms_section_sharing))

                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_default_perms_share_group),
                        checked = activePerms.shareWithGroup,
                        onCheckedChange = { checked -> updateActive { it.withShareWithGroup(checked) } },
                        modifier = Modifier.testTag("default_perms_share_group"),
                    )
                    ThemedSwitchRow(
                        title = stringResource(BuildStudioR.string.world_build_default_perms_everyone_copy),
                        checked = activePerms.allowEveryoneCopy,
                        onCheckedChange = { checked -> updateActive { it.withAllowEveryoneCopy(checked) } },
                        modifier = Modifier.testTag("default_perms_everyone_copy"),
                    )
                }
            }
        }
    }
}
