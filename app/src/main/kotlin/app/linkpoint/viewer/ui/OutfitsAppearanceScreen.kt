package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * **Outfits, Inventory Actions & Body Shape Studio**:
 * - Tab 0: Browse Inventory with **Wear / Attach** (attachment-point picker), **Detach**, and **Rez**
 * - Tab 1: Live **Body & Shape** sliders (`VisualParams.EDITABLE_SLIDERS`) driving fitted-mesh bones
 * - Tab 2: **Upload Texture** via zero-permission Android Photo Picker (`PickVisualMedia`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier = modifier.fillMaxSize()) {
        SecondaryTabRow(selectedTabIndex = tab) {
            Tab(
                selected = tab == 0,
                onClick = { tab = 0 },
                text = { Text("Wear & Rez") },
                modifier = Modifier.testTag("outfits_tab_wear"),
            )
            Tab(
                selected = tab == 1,
                onClick = { tab = 1 },
                text = { Text("Body Shape") },
                modifier = Modifier.testTag("outfits_tab_shape"),
            )
            Tab(
                selected = tab == 2,
                onClick = { tab = 2 },
                text = { Text("Upload") },
                modifier = Modifier.testTag("outfits_tab_upload"),
            )
        }
        when (tab) {
            0 -> InventoryWearAndRezTab(host)
            1 -> BodyShapeSlidersTab(host)
            else -> TextureUploadTab(host)
        }
    }
}

