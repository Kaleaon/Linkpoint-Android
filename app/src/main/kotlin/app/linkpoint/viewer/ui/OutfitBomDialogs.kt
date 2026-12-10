package app.linkpoint.viewer.ui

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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.viewer.ViewerHost

@Composable
fun SaveOutfitDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save Current Outfit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Links all currently worn body parts, wearables, BoM layers, and attachments into a new folder in My Outfits.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(63) },
                    label = { Text("Outfit Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                        .testTag("save_outfit_name_input"),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = { onSave(name.trim()) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("save_outfit_confirm"),
            ) { Text("Save Outfit") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
        title = { Text("Rename Outfit") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(63) },
                label = { Text("Outfit Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                    .testTag("rename_outfit_name_input"),
            )
        },
        confirmButton = {
            Button(
                enabled = name.trim().isNotEmpty(),
                onClick = { onRename(name.trim()) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("rename_outfit_confirm"),
            ) { Text("Rename") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
    wornWearables: Map<WearableType, WornWearable> = emptyMap(),
) {
    val cs = MaterialTheme.colorScheme
    val inv by host.session.inventory.collectAsState()
    val sessionWearables by host.session.wornWearables.collectAsState()
    val liveWearables = wornWearables.ifEmpty { sessionWearables }
    val selfId = host.session.selfId
    val selfAttachments = remember(selfId, host.session.scene.version) {
        val me = selfId?.let { host.session.scene.findByFullId(it) } ?: return@remember emptyList()
        host.session.scene.snapshot().filter { it.parentId == me.localId }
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
        for ((slot, worn) in liveWearables) {
            if (worn.itemId !in seenIds) {
                val itemName = inv.findItem(worn.itemId)?.name?.takeIf { it.isNotBlank() } ?: slot.label
                entries.add(Triple(slot, slot.label, itemName))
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
                        Text("Wearables & Bakes on Mesh", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        "${wearableEntries.size} wearables ($bomCount BoM layers) · ${hiddenClassicSlots.size} classic slot(s) BoM-active",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onRebake,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_rebake_button"),
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Rebake")
                }
            }
            if (wearableEntries.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for ((_, slotLabel, itemName) in wearableEntries) {
                        AssistChip(
                            onClick = {},
                            label = { Text("$slotLabel: $itemName", maxLines = 1) },
                        )
                    }
                }
            }
        }
    }
}
