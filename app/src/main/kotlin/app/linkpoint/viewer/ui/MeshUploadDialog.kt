package app.linkpoint.viewer.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class UploadAssetKind(val label: String, val hint: String) {
    MESH("3D Mesh (.dae / .glb)", "Collada .dae or Binary glTF 2.0 .glb converted to SL LLMesh"),
    SOUND("Sound (.wav)", "Uncompressed PCM .wav audio asset (10s or under per SL spec)"),
    ANIMATION("Animation (.anim / .bvh)", "Second Life .anim binary or .bvh motion file"),
}

/**
 * Mesh (Collada `.dae` / glTF `.glb`), Sound (`.wav`), and Animation (`.anim` / `.bvh`) asset
 * uploader using Android's zero-permission Document Picker (`OpenDocument`).
 */
@Composable
fun AssetUploadScreen(host: ViewerHost) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(UploadAssetKind.MESH) }
    var fileName by remember { mutableStateOf("") }
    var assetName by remember { mutableStateOf("") }
    var assetDesc by remember { mutableStateOf("Uploaded from Linkpoint") }
    var rawBytes by remember { mutableStateOf<ByteArray?>(null) }
    var parsedMesh by remember { mutableStateOf<MeshUploadEncoder.ParsedModel?>(null) }
    var encodedLlMesh by remember { mutableStateOf<ByteArray?>(null) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var uploadedId by remember { mutableStateOf<UUID?>(null) }
    var uploadError by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        parseError = null
        uploadedId = null
        uploadError = null
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                var resolvedName = "asset"
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) resolvedName = c.getString(idx) ?: resolvedName
                    }
                }
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                resolvedName to bytes
            }
            val (pickedName, bytes) = loaded
            if (bytes.isEmpty()) {
                parseError = "Selected file is empty or unreadable."
                rawBytes = null
                parsedMesh = null
                encodedLlMesh = null
                return@launch
            }
            fileName = pickedName
            assetName = pickedName.substringBeforeLast('.').ifBlank { pickedName }.take(63)
            rawBytes = bytes

            val lower = pickedName.lowercase()
            when {
                lower.endsWith(".dae") || lower.endsWith(".glb") || kind == UploadAssetKind.MESH -> {
                    kind = UploadAssetKind.MESH
                    val result = withContext(Dispatchers.Default) {
                        runCatching {
                            val parsed = MeshUploadEncoder.parseModel(bytes, pickedName)
                            val llMesh = MeshUploadEncoder.encodeToLlMesh(parsed)
                            parsed to llMesh
                        }
                    }
                    result.onSuccess { (model, ll) ->
                        parsedMesh = model
                        encodedLlMesh = ll
                    }.onFailure { err ->
                        parsedMesh = null
                        encodedLlMesh = null
                        parseError = err.message ?: "Failed to parse 3D model"
                    }
                }
                lower.endsWith(".wav") -> {
                    kind = UploadAssetKind.SOUND
                    parsedMesh = null
                    encodedLlMesh = null
                }
                else -> {
                    parsedMesh = null
                    encodedLlMesh = null
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { host.worldInput.textInputFocused = false }
    }

    Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        ThemedToolPanel(
            title = "Asset Upload Studio",
            subtitle = "Upload 3D Meshes (.dae / .glb), Sounds (.wav), and Animations via NewFileAgentInventory",
            modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).testTag("asset_upload_screen"),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ThemedSectionTitle("Asset Type")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedHudChip(
                        label = "Mesh",
                        icon = Icons.Filled.ViewInAr,
                        active = kind == UploadAssetKind.MESH,
                        onClick = { kind = UploadAssetKind.MESH; parseError = null },
                        modifier = Modifier.testTag("upload_kind_mesh"),
                    )
                    ThemedHudChip(
                        label = "Sound",
                        icon = Icons.Filled.AudioFile,
                        active = kind == UploadAssetKind.SOUND,
                        onClick = { kind = UploadAssetKind.SOUND; parseError = null },
                        modifier = Modifier.testTag("upload_kind_sound"),
                    )
                    ThemedHudChip(
                        label = "Animation",
                        icon = Icons.Filled.Animation,
                        active = kind == UploadAssetKind.ANIMATION,
                        onClick = { kind = UploadAssetKind.ANIMATION; parseError = null },
                        modifier = Modifier.testTag("upload_kind_anim"),
                    )
                }

                Text(kind.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("upload_pick_file_btn"),
                ) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (fileName.isBlank()) "Choose File from Device…" else "Picked: $fileName")
                }

                OutlinedTextField(
                    value = assetName,
                    onValueChange = { assetName = it.take(63) },
                    label = { Text("Inventory Item Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                        .testTag("upload_name_input"),
                )
                OutlinedTextField(
                    value = assetDesc,
                    onValueChange = { assetDesc = it.take(127) },
                    label = { Text("Description") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                )

                parseError?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                parsedMesh?.let { model ->
                    val ll = encodedLlMesh
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ThemedSectionTitle("Mesh Preview Stats")
                            Text("Submeshes / Faces: ${model.submeshes.size}", style = MaterialTheme.typography.bodySmall)
                            Text("Vertices: ${model.totalVertices} · Triangles: ${model.totalTriangles}", style = MaterialTheme.typography.bodySmall)
                            if (ll != null) {
                                Text("Encoded LLMesh Payload: %.1f KB".format(ll.size / 1024f), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                if (rawBytes != null && kind != UploadAssetKind.MESH) {
                    Text(
                        "File size: ${rawBytes!!.size} bytes",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (uploading) {
                    LinkpointLoadingState(
                        modifier = Modifier.fillMaxWidth(),
                        layout = LinkpointLoadingLayout.Block,
                        label = "Uploading asset to simulator…",
                    )
                }

                uploadError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }

                uploadedId?.let { aid ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(10.dp)) {
                            Text("Uploaded to Inventory!", style = MaterialTheme.typography.titleSmall)
                            Text("New Asset UUID: $aid", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                val payloadReady = when (kind) {
                    UploadAssetKind.MESH -> encodedLlMesh != null
                    UploadAssetKind.SOUND, UploadAssetKind.ANIMATION -> rawBytes?.isNotEmpty() == true
                }

                Button(
                    onClick = {
                        uploadError = null
                        uploadedId = null
                        uploading = true
                        scope.launch {
                            try {
                                val cleanName = assetName.ifBlank { "Uploaded Asset" }
                                val id = when (kind) {
                                    UploadAssetKind.MESH -> host.session.uploadMeshModel(cleanName, encodedLlMesh!!, assetDesc)
                                    UploadAssetKind.SOUND -> host.session.uploadSoundAsset(cleanName, rawBytes!!, assetDesc)
                                    UploadAssetKind.ANIMATION -> host.session.uploadAnimationAsset(cleanName, rawBytes!!, assetDesc)
                                }
                                uploadedId = id
                            } catch (e: Exception) {
                                uploadError = e.message ?: "Asset upload failed"
                            } finally {
                                uploading = false
                            }
                        }
                    },
                    enabled = payloadReady && !uploading,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("upload_submit_btn"),
                ) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Upload to Inventory (L$10)")
                }
            }
        }
    }
}
