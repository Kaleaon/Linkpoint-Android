package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.audio.SoundChunkSplicer
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.PromotionDispatchKind
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshPhysicsSource
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

@Stable
internal data class CompanionSoundLslState(
    val baseName: String,
    val scriptName: String,
    val chunkNames: List<String>,
    val chunkDurationsSec: List<Float>,
    val loopPlayback: Boolean,
    val uploadedUuidByChunkName: Map<String, UUID> = emptyMap(),
    val savingToInventory: Boolean = false,
    val savedItemName: String? = null,
    val saveError: String? = null,
) {
    val linkedUuidCount: Int
        get() = chunkNames.count { it in uploadedUuidByChunkName }

    fun resolvedScriptSource(): String {
        val identifiers = chunkNames.map { name ->
            uploadedUuidByChunkName[name]?.toString() ?: name
        }
        return SoundChunkSplicer.generateLslSequentialPlayerScript(
            soundReferences = identifiers,
            chunkDurationsSec = chunkDurationsSec,
            baseName = baseName,
            loop = loopPlayback,
        )
    }
}

@Stable
internal class AssetUploadUiState(
    private val host: ViewerHost,
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val audioTranscoder: AudioUploadTranscoder,
    val bulkController: BulkUploadController,
    bulkPickerAutoLaunchedState: MutableState<Boolean>,
    initialAssetDesc: String,
    initialPermModify: Boolean,
    initialPermCopy: Boolean,
    initialPermTransfer: Boolean,
    useCurrentFolderState: MutableState<Boolean>,
    private val transcodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    var kind by mutableStateOf(UploadAssetKind.MESH)
    var fileName by mutableStateOf("")
    var assetName by mutableStateOf("")
    var assetDesc by mutableStateOf(initialAssetDesc)
    var rawBytes by mutableStateOf<ByteArray?>(null)

    var colladaOptions by mutableStateOf(ColladaToGltfOptions())
    var meshUploadOptions by mutableStateOf(MeshUploadOptions())
    var meshReencodeJob by mutableStateOf<Job?>(null)
    var meshStage by mutableStateOf(MeshConversionStage.NO_FILE)

    var bvhOptions by mutableStateOf(BvhEncodeOptions())

    var inspection by mutableStateOf<AssetInspection?>(null)
    var arPreviewSubject by mutableStateOf<ArSpatialInspectorSubject?>(null)
    var imagePreviewBitmap by mutableStateOf<Bitmap?>(null)
    var transcodingBusy by mutableStateOf(false)
    var parseError by mutableStateOf<String?>(null)
    var statusNotice by mutableStateOf<String?>(null)
    var sharedBannerKind by mutableStateOf<UploadAssetKind?>(null)
    var sharedSourceLabel by mutableStateOf<String?>(null)

    var bulkPickerAutoLaunched: Boolean by bulkPickerAutoLaunchedState

    var permModify by mutableStateOf(initialPermModify)
    var permCopy by mutableStateOf(initialPermCopy)
    var permTransfer by mutableStateOf(initialPermTransfer)
    var permManuallyEdited by mutableStateOf(false)
    var useCurrentFolder: Boolean by useCurrentFolderState

    var quoteState by mutableStateOf<UploadQuoteState>(UploadQuoteState.Idle)
    var uploading by mutableStateOf(false)
    var uploadError by mutableStateOf<String?>(null)
    var receipts by mutableStateOf<List<UploadedAssetReceipt>>(emptyList())

    var showCameraCaptureDialog by mutableStateOf(false)
    var showPbrScannerDialog by mutableStateOf(false)
    var showMicRecordDialog by mutableStateOf(false)
    var studioInitialPcm by mutableStateOf<ShortArray?>(null)
    var studioInitialClipName by mutableStateOf<String?>(null)
    var pendingSoundLslScript by mutableStateOf<CompanionSoundLslState?>(null)
    var promotingLocalTextureId by mutableStateOf<UUID?>(null)
    var promotingLocalTextureName by mutableStateOf<String?>(null)
    var pbrPackSession by mutableStateOf<PbrPackUploadSession?>(null)

    fun clearBulkQueue() {
        bulkController.clear()
        pendingSoundLslScript = null
    }

    fun recordUploadedReceipt(receipt: UploadedAssetReceipt) {
        receipts = listOf(receipt) + receipts.take(19)
        val activeLsl = pendingSoundLslScript ?: return
        if (receipt.kind == UploadAssetKind.SOUND && receipt.name in activeLsl.chunkNames) {
            pendingSoundLslScript = activeLsl.copy(
                uploadedUuidByChunkName = activeLsl.uploadedUuidByChunkName + (receipt.name to receipt.assetId),
            )
        }
    }

    fun stageMultiChunkSoundExport(export: SoundStudioMultiChunkExport) {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        invalidateQuote()
        kind = UploadAssetKind.SOUND
        rawBytes = null
        inspection = null
        imagePreviewBitmap = null
        meshStage = MeshConversionStage.NO_FILE
        pendingSoundLslScript = if (export.includeLslScript && export.lslScriptSource.isNotBlank()) {
            CompanionSoundLslState(
                baseName = export.baseName,
                scriptName = export.lslScriptName,
                chunkNames = export.chunks.map { it.plan.suggestedName },
                chunkDurationsSec = export.chunks.map { it.plan.durationSec },
                loopPlayback = export.loopPlayback,
            )
        } else {
            null
        }
        bulkController.enqueueSoundChunks(
            chunks = export.chunks,
            bvhOptions = bvhOptions,
            onBeforeEnqueue = {
                parseError = null
                uploadError = null
                invalidateQuote()
            },
        )
        statusNotice = ctx.resources.getQuantityString(
            R.plurals.upload_sound_studio_chunks_queued_notice,
            export.chunks.size,
            export.chunks.size,
        )
    }

    fun saveCompanionLslScriptToInventory(
        inventory: InventoryState,
        targetFolderId: UUID?,
    ) {
        val current = pendingSoundLslScript ?: return
        if (current.savingToInventory) return
        val folderId = targetFolderId
            ?: inventory.personalSystemFolder(10)?.id
            ?: inventory.rootId
        if (folderId == null) {
            pendingSoundLslScript = current.copy(
                saveError = ctx.getString(R.string.upload_sound_studio_lsl_save_no_folder),
            )
            return
        }
        pendingSoundLslScript = current.copy(savingToInventory = true, saveError = null)
        scope.launch {
            val result = runCatchingCancellable {
                val created = host.session.createScriptAsync(
                    folderId = folderId,
                    name = current.scriptName.take(63),
                    description = ctx.getString(
                        R.string.upload_sound_studio_lsl_script_description,
                        current.baseName,
                    ).take(127),
                )
                val compileResult = host.session.saveAgentScript(
                    itemId = created.id,
                    source = current.resolvedScriptSource(),
                    scriptName = current.scriptName.take(63),
                )
                created to compileResult
            }
            result.onSuccess { (created, compileResult) ->
                val latest = pendingSoundLslScript
                if (compileResult.compiled) {
                    if (latest != null) {
                        pendingSoundLslScript = latest.copy(
                            savingToInventory = false,
                            savedItemName = created.name,
                            saveError = null,
                        )
                    }
                    statusNotice = ctx.getString(R.string.upload_sound_studio_lsl_saved_notice, created.name)
                } else {
                    val errText = compileResult.errors.joinToString("; ")
                        .ifBlank { ctx.getString(R.string.upload_sound_studio_lsl_save_failed) }
                    if (latest != null) {
                        pendingSoundLslScript = latest.copy(
                            savingToInventory = false,
                            saveError = errText,
                        )
                    }
                }
            }.onFailure { err ->
                val latest = pendingSoundLslScript
                if (latest != null) {
                    pendingSoundLslScript = latest.copy(
                        savingToInventory = false,
                        saveError = err.toUserFacingError(
                            context = ctx,
                            fallbackResId = R.string.upload_sound_studio_lsl_save_failed,
                            logTag = "MeshUploadDialog",
                        ),
                    )
                }
            }
        }
    }

    fun invalidateQuote() {
        if (quoteState !is UploadQuoteState.Idle) {
            quoteState = UploadQuoteState.Idle
        }
        val currentMesh = inspection as? AssetInspection.Mesh
        if (currentMesh?.quotedAssetResourcesXml != null) {
            inspection = currentMesh.copy(quotedAssetResourcesXml = null)
        }
        pbrPackSession?.let { activePack ->
            if (activePack.quotedMaps.isNotEmpty() || activePack.quotedMaterial != null) {
                pbrPackSession = activePack.invalidateQuotes()
            }
        }
    }

    fun runColladaConversion(
        bytes: ByteArray,
        pickedName: String,
        options: ColladaToGltfOptions,
        uploadOptions: MeshUploadOptions = meshUploadOptions,
    ) {
        meshReencodeJob?.cancel()
        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
        parseError = null
        statusNotice = null
        invalidateQuote()
        meshReencodeJob = scope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    Result.success(
                        AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                            daeBytes = bytes,
                            fileName = pickedName,
                            options = options,
                            gltfCache = host.caches.gltfAssets,
                            meshUploadOptions = uploadOptions,
                        ),
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            result.onSuccess { mesh ->
                inspection = mesh
                meshStage = MeshConversionStage.GLTF_READY
                val conv = mesh.conversionResult
                statusNotice = if (conv != null) {
                    ctx.getString(
                        R.string.commerce_upload_notice_collada_converted,
                        LocaleFormatters.directionalArrow(),
                        AssetUploadLogic.formatByteSize(mesh.llMeshBytes.size),
                        conv.conversionMs,
                    )
                } else {
                    ctx.getString(R.string.commerce_upload_notice_collada_converted_simple)
                }
            }.onFailure { err ->
                inspection = null
                meshStage = MeshConversionStage.CONVERSION_FAILED
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackMessage = ctx.getString(
                        R.string.commerce_upload_error_collada_conversion_failed,
                        LocaleFormatters.directionalArrow(),
                    ),
                    logTag = "MeshUploadDialog",
                )
            }
        }
    }

    fun applyMeshUploadOptions(nextOptions: MeshUploadOptions) {
        meshUploadOptions = nextOptions
        invalidateQuote()
        parseError = null
        val currentMesh = inspection as? AssetInspection.Mesh ?: return
        meshReencodeJob?.cancel()
        meshReencodeJob = scope.launch {
            val reencoded = withContext(Dispatchers.Default) {
                try {
                    Result.success(AssetUploadLogic.reencodePreparedMesh(currentMesh, nextOptions))
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            reencoded.onSuccess { updatedMesh ->
                inspection = updatedMesh
            }.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.commerce_upload_error_parse_gltf,
                    logTag = "MeshUploadDialog",
                )
            }
        }
    }

    fun runBvhEncode(bytes: ByteArray, pickedName: String, options: BvhEncodeOptions) {
        parseError = null
        statusNotice = null
        invalidateQuote()
        scope.launch {
            runBvhEncodeWithBusyGuard(
                ctx = ctx,
                bytes = bytes,
                pickedName = pickedName,
                options = options,
                onBusyChange = { transcodingBusy = it },
                onSuccess = { info, notice ->
                    inspection = info
                    statusNotice = notice
                },
                onFailure = { errorMessage ->
                    inspection = null
                    statusNotice = null
                    parseError = errorMessage
                },
            )
        }
    }

    fun ingestPickedUri(
        uri: Uri,
        preferredKind: UploadAssetKind?,
        overrideDisplayName: String? = null,
        deleteFileAfterRead: File? = null,
    ) {
        parseError = null
        uploadError = null
        statusNotice = null
        invalidateQuote()
        val fallbackKind = kind
        scope.launch {
            transcodingBusy = true
            val ingestionResult = withContext(Dispatchers.IO) {
                var resolvedKindForError = preferredKind
                try {
                    val metadata = queryPickedUriMetadata(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                        overrideDisplayName = overrideDisplayName,
                    )
                    val resolvedName = metadata.displayName
                    val reportedSize = metadata.reportedSizeBytes

                    val activeTier = host.deviceTierState.value
                    val preReadLimit = if (preferredKind != null) {
                        AssetUploadLogic.maxIngestionBytes(preferredKind, activeTier)
                    } else {
                        AssetUploadLogic.maxAnyIngestionBytes(activeTier)
                    }
                    if (reportedSize != null && reportedSize > preReadLimit) {
                        val errKind = preferredKind ?: UploadAssetKind.MESH
                        return@withContext PickedUriIngestion.Failure(
                            AssetUploadLogic.formatTooLargeError(errKind, preReadLimit),
                        )
                    }

                    val headerMaxBytes = if (preferredKind == UploadAssetKind.IMAGE) {
                        16
                    } else {
                        AssetUploadLogic.HEADER_SNIFF_MAX_BYTES
                    }
                    val headerBytes = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        AssetUploadLogic.readHeaderBytes(stream, maxHeaderBytes = headerMaxBytes)
                    } ?: ByteArray(0)
                    if (headerBytes.isEmpty()) {
                        return@withContext PickedUriIngestion.Failure(ctx.getString(R.string.commerce_upload_error_selected_file_empty))
                    }

                    val resolvedKind = if (preferredKind == UploadAssetKind.IMAGE) {
                        UploadAssetKind.IMAGE
                    } else {
                        AssetUploadLogic.detectKind(resolvedName, headerBytes, fallbackKind)
                    }
                    resolvedKindForError = resolvedKind

                    val maxBytes = AssetUploadLogic.maxIngestionBytes(resolvedKind, activeTier)
                    if (reportedSize != null && reportedSize > maxBytes) {
                        return@withContext PickedUriIngestion.Failure(
                            AssetUploadLogic.formatTooLargeError(resolvedKind, maxBytes),
                        )
                    }

                    if (resolvedKind == UploadAssetKind.IMAGE) {
                        val imageOpts = J2kEncodeOptions(maxDimension = host.session.localTextures.maxDimension)
                        val (info, preview) = decodePickedImage(
                            ctx = ctx,
                            uri = uri,
                            fileName = resolvedName,
                            headerBytes = headerBytes,
                            reportedSize = reportedSize,
                            maxBytes = maxBytes,
                            options = imageOpts,
                        )
                        PickedUriIngestion.ImageReady(
                            fileName = resolvedName,
                            inspection = info,
                            previewBitmap = preview,
                        )
                    } else {
                        val readResult = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                            AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                        } ?: BoundedReadResult.Empty
                        when (readResult) {
                            BoundedReadResult.Empty ->
                                PickedUriIngestion.Failure(ctx.getString(R.string.commerce_upload_error_selected_file_empty))

                            is BoundedReadResult.TooLarge ->
                                PickedUriIngestion.Failure(
                                    AssetUploadLogic.formatTooLargeError(resolvedKind, readResult.maxBytes),
                                )

                            is BoundedReadResult.Success ->
                                PickedUriIngestion.RawAssetReady(
                                    fileName = resolvedName,
                                    kind = resolvedKind,
                                    bytes = readResult.bytes,
                                )
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (tooLarge: AssetTooLargeStreamException) {
                    val errKind = resolvedKindForError ?: UploadAssetKind.IMAGE
                    PickedUriIngestion.Failure(
                        AssetUploadLogic.formatTooLargeError(errKind, tooLarge.maxBytes),
                    )
                } catch (err: Exception) {
                    PickedUriIngestion.Failure(
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = R.string.commerce_upload_error_load_selected_asset,
                            logTag = "MeshUploadDialog",
                        ),
                    )
                } finally {
                    deleteFileAfterRead?.let { staged ->
                        val _ = runCatchingCancellable { staged.delete() }
                    }
                }
            }

            when (ingestionResult) {
                is PickedUriIngestion.Failure -> {
                    transcodingBusy = false
                    parseError = ingestionResult.message
                    rawBytes = null
                    inspection = null
                    imagePreviewBitmap = null
                    meshStage = MeshConversionStage.NO_FILE
                }

                is PickedUriIngestion.ImageReady -> {
                    transcodingBusy = false
                    fileName = ingestionResult.fileName
                    assetName = ingestionResult.fileName.substringBeforeLast('.')
                        .ifBlank { ingestionResult.fileName }
                        .take(63)
                    kind = UploadAssetKind.IMAGE
                    rawBytes = null
                    meshStage = MeshConversionStage.NO_FILE
                    inspection = ingestionResult.inspection
                    imagePreviewBitmap = ingestionResult.previewBitmap
                    val j2cSize = ingestionResult.inspection.encodedJ2cBytes?.size ?: 0
                    statusNotice = ctx.getString(
                        R.string.commerce_upload_notice_encoded_j2c,
                        ingestionResult.inspection.encodedWidthPx,
                        ingestionResult.inspection.encodedHeightPx,
                        AssetUploadLogic.formatByteSize(j2cSize),
                    )
                }

                is PickedUriIngestion.RawAssetReady -> {
                    transcodingBusy = false
                    val pickedName = ingestionResult.fileName
                    val bytes = ingestionResult.bytes
                    val resolvedKind = ingestionResult.kind

                    fileName = pickedName
                    assetName = pickedName.substringBeforeLast('.').ifBlank { pickedName }.take(63)
                    rawBytes = bytes
                    imagePreviewBitmap = null
                    kind = resolvedKind

                    when (resolvedKind) {
                        UploadAssetKind.MESH -> {
                            meshUploadOptions = MeshUploadOptions()
                            if (AssetUploadLogic.isColladaSource(pickedName, bytes)) {
                                runColladaConversion(bytes, pickedName, colladaOptions, MeshUploadOptions())
                            } else {
                                meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
                                val result = withContext(Dispatchers.Default) {
                                    try {
                                        Result.success(
                                            AssetUploadLogic.prepareDirectGltfMesh(
                                                bytes = bytes,
                                                fileName = pickedName,
                                                meshUploadOptions = MeshUploadOptions(),
                                            ),
                                        )
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (err: Exception) {
                                        Result.failure(err)
                                    }
                                }
                                result.onSuccess { mesh ->
                                    inspection = mesh
                                    rawBytes = null
                                    meshStage = MeshConversionStage.DIRECT_GLTF_READY
                                    statusNotice = ctx.resources.getQuantityString(
                                        R.plurals.commerce_upload_notice_packaged_mesh,
                                        mesh.lodPackage.highTriangles,
                                        mesh.lodPackage.highTriangles,
                                        mesh.lodPackage.physicsHullVertices,
                                    )
                                }.onFailure { err ->
                                    inspection = null
                                    rawBytes = null
                                    meshStage = MeshConversionStage.CONVERSION_FAILED
                                    parseError = err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.commerce_upload_error_parse_gltf,
                                        logTag = "MeshUploadDialog",
                                    )
                                }
                            }
                        }

                        UploadAssetKind.IMAGE -> Unit

                        UploadAssetKind.ANIMATION -> {
                            meshStage = MeshConversionStage.NO_FILE
                            runBvhEncode(bytes, pickedName, bvhOptions)
                        }

                        UploadAssetKind.SOUND -> {
                            meshStage = MeshConversionStage.NO_FILE
                            val studioWav = if (!WavPcmParser.isOggContainer(bytes)) {
                                withContext(transcodeDispatcher) {
                                    runCatchingCancellable { WavPcmParser.parseAndNormalizeForStudio(bytes) }.getOrNull()
                                }
                            } else {
                                null
                            }
                            if (studioWav != null && studioWav.durationSec > WavPcmParser.SL_MAX_SOUND_DURATION_SEC + 0.05f) {
                                rawBytes = null
                                inspection = null
                                parseError = null
                                studioInitialPcm = studioWav.pcm16Mono44100
                                studioInitialClipName = pickedName.substringBeforeLast('.').ifBlank { pickedName }
                                showMicRecordDialog = true
                                statusNotice = ctx.getString(
                                    R.string.upload_sound_studio_opened_long_wav,
                                    studioWav.durationSec,
                                )
                            } else {
                                runSoundTranscodeWithBusyGuard(
                                    ctx = ctx,
                                    audioTranscoder = audioTranscoder,
                                    bytes = bytes,
                                    fileName = pickedName,
                                    onBusyChange = { transcodingBusy = it },
                                    onOutcome = { soundInspection, notice, error ->
                                        inspection = soundInspection
                                        rawBytes = null
                                        statusNotice = notice
                                        parseError = error
                                    },
                                )
                            }
                        }

                        UploadAssetKind.MATERIAL -> {
                            meshStage = MeshConversionStage.NO_FILE
                            val res = withContext(Dispatchers.Default) {
                                runCatchingCancellable { AssetUploadLogic.inspectMaterial(bytes) }
                            }
                            res.onSuccess { inspection = it }
                                .onFailure { err ->
                                    inspection = null
                                    parseError = err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.commerce_upload_error_invalid_material_json,
                                        logTag = "MeshUploadDialog",
                                    )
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
        }
    }

    fun enqueueBulkUris(
        uris: List<Uri>,
        preferredKind: UploadAssetKind?,
        displayNames: List<String?> = emptyList(),
        stagedPaths: List<String?> = emptyList(),
    ) {
        bulkController.enqueueUris(
            uris = uris,
            preferredKind = preferredKind,
            bvhOptions = bvhOptions,
            displayNames = displayNames,
            stagedPaths = stagedPaths,
            onBeforeEnqueue = {
                parseError = null
                uploadError = null
                statusNotice = null
                invalidateQuote()
            },
        )
    }

    fun applyStagedPbrPack(staged: Result<PbrPackUploadSession?>) {
        val pack = staged.getOrNull()
        kind = UploadAssetKind.MATERIAL
        if (pack != null) {
            fileName = "${pack.packName}.gltf"
            assetName = pack.packName
            rawBytes = null
            inspection = null
            imagePreviewBitmap = null
            meshStage = MeshConversionStage.NO_FILE
            pbrPackSession = pack
            statusNotice = ctx.getString(R.string.upload_pbr_pack_banner, pack.packName)
        } else {
            pbrPackSession = null
            parseError = staged.exceptionOrNull()?.toUserFacingError(
                context = ctx,
                fallbackResId = R.string.world_build_studio_local_texture_load_failed,
                logTag = "MeshUploadDialog",
            ) ?: ctx.getString(R.string.world_build_studio_local_texture_load_failed)
        }
    }

    fun resetBeforePbrStaging() {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        invalidateQuote()
    }

    fun ingestSynthesizedPbrMaps(maps: SynthesizedPbrMaps, displayName: String) {
        resetBeforePbrStaging()
        scope.launch {
            transcodingBusy = true
            val staged = try {
                val maxDim = host.session.localTextures.maxDimension
                withContext(transcodeDispatcher) {
                    runCatchingCancellable {
                        PbrPackUploadSession.fromSynthesizedMaps(
                            packName = displayName,
                            maps = maps,
                            maxDimension = maxDim,
                        )
                    }
                }
            } finally {
                transcodingBusy = false
            }
            applyStagedPbrPack(staged)
        }
    }

    fun ingestCapturedImageBytes(
        pngBytes: ByteArray,
        displayName: String,
        localTextureId: UUID? = null,
        localTextureDisplayName: String? = null,
    ) {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = localTextureId
        promotingLocalTextureName = localTextureDisplayName
        invalidateQuote()
        scope.launch {
            transcodingBusy = true
            val encodedResult = try {
                val imageOpts = J2kEncodeOptions(maxDimension = host.session.localTextures.maxDimension)
                withContext(transcodeDispatcher) {
                    runCatchingCancellable {
                        decodeAndEncodeImageForUpload(
                            pngBytes,
                            displayName,
                            options = imageOpts,
                            decodeImageError = { name ->
                                ctx.getString(R.string.commerce_upload_error_decode_image_file, name)
                            },
                        )
                    }
                }
            } finally {
                transcodingBusy = false
            }
            encodedResult.onSuccess { (info, preview) ->
                kind = UploadAssetKind.IMAGE
                fileName = displayName
                assetName = (localTextureDisplayName ?: displayName.substringBeforeLast('.'))
                    .ifBlank { displayName }
                    .take(63)
                rawBytes = null
                meshStage = MeshConversionStage.NO_FILE
                inspection = info
                imagePreviewBitmap = preview
                val j2cSize = info.encodedJ2cBytes?.size ?: 0
                statusNotice = ctx.getString(
                    R.string.commerce_upload_notice_encoded_j2c,
                    info.encodedWidthPx,
                    info.encodedHeightPx,
                    AssetUploadLogic.formatByteSize(j2cSize),
                )
            }.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.world_build_studio_local_texture_load_failed,
                    logTag = "MeshUploadDialog",
                )
                rawBytes = null
                inspection = null
                imagePreviewBitmap = null
            }
        }
    }

    fun ingestRecordedSoundWav(
        wavBytes: ByteArray,
        displayName: String,
    ) {
        clearBulkQueue()
        parseError = null
        uploadError = null
        statusNotice = null
        sharedBannerKind = null
        sharedSourceLabel = null
        promotingLocalTextureId = null
        promotingLocalTextureName = null
        invalidateQuote()
        kind = UploadAssetKind.SOUND
        fileName = displayName
        assetName = displayName.substringBeforeLast('.').ifBlank { displayName }.take(63)
        rawBytes = wavBytes
        imagePreviewBitmap = null
        meshStage = MeshConversionStage.NO_FILE
        scope.launch {
            runSoundTranscodeWithBusyGuard(
                ctx = ctx,
                audioTranscoder = audioTranscoder,
                bytes = wavBytes,
                fileName = displayName,
                onBusyChange = { transcodingBusy = it },
                onOutcome = { soundInspection, notice, error ->
                    inspection = soundInspection
                    rawBytes = null
                    statusNotice = notice
                    parseError = error
                },
            )
        }
    }

    suspend fun handlePendingInboundUpload(pending: PendingInboundUpload) {
        when (pending) {
            is PendingInboundUpload.StagedImage -> {
                clearBulkQueue()
                sharedBannerKind = UploadAssetKind.IMAGE
                sharedSourceLabel = pending.sourceAppLabel
                val stagedFile = File(pending.filePath)
                ingestPickedUri(
                    uri = Uri.fromFile(stagedFile),
                    preferredKind = UploadAssetKind.IMAGE,
                    overrideDisplayName = pending.displayName,
                    deleteFileAfterRead = stagedFile,
                )
            }

            is PendingInboundUpload.StagedImageBatch -> {
                clearBulkQueue()
                bulkController.batchDirPath = pending.batchDirPath
                sharedBannerKind = UploadAssetKind.IMAGE
                sharedSourceLabel = pending.sourceAppLabel
                val uris = pending.items.map { Uri.fromFile(File(it.filePath)) }
                val names = pending.items.map { it.displayName }
                val paths = pending.items.map { it.filePath }
                enqueueBulkUris(
                    uris = uris,
                    preferredKind = UploadAssetKind.IMAGE,
                    displayNames = names,
                    stagedPaths = paths,
                )
            }

            PendingInboundUpload.OpenTextureMode -> {
                clearBulkQueue()
                kind = UploadAssetKind.IMAGE
                sharedBannerKind = null
                sharedSourceLabel = null
                promotingLocalTextureId = null
                promotingLocalTextureName = null
            }

            is PendingInboundUpload.LocalTexturePromotion -> {
                val resolved = resolveLocalTexturePromotionPngBytes(host, pending.localTextureId)
                if (resolved != null) {
                    val (entry, pngBytes) = resolved
                    ingestCapturedImageBytes(pngBytes, "${entry.displayName}.png", entry.id, entry.displayName)
                } else {
                    clearBulkQueue()
                    kind = UploadAssetKind.IMAGE
                    promotingLocalTextureId = null
                    promotingLocalTextureName = null
                    parseError = ctx.getString(R.string.world_build_studio_local_texture_load_failed)
                }
            }

            is PendingInboundUpload.LocalPbrMaterialPromotion -> {
                resetBeforePbrStaging()
                transcodingBusy = true
                val encodedPack = try {
                    withContext(transcodeDispatcher) {
                        runCatchingCancellable { PbrPackUploadCoordinator.stageLocalPbrMaterial(host, pending.localMaterialId) }
                    }
                } finally {
                    transcodingBusy = false
                }
                applyStagedPbrPack(encodedPack)
            }

            is PendingInboundUpload.LocalMeshPromotion -> {
                clearBulkQueue()
                kind = UploadAssetKind.MESH
                sharedBannerKind = null
                sharedSourceLabel = null
                promotingLocalTextureId = null
                promotingLocalTextureName = null
                imagePreviewBitmap = null
                parseError = null
                uploadError = null
                statusNotice = null
                invalidateQuote()
                when (
                    val res = resolveLocalMeshPromotion(host, ctx, pending) {
                        meshStage = MeshConversionStage.CONVERTING_COLLADA_TO_GLTF
                    }
                ) {
                    is LocalMeshPromotionResolution.Missing -> parseError = res.errorMessage

                    is LocalMeshPromotionResolution.Collada -> {
                        fileName = res.fileName
                        assetName = res.assetName
                        rawBytes = res.bytes
                        meshUploadOptions = res.options
                        runColladaConversion(res.bytes, res.fileName, colladaOptions, res.options)
                    }

                    is LocalMeshPromotionResolution.DirectGltfSuccess -> {
                        fileName = res.fileName
                        assetName = res.assetName
                        meshUploadOptions = res.options
                        inspection = res.inspection
                        rawBytes = null
                        meshStage = MeshConversionStage.DIRECT_GLTF_READY
                        statusNotice = res.statusNotice
                    }

                    is LocalMeshPromotionResolution.DirectGltfFailure -> {
                        fileName = res.fileName
                        assetName = res.assetName
                        meshUploadOptions = res.options
                        inspection = null
                        rawBytes = null
                        meshStage = MeshConversionStage.CONVERSION_FAILED
                        parseError = res.errorMessage
                    }
                }
            }

            is PendingInboundUpload.SharedText -> {
                clearBulkQueue()
                kind = UploadAssetKind.TEXT
                sharedBannerKind = UploadAssetKind.TEXT
                sharedSourceLabel = null
                val bytes = pending.text.toByteArray(Charsets.UTF_8)
                val cleanTitle = (pending.subject ?: ctx.getString(R.string.commerce_upload_default_shared_note)).take(63)
                fileName = "$cleanTitle.txt"
                assetName = cleanTitle
                rawBytes = bytes
                imagePreviewBitmap = null
                parseError = null
                uploadError = null
                statusNotice = null
                meshStage = MeshConversionStage.NO_FILE
                invalidateQuote()
                inspection = withContext(Dispatchers.Default) {
                    AssetUploadLogic.inspectText(bytes, "$cleanTitle.txt")
                }
            }
        }
    }

    fun handleCustomMeshSlotPicked(
        uri: Uri?,
        targetTier: MeshLodTier?,
        targetPhysics: Boolean,
    ) {
        if (uri == null || (targetTier == null && !targetPhysics)) return
        parseError = null
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                try {
                    val metadata = queryPickedUriMetadata(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                    )
                    val activeTier = host.deviceTierState.value
                    val maxBytes = AssetUploadLogic.maxIngestionBytes(UploadAssetKind.MESH, activeTier)
                    val reported = metadata.reportedSizeBytes
                    if (reported != null && reported > maxBytes) {
                        return@withContext Result.failure(
                            IllegalArgumentException(AssetUploadLogic.formatTooLargeError(UploadAssetKind.MESH, maxBytes)),
                        )
                    }
                    val read = ctx.contentResolver.openInputStream(uri)?.use { stream ->
                        AssetUploadLogic.readStreamBounded(stream, maxBytes = maxBytes)
                    } ?: BoundedReadResult.Empty
                    when (read) {
                        BoundedReadResult.Empty ->
                            Result.failure(
                                IllegalArgumentException(ctx.getString(R.string.commerce_upload_error_selected_file_empty)),
                            )

                        is BoundedReadResult.TooLarge ->
                            Result.failure(
                                IllegalArgumentException(AssetUploadLogic.formatTooLargeError(UploadAssetKind.MESH, read.maxBytes)),
                            )

                        is BoundedReadResult.Success -> Result.success(metadata.displayName to read.bytes)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    Result.failure(err)
                }
            }
            loaded.onFailure { err ->
                parseError = err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.commerce_upload_error_parse_gltf,
                    logTag = "MeshUploadDialog",
                )
            }.onSuccess { (pickedName, bytes) ->
                val parsed = withContext(Dispatchers.Default) {
                    try {
                        Result.success(
                            AssetUploadLogic.parseAndValidateCustomMeshFile(
                                bytes = bytes,
                                fileName = pickedName,
                                colladaOptions = colladaOptions,
                                deviceTier = host.deviceTierState.value,
                            ),
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        Result.failure(err)
                    }
                }
                parsed.onFailure { err ->
                    parseError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_parse_gltf,
                        logTag = "MeshUploadDialog",
                    )
                }.onSuccess { model ->
                    val nextOpts = if (targetPhysics) {
                        meshUploadOptions.copy(
                            physicsSource = MeshPhysicsSource.CUSTOM_FILE,
                            customPhysicsModel = model,
                            customPhysicsFileName = pickedName,
                        )
                    } else {
                        val tier = requireNotNull(targetTier)
                        val existing = meshUploadOptions.lodOption(tier)
                        meshUploadOptions.withLodOption(
                            tier,
                            existing.copy(
                                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                                customModel = model,
                                customFileName = pickedName,
                            ),
                        )
                    }
                    val slotLabel = if (targetPhysics) {
                        ctx.getString(R.string.commerce_upload_mesh_tab_physics)
                    } else {
                        when (requireNotNull(targetTier)) {
                            MeshLodTier.HIGH -> ctx.getString(R.string.commerce_upload_mesh_lod_high)
                            MeshLodTier.MEDIUM -> ctx.getString(R.string.commerce_upload_mesh_lod_medium)
                            MeshLodTier.LOW -> ctx.getString(R.string.commerce_upload_mesh_lod_low)
                            MeshLodTier.LOWEST -> ctx.getString(R.string.commerce_upload_mesh_lod_lowest)
                        }
                    }
                    statusNotice = ctx.getString(R.string.commerce_upload_mesh_custom_file_loaded, pickedName, slotLabel)
                    applyMeshUploadOptions(nextOpts)
                }
            }
        }
    }

    fun handleGlbExportUri(
        uri: Uri,
        token: String?,
    ) {
        val _ = scope.launch {
            val saved = withContext(Dispatchers.IO) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = ctx,
                    uri = uri,
                    token = token,
                    openErrorMessage = ctx.getString(R.string.commerce_upload_error_open_output_stream),
                )
            }
            saved.onSuccess { bytesWritten ->
                statusNotice = ctx.getString(
                    R.string.commerce_upload_notice_saved_glb,
                    AssetUploadLogic.formatByteSize(bytesWritten.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
                )
            }.onFailure { err ->
                uploadError = ctx.getString(
                    R.string.commerce_upload_error_save_glb,
                    err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_write_failed,
                        logTag = "MeshUploadDialog",
                    ),
                )
            }
        }
    }

    fun requestFeeQuote(
        activePbrPack: PbrPackUploadSession?,
        payloadReadyForQuote: Boolean,
        hasUploadCap: Boolean,
        balanceLinden: Int?,
        targetFolderId: UUID?,
    ) {
        val currentInspection = inspection
        if (payloadReadyForQuote && hasUploadCap && !uploading && quoteState !is UploadQuoteState.Quoting) {
            uploadError = null
            quoteState = UploadQuoteState.Quoting
            scope.launch {
                if (balanceLinden == null) {
                    host.session.refreshBalance()
                }
                val cleanName = assetName
                    .ifBlank { ctx.getString(R.string.commerce_upload_default_asset_name) }
                    .take(63)
                val cleanDesc = assetDesc.take(127)
                val permMask = AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer)
                try {
                    if (activePbrPack != null) {
                        val (quotedPack, combinedQuote, notice) = PbrPackUploadCoordinator.quotePackForUi(
                            host = host,
                            session = activePbrPack,
                            packName = cleanName,
                            description = cleanDesc,
                            targetFolderId = targetFolderId,
                            nextOwnerMask = permMask,
                            ctx = ctx,
                        )
                        pbrPackSession = quotedPack
                        quoteState = UploadQuoteState.Quoted(combinedQuote)
                        statusNotice = notice
                    } else {
                        val quote = AssetUploadLogic.requestSingleAssetUploadQuote(
                            session = host.session,
                            kind = kind,
                            inspection = currentInspection,
                            cleanName = cleanName,
                            cleanDesc = cleanDesc,
                            targetFolderId = targetFolderId,
                            permMask = permMask,
                            meshIncompleteMsg = ctx.getString(R.string.commerce_upload_error_mesh_packaging_incomplete),
                            meshUploadOptions = meshUploadOptions,
                            textureTranscoder = { idx, raw ->
                                withContext(Dispatchers.Default) { transcodeEmbeddedTextureToJ2c(raw, index = idx) }
                            },
                            onMeshPreparedForQuote = { updatedMesh -> inspection = updatedMesh },
                        )
                        quoteState = UploadQuoteState.Quoted(quote)
                        statusNotice = ctx.getString(R.string.commerce_upload_notice_quoted, AssetUploadLogic.formatLindenOrPlaceholder(quote.uploadPrice), cleanName)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val friendlyError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.commerce_upload_error_quote_failed,
                        logTag = "MeshUploadDialog",
                    )
                    quoteState = UploadQuoteState.Failed(
                        message = friendlyError,
                        reason = UploadQuoteFailureReason.QuoteFetchFailed(friendlyError),
                    )
                }
            }
        }
    }

    fun executeConfirmedUpload(
        quote: AssetUploadQuote,
        payloadBytes: ByteArray,
        currentInspection: AssetInspection?,
        inventory: InventoryState,
        targetFolderName: String,
    ) {
        if (uploading) return
        uploadError = null
        uploading = true
        quoteState = UploadQuoteState.Uploading(quote)
        host.reportAssetUploadQuoteState(UploadQuoteState.Uploading(quote))
        scope.launch {
            try {
                val result = host.session.confirmAssetUpload(quote = quote, payload = payloadBytes)
                val wasCollada = (currentInspection as? AssetInspection.Mesh)?.isColladaSource == true
                receipts = listOf(
                    UploadedAssetReceipt(
                        kind = kind,
                        name = quote.name,
                        assetId = result.assetId,
                        convertedFromCollada = wasCollada,
                    ),
                ) + receipts.take(9)
                quoteState = UploadQuoteState.Idle
                val resolvedFolderLabel = inventory.folders[result.folderId]?.name ?: targetFolderName
                val activeLocalId = promotingLocalTextureId
                if (activeLocalId != null) {
                    val dispatch = host.completeLocalTexturePromotion(activeLocalId, result.assetId)
                    promotingLocalTextureId = null
                    promotingLocalTextureName = null
                    when (dispatch.kind) {
                        PromotionDispatchKind.FULLY_DISPATCHED -> {
                            statusNotice = ctx.resources.getQuantityString(
                                R.plurals.upload_local_texture_promoted_status,
                                dispatch.dispatchedPrims,
                                quote.name,
                                dispatch.dispatchedPrims,
                            )
                        }

                        PromotionDispatchKind.NOTHING_BOUND -> {
                            statusNotice = ctx.getString(
                                R.string.commerce_upload_notice_uploaded,
                                quote.name,
                                resolvedFolderLabel,
                            )
                        }

                        PromotionDispatchKind.PARTIALLY_DISPATCHED,
                        PromotionDispatchKind.NONE_DISPATCHED,
                        -> {
                            uploadError = ctx.resources.getQuantityString(
                                R.plurals.upload_local_texture_promotion_shortfall_status,
                                dispatch.boundPrims,
                                quote.name,
                                dispatch.dispatchedPrims,
                                dispatch.boundPrims,
                            )
                        }
                    }
                } else {
                    statusNotice = ctx.getString(R.string.commerce_upload_notice_uploaded, quote.name, resolvedFolderLabel)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val nextState = AssetUploadLogic.transitionAfterUploadFailure(e)
                quoteState = nextState
                uploadError = when (nextState) {
                    is UploadQuoteState.Expired -> nextState.reason.formatLocalized(ctx)

                    is UploadQuoteState.Failed -> nextState.reason.formatLocalized(ctx)

                    else -> e.toUserFacingError(
                        context = ctx,
                        fallbackMessage = UploadQuoteFailureReason.UploadFailed(null).formatLocalized(ctx),
                        logTag = "MeshUploadDialog",
                    )
                }
            } finally {
                uploading = false
                host.reportAssetUploadQuoteState(UploadQuoteState.Idle)
            }
        }
    }

    fun executeConfirmedPbrPackUpload(
        packSession: PbrPackUploadSession,
        combinedQuote: AssetUploadQuote,
        ledgerNotices: List<PaymentNotice>,
        spendGuardrails: LindenSpendGuardrailConfig,
        targetFolderId: UUID?,
        targetFolderName: String,
    ) {
        if (uploading) return
        PbrPackUploadCoordinator.launchConfirmedPackUpload(
            scope = scope,
            host = host,
            packSession = packSession,
            combinedQuote = combinedQuote,
            ledger = ledgerNotices,
            guardrailConfig = spendGuardrails,
            description = assetDesc.take(127),
            targetFolderId = targetFolderId,
            targetFolderName = targetFolderName,
            nextOwnerMask = AssetUploadLogic.nextOwnerPermissionsMask(permModify, permCopy, permTransfer),
            ctx = ctx,
            onStart = {
                uploadError = null
                uploading = true
                quoteState = UploadQuoteState.Uploading(combinedQuote)
            },
            onComplete = { ui ->
                pbrPackSession = ui.nextSession
                quoteState = UploadQuoteState.Idle
                ui.receipt?.let { receipts = listOf(it) + receipts.take(9) }
                ui.statusNotice?.let { statusNotice = it }
                ui.uploadError?.let { uploadError = it }
            },
            onFinally = { uploading = false },
        )
    }

    fun confirmAndUpload(
        activePbrPack: PbrPackUploadSession?,
        canConfirmUpload: Boolean,
        inventory: InventoryState,
        targetFolderId: UUID?,
        targetFolderName: String,
        ledgerNotices: List<PaymentNotice>,
        spendGuardrails: LindenSpendGuardrailConfig,
    ) {
        val currentQuote = (quoteState as? UploadQuoteState.Quoted)?.quote
        val currentInspection = inspection
        if (canConfirmUpload && currentQuote != null && !uploading) {
            val payloadBytes = if (activePbrPack == null) {
                AssetUploadLogic.resolveSingleAssetPayloadBytes(kind, currentInspection, rawBytes)
            } else {
                null
            }
            if (activePbrPack == null && (payloadBytes == null || payloadBytes.isEmpty())) {
                uploadError = ctx.getString(R.string.commerce_upload_error_empty_payload)
            } else {
                quoteState = UploadQuoteState.Confirming(currentQuote)
                host.openPaymentModal(
                    PaymentTarget.AssetUploadFee(
                        assetName = activePbrPack?.packName ?: currentQuote.name,
                        assetTypeLabel = kind.shortLabelLocalized(ctx),
                        quotedFeeLinden = activePbrPack?.totalRemainingFeeLinden ?: currentQuote.uploadPrice,
                        targetFolderName = targetFolderName,
                        onConfirmUpload = {
                            if (activePbrPack != null) {
                                executeConfirmedPbrPackUpload(
                                    packSession = activePbrPack,
                                    combinedQuote = currentQuote,
                                    ledgerNotices = ledgerNotices,
                                    spendGuardrails = spendGuardrails,
                                    targetFolderId = targetFolderId,
                                    targetFolderName = targetFolderName,
                                )
                            } else {
                                executeConfirmedUpload(
                                    quote = currentQuote,
                                    payloadBytes = requireNotNull(payloadBytes),
                                    currentInspection = currentInspection,
                                    inventory = inventory,
                                    targetFolderName = targetFolderName,
                                )
                            }
                        },
                        onCancelUpload = {
                            quoteState = AssetUploadLogic.transitionAfterCancel(quoteState)
                            statusNotice = ctx.getString(R.string.commerce_upload_notice_cancelled)
                        },
                    ),
                )
            }
        }
    }

    fun quoteAndConfirmBulkUpload(
        onlyFailed: Boolean,
        hasUploadCap: Boolean,
        inventory: InventoryState,
        targetFolderId: UUID?,
        balanceLinden: Int?,
    ) {
        val resolvedDestLabel = if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: ctx.getString(R.string.upload_folder_current)
        } else {
            ctx.getString(R.string.upload_bulk_dest_default)
        }
        bulkController.quoteAndConfirm(
            onlyFailed = onlyFailed,
            hasUploadCap = hasUploadCap,
            isUploading = uploading,
            assetDesc = assetDesc,
            targetFolderId = targetFolderId,
            resolvedDestLabel = resolvedDestLabel,
            permMask = resolveBulkBatchNextOwnerMask(
                permManuallyEdited = permManuallyEdited,
                permModify = permModify,
                permCopy = permCopy,
                permTransfer = permTransfer,
            ),
            balanceLinden = balanceLinden,
            onStartUploading = { uploading = true },
            onFinishUploading = { uploading = false },
            onStatusNotice = { statusNotice = it },
            onClearUploadError = { uploadError = null },
            onReceiptAdded = ::recordUploadedReceipt,
        )
    }
}

