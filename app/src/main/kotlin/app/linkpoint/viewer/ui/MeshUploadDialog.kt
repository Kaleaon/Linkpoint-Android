package app.linkpoint.viewer.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full Local Asset Upload Studio supporting:
 * - **3D Meshes**: Collada (`.dae`) → glTF 2.0 (`.glb`) conversion & validation → `LLMesh` upload,
 *   plus direct `.glb` / embedded `.gltf` upload and local `.glb` export.
 * - **Images / Textures**: Zero-permission Android Photo Picker (`PickVisualMedia`) + Document Picker.
 * - **Animations**: Second Life `.anim` binary and `.bvh` motion files with pre-flight header inspection.
 * - **Sounds**: `.wav` PCM and `.ogg` clips with sample-rate / duration validation.
 * - **PBR Materials**: glTF 2.0 PBR material JSON (`AT_MATERIAL = 57`).
 * - **Notecards & LSL Scripts**: `.txt` and `.lsl` UTF-8 assets.
 */
@Composable
fun AssetUploadScreen(
    host: ViewerHost,
    initialFolderId: UUID? = null,
    onClose: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

    val connState by host.session.state.collectAsState()
    val caps by host.session.capabilities.collectAsState()
    val inventory by host.session.inventory.collectAsState()

    val hasUploadCap = connState == ConnectionState.CONNECTED && !caps["NewFileAgentInventory"].isNullOrBlank()

    var kind by remember { mutableStateOf(UploadAssetKind.MESH) }
    var fileName by remember { mutableStateOf("") }
    var assetName by remember { mutableStateOf("") }
    var assetDesc by remember { mutableStateOf("Uploaded from Linkpoint") }
    var rawBytes by remember { mutableStateOf<ByteArray?>(null) }

    // Collada (.dae) -> glTF 2.0 conversion options & stage
    var colladaOptions by remember { mutableStateOf(ColladaToGltfOptions()) }
    var meshStage by remember { mutableStateOf(MeshConversionStage.NO_FILE) }

    // Format-specific inspection & bitmap thumbnail (for images)
    var inspection by remember { mutableStateOf<AssetInspection?>(null) }
    var imagePreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Next-owner permission toggles & target folder option
    var permModify by remember { mutableStateOf(true) }
    var permCopy by remember { mutableStateOf(true) }
    var permTransfer by remember { mutableStateOf(true) }
    var useCurrentFolder by remember(initialFolderId) { mutableStateOf(initialFolderId != null) }

    // Upload execution & fee quoting state
    var uploading by remember { mutableStateOf(false) }
    var quoteState by remember { mutableStateOf<UploadQuoteState>(UploadQuoteState.Idle) }
    var uploadError by remember { mutableStateOf<String?>(null) }
    var receipts by remember { mutableStateOf<List<UploadedAssetReceipt>>(emptyList()) }

    BackHandler(enabled = onClose != null) { onClose?.invoke() }

    DisposableEffect(Unit) {
        onDispose { host.worldInput.textInputFocused = false }
    }

    fun runColladaConversion(bytes: ByteArray, pickedName: String, options: ColladaToGltfOptions) {
        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
        parseError = null
        statusNotice = null
        scope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                        daeBytes = bytes,
                        fileName = pickedName,
                        options = options,
                        gltfCache = host.caches.gltfAssets,
                    )
                }
            }
            result.onSuccess { mesh ->
                inspection = mesh
                meshStage = MeshConversionStage.GLTF_READY
                val conv = mesh.conversionResult
                statusNotice = if (conv != null) {
                    "Converted Collada (.dae) → glTF 2.0 (.glb, ${AssetUploadLogic.formatByteSize(conv.glbBytes.size)}) in ${conv.conversionMs} ms."
                } else {
                    "Converted Collada (.dae) to glTF 2.0."
                }
            }.onFailure { err ->
                inspection = null
                meshStage = MeshConversionStage.CONVERSION_FAILED
                parseError = err.message ?: "Collada (.dae) → glTF 2.0 conversion failed."
            }
        }
    }

    fun ingestPickedUri(uri: Uri, preferredKind: UploadAssetKind?) {
        parseError = null
        uploadError = null
        statusNotice = null
        quoteState = UploadQuoteState.Idle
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
                inspection = null
                imagePreviewBitmap = null
                meshStage = MeshConversionStage.NO_FILE
                return@launch
            }

            fileName = pickedName
            assetName = pickedName.substringBeforeLast('.').ifBlank { pickedName }.take(63)
            rawBytes = bytes
            imagePreviewBitmap = null

            val resolvedKind = if (preferredKind == UploadAssetKind.IMAGE) {
                UploadAssetKind.IMAGE
            } else {
                AssetUploadLogic.detectKind(pickedName, bytes, kind)
            }
            kind = resolvedKind

            when (resolvedKind) {
                UploadAssetKind.MESH -> {
                    if (AssetUploadLogic.isColladaSource(pickedName, bytes)) {
                        runColladaConversion(bytes, pickedName, colladaOptions)
                    } else {
                        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
                        val result = withContext(Dispatchers.Default) {
                            runCatching { AssetUploadLogic.prepareDirectGltfMesh(bytes, pickedName) }
                        }
                        result.onSuccess { mesh ->
                            inspection = mesh
                            meshStage = MeshConversionStage.DIRECT_GLTF_READY
                            statusNotice = "Validated glTF 2.0 mesh (${mesh.parsedModel.totalTriangles} triangles)."
                        }.onFailure { err ->
                            inspection = null
                            meshStage = MeshConversionStage.CONVERSION_FAILED
                            parseError = err.message ?: "Failed to parse glTF 3D model."
                        }
                    }
                }

                UploadAssetKind.IMAGE -> {
                    meshStage = MeshConversionStage.NO_FILE
                    val decoded = withContext(Dispatchers.Default) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val w = bounds.outWidth.coerceAtLeast(0)
                        val h = bounds.outHeight.coerceAtLeast(0)
                        val preview = if (w > 0 && h > 0) {
                            var sample = 1
                            while (w / sample > 512 || h / sample > 512) sample *= 2
                            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }.getOrNull()
                        } else {
                            null
                        }
                        AssetUploadLogic.inspectImage(bytes, pickedName, w, h) to preview
                    }
                    inspection = decoded.first
                    imagePreviewBitmap = decoded.second
                }

                UploadAssetKind.ANIMATION -> {
                    meshStage = MeshConversionStage.NO_FILE
                    inspection = withContext(Dispatchers.Default) {
                        AssetUploadLogic.inspectAnimation(bytes, pickedName)
                    }
                }

                UploadAssetKind.SOUND -> {
                    meshStage = MeshConversionStage.NO_FILE
                    inspection = withContext(Dispatchers.Default) {
                        AssetUploadLogic.inspectSound(bytes, pickedName)
                    }
                }

                UploadAssetKind.MATERIAL -> {
                    meshStage = MeshConversionStage.NO_FILE
                    val res = withContext(Dispatchers.Default) {
                        runCatching { AssetUploadLogic.inspectMaterial(bytes) }
                    }
                    res.onSuccess { inspection = it }
                        .onFailure { err ->
                            inspection = null
                            parseError = err.message ?: "Invalid glTF PBR material JSON."
                        }
                }

                UploadAssetKind.TEXT -> {
                    meshStage = MeshConversionStage.NO_FILE
                    inspection = withContext(Dispatchers.Default) {
                        AssetUploadLogic.inspectText(bytes, pickedName)
                    }
                }
            }
        }
    }

    // Zero-permission Android Document Picker (SAF)
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ingestPickedUri(uri, preferredKind = null)
    }

    // Zero-permission Android Photo Picker (strictly Google Play policy compliant for images)
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) ingestPickedUri(uri, preferredKind = UploadAssetKind.IMAGE)
    }

    // Zero-permission SAF export for saving converted glTF 2.0 (.glb) locally
    val glbSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { uri ->
        val glb = (inspection as? AssetInspection.Mesh)?.glbBytes
        if (uri == null || glb == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(glb) }
                        ?: error("Could not open output stream")
                }
            }
            saved.onSuccess {
                statusNotice = "Saved converted glTF 2.0 binary (${AssetUploadLogic.formatByteSize(glb.size)})."
            }.onFailure { err ->
                uploadError = "Could not save .glb: ${err.message ?: "write failed"}"
            }
        }
    }

    val targetFolderId: UUID? = if (useCurrentFolder) initialFolderId else null
    val targetFolderName = remember(targetFolderId, inventory, kind) {
        if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: "Current Folder"
        } else {
            inventory.folders.values.firstOrNull { it.typeDefault == kind.defaultFolderType }?.name
                ?: kind.defaultFolderLabel
        }
    }

    val payloadReady = AssetUploadLogic.isReadyForGridUpload(
        kind = kind,
        meshStage = meshStage,
        inspection = inspection,
        rawBytes = rawBytes,
        parseError = parseError,
    )

    fun executeConfirmedUpload(
        quote: AssetUploadQuote,
        bytes: ByteArray,
        currentInspection: AssetInspection?,
        cleanName: String,
        cleanDesc: String,
        permMask: Int,
    ) {
        if (uploading) return
        uploadError = null
        uploading = true
        quoteState = UploadQuoteState.Uploading(quote)
        scope.launch {
            try {
                val assetId = when (kind) {
                    UploadAssetKind.MESH -> {
                        val mesh = currentInspection as? AssetInspection.Mesh
                            ?: error("Mesh conversion incomplete")
                        host.session.uploadMeshModel(
                            name = cleanName,
                            llMeshBytes = mesh.llMeshBytes,
                            description = cleanDesc,
                            targetFolderId = targetFolderId,
                            nextOwnerMask = permMask,
                            quote = quote,
                        )
                    }
                    UploadAssetKind.IMAGE -> host.session.uploadTexture(
                        name = cleanName,
                        imageBytes = bytes,
                        description = cleanDesc,
                        targetFolderId = targetFolderId,
                        nextOwnerMask = permMask,
                        quote = quote,
                    )
                    UploadAssetKind.ANIMATION -> host.session.uploadAnimationAsset(
                        name = cleanName,
                        animBytes = bytes,
                        description = cleanDesc,
                        targetFolderId = targetFolderId,
                        nextOwnerMask = permMask,
                        quote = quote,
                    )
                    UploadAssetKind.SOUND -> host.session.uploadSoundAsset(
                        name = cleanName,
                        wavBytes = bytes,
                        description = cleanDesc,
                        targetFolderId = targetFolderId,
                        nextOwnerMask = permMask,
                        quote = quote,
                    )
                    UploadAssetKind.MATERIAL -> host.session.uploadMaterialAsset(
                        name = cleanName,
                        gltfMaterialBytes = bytes,
                        description = cleanDesc,
                        targetFolderId = targetFolderId,
                        nextOwnerMask = permMask,
                        quote = quote,
                    )
                    UploadAssetKind.TEXT -> {
                        val textInfo = currentInspection as? AssetInspection.Text
                        if (textInfo?.isLslScript == true) {
                            host.session.uploadScriptAsset(
                                name = cleanName,
                                scriptBytes = bytes,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                quote = quote,
                            )
                        } else {
                            host.session.uploadNotecardAsset(
                                name = cleanName,
                                notecardBytes = bytes,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                quote = quote,
                            )
                        }
                    }
                }
                val wasCollada = (currentInspection as? AssetInspection.Mesh)?.isColladaSource == true
                receipts = listOf(
                    UploadedAssetReceipt(
                        kind = kind,
                        name = cleanName,
                        assetId = assetId,
                        convertedFromCollada = wasCollada,
                    ),
                ) + receipts.take(9)
                quoteState = UploadQuoteState.Idle
                statusNotice = "Uploaded \"$cleanName\" to $targetFolderName (L$ ${quote.uploadPrice})."
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val nextState = AssetUploadLogic.transitionAfterUploadFailure(e)
                quoteState = nextState
                uploadError = when (nextState) {
                    is UploadQuoteState.Expired -> nextState.message
                    is UploadQuoteState.Failed -> nextState.message
                    else -> e.message ?: "Asset upload failed"
                }
            } finally {
                uploading = false
            }
        }
    }

    fun openUploadPaymentConfirmation(
        quote: AssetUploadQuote,
        bytes: ByteArray,
        currentInspection: AssetInspection?,
        cleanName: String,
        cleanDesc: String,
        permMask: Int,
    ) {
        quoteState = UploadQuoteState.Confirming(quote)
        host.openPaymentModal(
            PaymentTarget.AssetUploadFee(
                assetName = cleanName,
                assetTypeLabel = kind.shortLabel,
                quotedFeeLinden = quote.uploadPrice,
                targetFolderName = targetFolderName,
                onConfirmUpload = {
                    executeConfirmedUpload(
                        quote = quote,
                        bytes = bytes,
                        currentInspection = currentInspection,
                        cleanName = cleanName,
                        cleanDesc = cleanDesc,
                        permMask = permMask,
                    )
                },
                onCancelUpload = {
                    quoteState = AssetUploadLogic.transitionAfterCancel(quoteState)
                    statusNotice = "Upload cancelled — no L$ was charged."
                },
            ),
        )
    }

    val requestQuoteAndConfirmUpload: () -> Unit = {
        val bytes = rawBytes
        val currentInspection = inspection
        if (payloadReady && !uploading && quoteState !is UploadQuoteState.Quoting && bytes != null) {
            uploadError = null
            statusNotice = null
            val cleanName = assetName.ifBlank { "Uploaded Asset" }.take(63)
            val cleanDesc = assetDesc.take(127)
            val permMask = AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer)
            val existingQuote = (quoteState as? UploadQuoteState.Quoted)?.quote
            if (existingQuote != null) {
                openUploadPaymentConfirmation(
                    quote = existingQuote,
                    bytes = bytes,
                    currentInspection = currentInspection,
                    cleanName = cleanName,
                    cleanDesc = cleanDesc,
                    permMask = permMask,
                )
            } else {
                quoteState = UploadQuoteState.Quoting
                scope.launch {
                    try {
                        val quote = when (kind) {
                            UploadAssetKind.MESH -> {
                                val mesh = currentInspection as? AssetInspection.Mesh
                                    ?: error("Mesh conversion incomplete")
                                host.session.requestMeshUploadQuote(
                                    name = cleanName,
                                    llMeshBytes = mesh.llMeshBytes,
                                    description = cleanDesc,
                                    targetFolderId = targetFolderId,
                                    nextOwnerMask = permMask,
                                )
                            }
                            UploadAssetKind.IMAGE -> host.session.requestAssetUploadQuote(
                                assetType = "texture",
                                inventoryType = "texture",
                                typeDefaultFolder = 0,
                                name = cleanName,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                expectedCost = kind.expectedUploadCostLinden,
                                fallbackUploadPrice = kind.expectedUploadCostLinden,
                            )
                            UploadAssetKind.ANIMATION -> host.session.requestAssetUploadQuote(
                                assetType = "animation",
                                inventoryType = "animation",
                                typeDefaultFolder = 20,
                                name = cleanName,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                expectedCost = kind.expectedUploadCostLinden,
                                fallbackUploadPrice = kind.expectedUploadCostLinden,
                            )
                            UploadAssetKind.SOUND -> host.session.requestAssetUploadQuote(
                                assetType = "sound",
                                inventoryType = "sound",
                                typeDefaultFolder = 1,
                                name = cleanName,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                expectedCost = kind.expectedUploadCostLinden,
                                fallbackUploadPrice = kind.expectedUploadCostLinden,
                            )
                            UploadAssetKind.MATERIAL -> host.session.requestAssetUploadQuote(
                                assetType = "material",
                                inventoryType = "material",
                                typeDefaultFolder = 57,
                                name = cleanName,
                                description = cleanDesc,
                                targetFolderId = targetFolderId,
                                nextOwnerMask = permMask,
                                expectedCost = kind.expectedUploadCostLinden,
                                fallbackUploadPrice = kind.expectedUploadCostLinden,
                            )
                            UploadAssetKind.TEXT -> {
                                val textInfo = currentInspection as? AssetInspection.Text
                                val isScript = textInfo?.isLslScript == true
                                host.session.requestAssetUploadQuote(
                                    assetType = if (isScript) "lsltext" else "notecard",
                                    inventoryType = if (isScript) "script" else "notecard",
                                    typeDefaultFolder = if (isScript) 10 else 7,
                                    name = cleanName,
                                    description = cleanDesc,
                                    targetFolderId = targetFolderId,
                                    nextOwnerMask = permMask,
                                    expectedCost = kind.expectedUploadCostLinden,
                                    fallbackUploadPrice = kind.expectedUploadCostLinden,
                                )
                            }
                        }
                        openUploadPaymentConfirmation(
                            quote = quote,
                            bytes = bytes,
                            currentInspection = currentInspection,
                            cleanName = cleanName,
                            cleanDesc = cleanDesc,
                            permMask = permMask,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        val failedState = AssetUploadLogic.transitionAfterQuoteResult(Result.failure(e))
                        quoteState = failedState
                        uploadError = (failedState as? UploadQuoteState.Failed)?.message
                            ?: e.message
                            ?: "Could not fetch upload fee quote."
                    }
                }
            }
        }
    }

    val sourceAndConversionPane: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemedSectionTitle("1. Select Asset Category")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (assetKind in UploadAssetKind.entries) {
                    ThemedHudChip(
                        label = assetKind.shortLabel,
                        icon = iconForKind(assetKind),
                        active = kind == assetKind,
                        onClick = {
                            if (kind != assetKind) {
                                kind = assetKind
                                fileName = ""
                                rawBytes = null
                                inspection = null
                                imagePreviewBitmap = null
                                parseError = null
                                uploadError = null
                                statusNotice = null
                                quoteState = UploadQuoteState.Idle
                                meshStage = MeshConversionStage.NO_FILE
                            }
                        },
                        modifier = Modifier.testTag("upload_kind_${assetKind.name.lowercase()}"),
                    )
                }
            }

            Text(
                text = "${kind.title} · ${kind.extensionsLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
            )
            Text(
                text = kind.hint,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            ThemedSectionTitle("2. Choose Local File")
            if (kind == UploadAssetKind.IMAGE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_pick_photo_btn"),
                    ) {
                        Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.commerce_mesh_upload_photo_picker))
                    }
                    OutlinedButton(
                        onClick = { documentPicker.launch(arrayOf("image/*", "*/*")) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("upload_pick_file_btn"),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.commerce_mesh_upload_files_tga_j2k))
                    }
                }
            } else {
                OutlinedButton(
                    onClick = { documentPicker.launch(mimeFilterForKind(kind)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_pick_file_btn"),
                ) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (fileName.isBlank()) {
                            stringResource(R.string.upload_choose_file, kind.shortLabel)
                        } else {
                            stringResource(R.string.upload_selected_file, fileName)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            parseError?.let { err ->
                Text(
                    text = err,
                    color = cs.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_parse_error"),
                )
            }

            if (kind == UploadAssetKind.MESH) {
                ColladaToGltfPipelineCard(
                    fileName = fileName,
                    rawByteSize = rawBytes?.size ?: 0,
                    stage = meshStage,
                    options = colladaOptions,
                    meshInspection = inspection as? AssetInspection.Mesh,
                    onOptionsChanged = { nextOpts ->
                        colladaOptions = nextOpts
                        quoteState = UploadQuoteState.Idle
                        if (rawBytes != null && AssetUploadLogic.isColladaSource(fileName, rawBytes!!)) {
                            meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION
                            statusNotice = "Conversion options updated — tap Convert .dae → glTF 2.0 before uploading."
                        }
                    },
                    onRunConversion = {
                        val bytes = rawBytes
                        if (bytes != null) {
                            runColladaConversion(bytes, fileName.ifBlank { "mesh.dae" }, colladaOptions)
                        }
                    },
                    onExportGlb = {
                        val suggested = (assetName.ifBlank { "converted_mesh" }) + ".glb"
                        glbSaver.launch(suggested)
                    },
                )
            } else {
                inspection?.let { info ->
                    NonMeshAssetInspectionCard(
                        inspection = info,
                        imagePreviewBitmap = imagePreviewBitmap,
                    )
                }
            }
        }
    }

    val metadataAndUploadPane: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ThemedSectionTitle(stringResource(R.string.upload_section_details))

            // Grid upload capability status pill
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (hasUploadCap) lp.ok.copy(alpha = 0.14f) else cs.surfaceContainerHighest,
                border = BorderStroke(1.dp, if (hasUploadCap) lp.ok.copy(alpha = 0.5f) else cs.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("upload_grid_capability_pill"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = if (hasUploadCap) Icons.Filled.CheckCircle else Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = if (hasUploadCap) lp.ok else cs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (hasUploadCap) {
                            stringResource(R.string.upload_grid_ready, targetFolderName)
                        } else if (connState == ConnectionState.CONNECTED) {
                            stringResource(R.string.upload_grid_no_cap)
                        } else {
                            stringResource(R.string.upload_grid_offline)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurface,
                    )
                }
            }

            if (initialFolderId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedHudChip(
                        label = stringResource(R.string.upload_folder_current),
                        active = useCurrentFolder,
                        onClick = {
                            useCurrentFolder = true
                            quoteState = UploadQuoteState.Idle
                        },
                        modifier = Modifier.testTag("upload_folder_current"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.upload_folder_default, kind.defaultFolderLabel),
                        active = !useCurrentFolder,
                        onClick = {
                            useCurrentFolder = false
                            quoteState = UploadQuoteState.Idle
                        },
                        modifier = Modifier.testTag("upload_folder_default"),
                    )
                }
            }

            OutlinedTextField(
                value = assetName,
                onValueChange = {
                    assetName = it.take(63)
                    quoteState = UploadQuoteState.Idle
                },
                label = { Text(stringResource(R.string.commerce_mesh_upload_inventory_item_name)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                    .testTag("upload_name_input"),
            )
            OutlinedTextField(
                value = assetDesc,
                onValueChange = {
                    assetDesc = it.take(127)
                    quoteState = UploadQuoteState.Idle
                },
                label = { Text(stringResource(R.string.commerce_mesh_upload_description)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                    .testTag("upload_desc_input"),
            )

            Text(
                text = stringResource(R.string.commerce_mesh_upload_next_owner_permissions),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.upload_perm_modify),
                    active = permModify,
                    onClick = {
                        permModify = !permModify
                        quoteState = UploadQuoteState.Idle
                    },
                    modifier = Modifier.testTag("upload_perm_modify"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.upload_perm_copy),
                    active = permCopy,
                    onClick = {
                        permCopy = !permCopy
                        if (!permCopy && !permTransfer) permTransfer = true
                        quoteState = UploadQuoteState.Idle
                    },
                    modifier = Modifier.testTag("upload_perm_copy"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.upload_perm_transfer),
                    active = permTransfer,
                    onClick = {
                        permTransfer = !permTransfer
                        if (!permCopy && !permTransfer) permCopy = true
                        quoteState = UploadQuoteState.Idle
                    },
                    modifier = Modifier.testTag("upload_perm_transfer"),
                )
            }

            statusNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_status_notice"),
                )
            }

            if (quoteState is UploadQuoteState.Quoting) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth().testTag("upload_quoting_state"),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(R.string.upload_quoting_label, kind.shortLabel),
                )
            }

            if (uploading) {
                LinkpointLoadingState(
                    modifier = Modifier.fillMaxWidth(),
                    layout = LinkpointLoadingLayout.Block,
                    label = stringResource(R.string.upload_progress_label, kind.shortLabel),
                )
            }

            uploadError?.let { err ->
                Text(
                    text = err,
                    color = cs.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.linkpointPoliteStatus().testTag("upload_error_text"),
                )
            }

            val displayedFee = AssetUploadLogic.quoteFeeForDisplay(kind, quoteState)
            val costLabel = when {
                displayedFee == null -> stringResource(R.string.upload_cost_quote_fee)
                displayedFee > 0 -> pluralStringResource(
                    R.plurals.upload_cost_linden,
                    displayedFee,
                    displayedFee,
                )
                else -> stringResource(R.string.upload_cost_free)
            }
            val buttonLabel = when {
                kind == UploadAssetKind.MESH && meshStage == MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION ->
                    stringResource(R.string.upload_btn_convert_first)
                kind == UploadAssetKind.MESH && meshStage == MeshConversionStage.CONVERTING_COLLADA_TO_GLTF ->
                    stringResource(R.string.upload_btn_converting)
                kind == UploadAssetKind.MESH && (inspection as? AssetInspection.Mesh)?.isColladaSource == true ->
                    stringResource(R.string.upload_btn_converted_mesh, costLabel)
                else -> stringResource(R.string.upload_btn_generic, kind.shortLabel, costLabel)
            }

            Button(
                onClick = requestQuoteAndConfirmUpload,
                enabled = payloadReady && !uploading && quoteState !is UploadQuoteState.Quoting && hasUploadCap,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("upload_submit_btn"),
            ) {
                Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(buttonLabel)
            }

            UploadReceiptsCard(
                receipts = receipts,
                onCopyUuid = { uuid ->
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Asset UUID", uuid.toString()))
                    statusNotice = "Copied UUID $uuid to clipboard."
                },
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isWide = maxWidth >= 820.dp
        ThemedToolPanel(
            title = stringResource(R.string.upload_panel_title),
            subtitle = stringResource(R.string.upload_panel_subtitle),
            onClose = onClose,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = if (isWide) 1160.dp else 720.dp)
                .testTag("asset_upload_screen"),
        ) {
            if (isWide) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.15f)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        sourceAndConversionPane()
                    }
                    Box(
                        modifier = Modifier
                            .weight(0.85f)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        metadataAndUploadPane()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    sourceAndConversionPane()
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                    metadataAndUploadPane()
                }
            }
        }
    }
}

private fun iconForKind(kind: UploadAssetKind): ImageVector = when (kind) {
    UploadAssetKind.MESH -> Icons.Filled.ViewInAr
    UploadAssetKind.IMAGE -> Icons.Filled.Image
    UploadAssetKind.ANIMATION -> Icons.Filled.Animation
    UploadAssetKind.SOUND -> Icons.Filled.AudioFile
    UploadAssetKind.MATERIAL -> Icons.Filled.AutoAwesome
    UploadAssetKind.TEXT -> Icons.Filled.Description
}

private fun mimeFilterForKind(kind: UploadAssetKind): Array<String> = when (kind) {
    UploadAssetKind.MESH -> arrayOf("*/*")
    UploadAssetKind.IMAGE -> arrayOf("image/*", "*/*")
    UploadAssetKind.ANIMATION -> arrayOf("*/*")
    UploadAssetKind.SOUND -> arrayOf("audio/*", "*/*")
    UploadAssetKind.MATERIAL -> arrayOf("application/json", "*/*")
    UploadAssetKind.TEXT -> arrayOf("text/*", "*/*")
}
