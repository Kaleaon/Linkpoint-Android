package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryCreateMenuBottomSheet(
    folderId: UUID,
    folderName: String,
    initialPage: InventoryCreateMenuPage,
    onDismiss: () -> Unit,
    onNewFolder: (UUID) -> Unit,
    onNewNotecard: (UUID) -> Unit,
    onNewScript: (UUID) -> Unit,
    onCreateWearable: (UUID, WearableType) -> Unit,
    onUploadLocalAsset: (UUID) -> Unit,
    onBulkUploadAssets: (UUID) -> Unit = {},
    onNewGesture: (UUID) -> Unit = {},
    canCreateMaterial: Boolean = false,
    onNewMaterial: (UUID) -> Unit = {},
    onCreateSettings: (UUID, InventorySettingsKind) -> Unit = { _, _ -> },
    mutationGate: InventoryMutationGateState = InventoryMutationGateState(),
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var currentPage by remember(folderId, initialPage) { mutableStateOf(initialPage) }
    val clothingTypes = remember { WearableType.entries.filterNot { it.isBodyPart }.sortedBy { it.code } }
    val bodyPartTypes = remember { WearableType.entries.filter { it.isBodyPart }.sortedBy { it.code } }

    val sheetTitle = when (currentPage) {
        InventoryCreateMenuPage.ROOT -> stringResource(FeatureInventoryR.string.inventory_create_menu_title, LocaleFormatters.isolateBidi(folderName))
        InventoryCreateMenuPage.CLOTHES -> stringResource(FeatureInventoryR.string.inventory_create_new_clothes)
        InventoryCreateMenuPage.BODY_PARTS -> stringResource(FeatureInventoryR.string.inventory_create_new_body_parts)
        InventoryCreateMenuPage.SETTINGS -> stringResource(FeatureInventoryR.string.inventory_create_new_settings)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = sheetTitle,
        paneTitleText = sheetTitle,
        sheetState = sheetState,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        leadingHeaderContent = if (currentPage != InventoryCreateMenuPage.ROOT && initialPage == InventoryCreateMenuPage.ROOT) {
            {
                ThemedIconButton(
                    onClick = { currentPage = InventoryCreateMenuPage.ROOT },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_create_menu_back"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(UiComponentsR.string.chat_action_back_cd),
                    )
                }
            }
        } else {
            null
        },
        modifier = Modifier.testTag("inventory_create_menu_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.controlHorizontalPadding),
        ) {
            InventoryMutationGateNotice(
                gateState = mutationGate,
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.sectionSpacing,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                val actionsEnabled = mutationGate.canMutate
                when (currentPage) {
                    InventoryCreateMenuPage.ROOT -> {
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_new_folder)) },
                            leadingContent = { Icon(LinkpointIcons.Inventory.FolderCreate, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_new_folder"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onNewFolder(folderId)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_notecard)) },
                            leadingContent = { Icon(LinkpointIcons.Inventory.NoteAdd, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_new_notecard"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onNewNotecard(folderId)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_script)) },
                            leadingContent = { Icon(LinkpointIcons.Inventory.LslScript, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_new_script"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onNewScript(folderId)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_gesture)) },
                            leadingContent = { Icon(LinkpointIcons.Avatar.GestureHand, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_new_gesture"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onNewGesture(folderId)
                            },
                        )
                        if (canCreateMaterial) {
                            SafeListItem(
                                headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_material)) },
                                leadingContent = { Icon(LinkpointIcons.Layout.Layers, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(actionsEnabled)
                                    .testTag("inventory_new_material"),
                                enabled = actionsEnabled,
                                role = Role.Button,
                                onClick = {
                                    if (actionsEnabled) onNewMaterial(folderId)
                                },
                            )
                        }
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_clothes)) },
                            leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
                            trailingContent = {
                                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_new_clothes"),
                            role = Role.Button,
                            onClick = { currentPage = InventoryCreateMenuPage.CLOTHES },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_body_parts)) },
                            leadingContent = { Icon(LinkpointIcons.Avatar.Face, contentDescription = null) },
                            trailingContent = {
                                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_new_body_parts"),
                            role = Role.Button,
                            onClick = { currentPage = InventoryCreateMenuPage.BODY_PARTS },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_new_settings)) },
                            leadingContent = { Icon(LinkpointIcons.World.EnvironmentSun, contentDescription = null) },
                            trailingContent = {
                                Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_new_settings"),
                            role = Role.Button,
                            onClick = { currentPage = InventoryCreateMenuPage.SETTINGS },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_upload_local_asset)) },
                            leadingContent = { Icon(LinkpointIcons.System.CloudUpload, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_upload_asset"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onUploadLocalAsset(folderId)
                            },
                        )
                        SafeListItem(
                            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_create_bulk_upload_assets)) },
                            leadingContent = { Icon(LinkpointIcons.System.CloudUpload, contentDescription = null) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(actionsEnabled)
                                .testTag("inventory_bulk_upload_assets"),
                            enabled = actionsEnabled,
                            role = Role.Button,
                            onClick = {
                                if (actionsEnabled) onBulkUploadAssets(folderId)
                            },
                        )
                    }

                    InventoryCreateMenuPage.CLOTHES -> {
                        clothingTypes.forEach { wearableType ->
                            SafeListItem(
                                headlineContent = { Text(stringResource(wearableType.labelRes())) },
                                leadingContent = { Icon(LinkpointIcons.Avatar.Outfit, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(actionsEnabled)
                                    .testTag("inventory_create_wearable_${wearableType.name.lowercase()}"),
                                enabled = actionsEnabled,
                                role = Role.Button,
                                onClick = {
                                    if (actionsEnabled) onCreateWearable(folderId, wearableType)
                                },
                            )
                        }
                    }

                    InventoryCreateMenuPage.BODY_PARTS -> {
                        bodyPartTypes.forEach { wearableType ->
                            SafeListItem(
                                headlineContent = { Text(stringResource(wearableType.labelRes())) },
                                leadingContent = { Icon(LinkpointIcons.Avatar.Face, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(actionsEnabled)
                                    .testTag("inventory_create_wearable_${wearableType.name.lowercase()}"),
                                enabled = actionsEnabled,
                                role = Role.Button,
                                onClick = {
                                    if (actionsEnabled) onCreateWearable(folderId, wearableType)
                                },
                            )
                        }
                    }

                    InventoryCreateMenuPage.SETTINGS -> {
                        InventorySettingsKind.entries.forEach { kind ->
                            val icon = when (kind) {
                                InventorySettingsKind.SKY -> LinkpointIcons.World.EnvironmentSun
                                InventorySettingsKind.WATER -> LinkpointIcons.System.GlassTint
                                InventorySettingsKind.DAY_CYCLE -> LinkpointIcons.System.UptimeSession
                            }
                            SafeListItem(
                                headlineContent = { Text(stringResource(kind.labelRes)) },
                                leadingContent = { Icon(icon, contentDescription = null) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    .themedEnabledState(actionsEnabled)
                                    .testTag("inventory_create_settings_${kind.name.lowercase()}"),
                                enabled = actionsEnabled,
                                role = Role.Button,
                                onClick = {
                                    if (actionsEnabled) onCreateSettings(folderId, kind)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