@Composable
internal fun rememberAssetUploadUiState(
    host: ViewerHost,
    initialFolderId: UUID?,
    audioTranscoder: AudioUploadTranscoder,
): AssetUploadUiState {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bulkController = remember(host) {
        BulkUploadControllerStore.getOrCreate(
            host = host,
            context = ctx,
            audioTranscoder = audioTranscoder,
        )
    }
    val bulkPickerAutoLaunchedState = rememberSaveable { mutableStateOf(false) }
    val initialUploadPerms = remember { host.defaultCreationPermissions.value.uploads }
    val useCurrentFolderState = remember(initialFolderId) { mutableStateOf(initialFolderId != null) }
    val initialDesc = remember(ctx) { ctx.getString(R.string.commerce_upload_default_asset_description) }
    return remember(host, bulkController, bulkPickerAutoLaunchedState, useCurrentFolderState) {
        AssetUploadUiState(
            host = host,
            ctx = ctx,
            scope = scope,
            audioTranscoder = audioTranscoder,
            bulkController = bulkController,
            bulkPickerAutoLaunchedState = bulkPickerAutoLaunchedState,
            initialAssetDesc = initialDesc,
            initialPermModify = initialUploadPerms.nextOwnerModify,
            initialPermCopy = initialUploadPerms.nextOwnerCopy,
            initialPermTransfer = initialUploadPerms.nextOwnerTransfer,
            useCurrentFolderState = useCurrentFolderState,
        )
    }
}