@Composable
private fun InventoryWearAndRezTab(host: ViewerHost) {
    val inv by host.session.inventory.collectAsState()
    var path by remember { mutableStateOf<List<UUID>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
    val cs = MaterialTheme.colorScheme

    val root = inv.rootId
    BackHandler(enabled = path.isNotEmpty()) { path = path.dropLast(1) }
    if (root == null) {
        Empty("The grid has not sent your inventory yet.")
        return
    }
    val current = path.lastOrNull() ?: root
    LaunchedEffect(current) {
        if (current in inv.loaded) return@LaunchedEffect
        loading = true
        runCatching { host.session.fetchInventoryFolder(current) }
        loading = false
    }

    val folders = inv.children(current)
    val items = inv.items[current].orEmpty()

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) {
                IconButton(onClick = { path = path.dropLast(1) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Parent folder")
                }
            }
            Text(
                text = inv.folders[current]?.name ?: "Inventory",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            if (loading) {
                Text(
                    text = "Loading…",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
        }
        status?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .linkpointPoliteStatus(),
            )
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(folders, key = { it.id }) { folder ->
                ListItem(
                    headlineContent = { Text(folder.name) },
                    leadingContent = { Icon(Icons.Filled.Folder, contentDescription = "Folder", tint = cs.primary) },
                    modifier = Modifier.clickable(role = Role.Button) { path = path + folder.id },
                )
            }
            items(items, key = { it.id }) { item ->
                val isAttachable = item.assetType == 6 || item.assetType == 5 || item.assetType == 13
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (isAttachable) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ThemedHudChip(
                                    label = "Wear",
                                    icon = Icons.Filled.Checkroom,
                                    active = true,
                                    onClick = {
                                        if (item.assetType == 6) {
                                            attachPickerItem = item
                                        } else {
                                            val ok = host.session.attachInventoryItem(item, 0)
                                            status = if (ok) "Wearing ${item.name}" else "Blocked by RLVa"
                                        }
                                    },
                                    modifier = Modifier.testTag("inv_wear_${item.id}"),
                                )
                                ThemedHudChip(
                                    label = "Detach",
                                    icon = Icons.Filled.RemoveCircleOutline,
                                    onClick = {
                                        val ok = host.session.detachInventoryItem(item.id)
                                        status = if (ok) "Detached ${item.name}" else "Blocked by RLVa"
                                    },
                                    modifier = Modifier.testTag("inv_detach_${item.id}"),
                                )
                                if (item.assetType == 6) {
                                    ThemedHudChip(
                                        label = "Rez",
                                        icon = Icons.Filled.AddBox,
                                        accent = cs.secondary,
                                        onClick = {
                                            host.session.rezInventoryItem(item)
                                            status = "Rezzed ${item.name} in front of avatar"
                                        },
                                        modifier = Modifier.testTag("inv_rez_${item.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingAttach = attachPickerItem
    if (pendingAttach != null) {
        AlertDialog(
            onDismissRequest = { attachPickerItem = null },
            title = { Text("Attach ${pendingAttach.name}") },
            text = {
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(AttachmentPoints.ALL, key = { it.first }) { (ptId, ptName) ->
                        ListItem(
                            headlineContent = { Text(ptName) },
                            modifier = Modifier.clickable(role = Role.Button) {
                                val ok = host.session.attachInventoryItem(pendingAttach, ptId)
                                status = if (ok) "Attached ${pendingAttach.name} to $ptName" else "Blocked by RLVa"
                                attachPickerItem = null
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { attachPickerItem = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BodyShapeSlidersTab(host: ViewerHost) {
    val selfId = host.session.selfId
    var params by remember(selfId) {
        val current = host.session.scene.avatarAppearance(selfId)?.visualParams
        mutableStateOf(if (current != null && current.isNotEmpty()) current.copyOf() else VisualParams.defaultParams())
    }
    val cs = MaterialTheme.colorScheme

    fun applyParams(next: ByteArray) {
        params = next
        if (selfId != null) {
            val prev = host.session.scene.avatarAppearance(selfId)
            host.session.scene.applyAvatarAppearance(
                avatarId = selfId,
                textureEntryBytes = ByteArray(0),
                visualParams = next,
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 1,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
            )
        }
    }

    val grouped = remember { VisualParams.EDITABLE_SLIDERS.groupBy { it.category } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "shape_header") {
            ThemedToolPanel(
                title = "Live Shape Morphs",
                subtitle = "Updates fitted-mesh collision volumes & skeleton proportions in real time",
            ) {
                OutlinedButton(
                    onClick = { applyParams(VisualParams.defaultParams()) },
                    modifier = Modifier.testTag("shape_reset_defaults"),
                ) { Text("Reset Neutral Shape") }
            }
        }
        for ((category, sliders) in grouped) {
            item(key = "shape_cat_$category") {
                ThemedSectionTitle(category)
            }
            items(sliders, key = { it.id }) { spec ->
                val value = VisualParams.readSlider(params, spec)
                ThemedLabeledSlider(
                    label = spec.label,
                    value = value,
                    onValueChange = { applyParams(VisualParams.writeSlider(params, spec, it)) },
                    valueRange = 0f..1f,
                    unit = SliderValueUnit.PERCENT,
                    sliderModifier = Modifier.testTag("shape_slider_${spec.id}"),
                )
            }
        }
    }
}

@Composable
private fun TextureUploadTab(host: ViewerHost) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var assetName by remember { mutableStateOf("Mobile Texture") }
    var uploading by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val cs = MaterialTheme.colorScheme

    // Zero-permission Android Photo Picker (strictly Google Play compliant).
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        errorMsg = null
        statusMsg = "Reading image and uploading to simulator…"
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException("Could not read selected image")
                val id = host.session.uploadTexture(assetName.ifBlank { "Mobile Texture" }, bytes)
                statusMsg = "Uploaded texture asset: $id"
            } catch (e: Exception) {
                errorMsg = e.message ?: "Upload failed (grid may require upload fee or capability)"
                statusMsg = null
            } finally {
                uploading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ThemedToolPanel(
            title = "Upload Texture Asset",
            subtitle = "Uses Android Photo Picker (no broad storage permissions required)",
        ) {
            OutlinedTextField(
                value = assetName,
                onValueChange = { assetName = it.take(63) },
                label = { Text("Inventory Texture Name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("upload_texture_name"),
            )
            Button(
                enabled = !uploading,
                onClick = {
                    photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("upload_texture_pick_button"),
            ) {
                Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(if (uploading) "Uploading…" else "Choose Image & Upload")
            }
            statusMsg?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            errorMsg?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
        }
    }
}
