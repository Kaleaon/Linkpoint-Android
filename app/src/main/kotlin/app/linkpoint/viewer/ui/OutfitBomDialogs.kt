package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

@Composable
fun SaveOutfitDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_outfit_bom_dialogs_save_current_outfit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_outfit_bom_dialogs_links_all_currently_worn_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedTextField(
                    value = name,
                    onValueChange = { name = it.take(63) },
                    label = { Text(stringResource(R.string.settings_outfit_bom_dialogs_outfit_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("save_outfit_name_input"),
                )
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = name.trim().isNotEmpty(),
                onClick = { onSave(name.trim()) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_outfit_confirm"),
            ) { Text(stringResource(R.string.settings_outfit_bom_dialogs_save_outfit)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
        },
    )
}

@Composable
fun RenameOutfitDialog(
    host: ViewerHost,
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_outfit_bom_dialogs_rename_outfit)) },
        text = {
            ThemedTextField(
                value = name,
                onValueChange = { name = it.take(63) },
                label = { Text(stringResource(R.string.settings_outfit_bom_dialogs_outfit_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("rename_outfit_name_input"),
            )
        },
        confirmButton = {
            ThemedButton(
                enabled = name.trim().isNotEmpty(),
                onClick = { onRename(name.trim()) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("rename_outfit_confirm"),
            ) { Text(stringResource(R.string.settings_outfit_bom_dialogs_rename)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BomWearablesStatusCard(
    host: ViewerHost,
    wornItems: List<InventoryItem>,
    onRebake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val inv by host.session.inventory.collectAsState()
    val liveWearables by host.session.wornWearables.collectAsState()
    val selfId = host.session.selfId
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsState()
    val selfAttachments = remember(selfId, host.session.scene.version, appearanceRevision) {
        val me = selfId?.let { host.session.scene.findByFullId(it) } ?: return@remember emptyList()
        host.session.scene.bodyAttachmentsOf(me.localId)
    }
    val hiddenClassicSlots = remember(selfAttachments) {
        AvatarAppearanceResolver.hiddenClassicSlots(selfAttachments)
    }
    val wearableEntries = remember(wornItems, inv, liveWearables) {
        val entries = ArrayList<Triple<WearableType?, String, String>>()
        val seenIds = HashSet<java.util.UUID>()
        for (item in wornItems) {
            if (!host.session.isWearableItem(item, inv)) continue
            val resolved = inv.resolveItem(item)
            val targetId = inv.linkTargetId(item)
            seenIds.add(item.id)
            seenIds.add(targetId)
            val slot = host.session.resolveWearableSlot(item, inv)
            val slotLabel = slot?.label ?: if (inv.effectiveAssetType(item) == 13) "Body Part" else "Clothing"
            val name = resolved.name.ifBlank { item.name }
            entries.add(Triple(slot, slotLabel, name))
        }
        for ((slot, wornList) in liveWearables.entries.sortedBy { it.key.code }) {
            for (worn in wornList) {
                if (seenIds.add(worn.itemId)) {
                    val itemName = inv.findItem(worn.itemId)?.name?.takeIf { it.isNotBlank() }
                        ?: worn.name.takeIf { it.isNotBlank() }
                        ?: slot.label
                    entries.add(Triple(slot, slot.label, itemName))
                }
            }
        }
        entries
    }
    val bomCount = remember(wearableEntries) { wearableEntries.count { it.first?.isBomLayer == true } }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = cs.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Layers, contentDescription = null, modifier = Modifier.size(18.dp), tint = cs.primary)
                        Text(stringResource(R.string.settings_outfit_bom_dialogs_wearables_bakes_on_mesh), style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        stringResource(R.string.settings_outfit_bom_dialogs_wearables_bom_layers_classic_slot, wearableEntries.size, bomCount, hiddenClassicSlots.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                ThemedButton(
                    onClick = onRebake,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_rebake_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.settings_outfit_bom_dialogs_rebake))
                }
            }
            if (wearableEntries.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for ((_, slotLabel, itemName) in wearableEntries) {
                        ThemedChip(
                            onClick = {},
                            label = { Text("$slotLabel: $itemName", maxLines = 1) },
                        )
                    }
                }
            }
        }
    }
}
