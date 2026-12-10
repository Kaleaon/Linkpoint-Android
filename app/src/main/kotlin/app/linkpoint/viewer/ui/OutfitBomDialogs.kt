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
    val selfId = host.session.selfId
    val selfAttachments = remember(selfId, host.session.scene.structuralVersion) {
        val me = selfId?.let { host.session.scene.findByFullId(it) } ?: return@remember emptyList()
        host.session.scene.snapshot().filter { it.parentId == me.localId }
    }
    val hiddenClassicSlots = remember(selfAttachments) {
        AvatarAppearanceResolver.hiddenClassicSlots(selfAttachments)
    }
    val wearableDisplayEntries = remember(wornWearables, wornItems) {
        if (wornWearables.isNotEmpty()) {
            wornWearables.values
                .sortedBy { it.wearableType.code }
                .map { Triple(it.wearableType.label, it.name.ifBlank { it.wearableType.label }, it.wearableType.isBomLayer) }
        } else {
            wornItems
                .filter { it.assetType == 5 || it.assetType == 13 }
                .map { w ->
                    val slotLabel = w.wearableType?.label ?: if (w.assetType == 13) "Body Part" else "Clothing"
                    Triple(slotLabel, w.name, w.wearableType?.isBomLayer == true)
                }
        }
    }
    val bomCount = remember(wearableDisplayEntries) { wearableDisplayEntries.count { it.third } }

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
                        "${wearableDisplayEntries.size} wearables ($bomCount BoM layers) · ${hiddenClassicSlots.size} classic slot(s) BoM-active",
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
            if (wearableDisplayEntries.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for ((slotLabel, itemName, _) in wearableDisplayEntries) {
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
