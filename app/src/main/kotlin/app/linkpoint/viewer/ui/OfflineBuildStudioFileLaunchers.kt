package app.linkpoint.viewer.ui

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.world.BuildStudioAsyncAssetResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal enum class PendingPfsOverwriteAction {
    OPEN,
    RECOVER,
}

internal class OfflineBuildStudioFileLaunchers(
    val pfsWorking: Boolean,
    val isExportingCollada: Boolean,
    val launchOpenPfsPicker: () -> Unit,
    val launchSavePfsPicker: () -> Unit,
    val launchRecoverPfs: (discardSessionEdits: Boolean) -> Unit,
    val startColladaExport: (
        targetPrims: List<SimObject>,
        format: OfflineColladaExportFormat,
        policy: PrimToColladaExporter.FaceLimitPolicy,
    ) -> Unit,
)

@Composable
internal fun rememberOfflineBuildStudioFileLaunchers(
    controller: OfflineBuildStudioController?,
    state: OfflineBuildStudioState,
    host: ViewerHost?,
    tierDefaults: DeviceTierDefaults,
    currentDeviceTier: DeviceTier,
    effectiveLocalAssetStore: StudioLocalAssetStore,
    effectiveTextureStore: LocalTextureStore,
    currentFallbackPbrMaterials: Map<UUID, GltfMaterial>,
    currentFallbackBundledAssets: Map<UUID, PfsBundledAsset>,
    onFallbackRetainedAssetsReplaced: (Map<UUID, GltfMaterial>, Map<UUID, PfsBundledAsset>) -> Unit,
    resolvedOfflineBaseMaterialLookup: suspend (UUID) -> GltfMaterial?,
    exportMeshBytesProvider: (UUID) -> ByteArray?,
    exportSculptBytesProvider: (UUID) -> ByteArray?,
    exportBaseMaterialProvider: (UUID) -> GltfMaterial?,
    studioAssetResolver: BuildStudioAsyncAssetResolver,
    colladaAvailableSpaceBytesProvider: ((File) -> Long)?,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
): OfflineBuildStudioFileLaunchers {
    val ctx = LocalContext.current
    val resources = ctx.resources
    val scope = rememberCoroutineScope()

    val latestDeviceTier by rememberUpdatedState(currentDeviceTier)
    val latestFallbackPbrMaterials by rememberUpdatedState(currentFallbackPbrMaterials)
    val latestFallbackBundledAssets by rememberUpdatedState(currentFallbackBundledAssets)
    val latestOnFallbackRetainedAssetsReplaced by rememberUpdatedState(onFallbackRetainedAssetsReplaced)
    val latestOnStatusBannerChange by rememberUpdatedState(onStatusBannerChange)

    var pfsWorking by remember { mutableStateOf(false) }
    var isExportingCollada by remember { mutableStateOf(false) }
    var stagedExportPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingExportFormat by rememberSaveable { mutableStateOf(OfflineColladaExportFormat.SINGLE_DAE) }
    var stagedExportPrimCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportGeometryCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportTriangleCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportFileCount by rememberSaveable { mutableIntStateOf(0) }
    var stagedExportWarningsText by rememberSaveable { mutableStateOf("") }

    val openPfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        latestOnStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val fileName = resolveDocumentDisplayName(ctx, uri)
                        val imported = ctx.contentResolver.openInputStream(uri)?.use { input ->
                            if (controller != null) {
                                controller.importPfs(input)
                            } else {
                                val parsed = PrimforgeProjectCodec.read(
                                    input = input,
                                    limits = tierDefaults.pfsReadLimits,
                                )
                                val _ = LocalScenePrimMapper.restoreBundledLocalTextures(
                                    project = parsed.project,
                                    assetStore = effectiveLocalAssetStore,
                                )
                                val restored = LocalScenePrimMapper.restoreSceneSnapshot(parsed.project.prims)
                                withContext(Dispatchers.Main.immediate) {
                                    latestOnFallbackRetainedAssetsReplaced(
                                        parsed.project.pbrMaterials.toMap(),
                                        parsed.project.assets.filterNot { (id, asset) ->
                                            LocalScenePrimMapper.isManagedLocalPngTexture(id, asset)
                                        },
                                    )
                                    state.replaceSceneObjects(
                                        prims = restored.objects,
                                        clearHistory = true,
                                        notifyMutation = false,
                                        inspectInfoByLocalId = restored.inspectInfoByLocalId,
                                        taskInventoryByLocalId = restored.taskInventoryByLocalId,
                                        faceMaterialOverridesByLocalId = restored.faceMaterialOverridesByLocalId,
                                        faceLegacyMaterialsByLocalId = restored.faceLegacyMaterialsByLocalId,
                                    )
                                }
                                parsed
                            }
                        } ?: error(ctx.getString(R.string.shell_dest_oar_import_open_failed))
                        Result.success(fileName to imported)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                result.fold(
                    onSuccess = { (fileName, imported) ->
                        val label = fileName ?: imported.project.manifest.projectName
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_opened,
                                    label,
                                    imported.project.prims.size,
                                    imported.project.assets.size,
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_failed,
                                    err.toUserFacingError(ctx),
                                ),
                                isError = true,
                            ),
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    val savePfsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pfsWorking = true
        latestOnStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val fallbackProject = if (controller == null) {
                        buildFallbackPrimforgeProject(
                            projectName = OfflineBuildStudioController.DEFAULT_PROJECT_NAME,
                            state = state,
                            textureStore = effectiveTextureStore,
                            retainedPbrMaterials = latestFallbackPbrMaterials,
                            retainedBundledAssets = latestFallbackBundledAssets,
                            baseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                        )
                    } else {
                        null
                    }
                    SafDocumentWriter.writeStream(
                        context = ctx,
                        uri = uri,
                        openErrorMessage = ctx.getString(R.string.shell_dest_oar_open_failed),
                    ) { output ->
                        if (controller != null) {
                            controller.exportPfs(output)
                        } else {
                            PrimforgeProjectCodec.write(
                                project = checkNotNull(fallbackProject),
                                output = output,
                            )
                        }
                    }
                }
                result.fold(
                    onSuccess = { exported ->
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_saved,
                                    exported.primCount,
                                    AssetCacheManager.formatBytes(exported.bytesWritten),
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_failed,
                                    err.toUserFacingError(ctx),
                                ),
                                isError = true,
                            ),
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    val launchOpenPfsPicker: () -> Unit = {
        val _ = openPfsLauncher.safeLaunch(
            arrayOf("application/zip", "application/octet-stream", "*/*"),
        ) {
            latestOnStatusBannerChange(
                BuildStudioStatus(
                    message = ctx.getString(R.string.picker_file_unavailable),
                    isError = true,
                ),
            )
        }
    }

    val launchSavePfsPicker: () -> Unit = {
        val _ = savePfsLauncher.safeLaunch("linkpoint-offline-studio.pfs") {
            latestOnStatusBannerChange(
                BuildStudioStatus(
                    message = ctx.getString(R.string.picker_file_unavailable),
                    isError = true,
                ),
            )
        }
    }

    fun launchRecoverPfs(discardSessionEdits: Boolean = false) {
        val activeController = controller ?: return
        pfsWorking = true
        latestOnStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = try {
                    Result.success(activeController.recoverFromStore(discardSessionEdits = discardSessionEdits))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                result.fold(
                    onSuccess = { recovered ->
                        val primCount = recovered.project?.prims?.size ?: 0
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_recovered,
                                    primCount,
                                    recovered.replayedJournalEntries.size,
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    R.string.shell_dest_pfs_failed,
                                    err.toUserFacingError(ctx),
                                ),
                                isError = true,
                            ),
                        )
                    },
                )
            } finally {
                pfsWorking = false
            }
        }
    }

    LaunchedEffect(stagedExportPath, host) {
        val staged = OfflineColladaExportHelper.resolveStagedFile(ctx.cacheDir, stagedExportPath)
        if (staged != null) {
            OfflineColladaExportHelper.registerActiveStagedFile(staged)
            host?.activeColladaStagedExportPath = staged.absolutePath
        }
    }

    fun releaseActiveStagedExportProtection(path: String?) {
        if (path.isNullOrBlank()) return
        OfflineColladaExportHelper.unregisterActiveStagedFile(path)
        if (host?.activeColladaStagedExportPath == path) {
            host.activeColladaStagedExportPath = null
        }
    }

    fun clearStagedExport(deleteFile: Boolean) {
        val pathToDelete = stagedExportPath
        stagedExportPath = null
        stagedExportPrimCount = 0
        stagedExportGeometryCount = 0
        stagedExportTriangleCount = 0
        stagedExportFileCount = 0
        stagedExportWarningsText = ""
        if (deleteFile && !pathToDelete.isNullOrBlank()) {
            releaseActiveStagedExportProtection(pathToDelete)
            val _ = scope.launch(Dispatchers.IO) {
                OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, pathToDelete)
            }
        }
    }

    fun launchColladaWrite(uri: Uri) {
        val path = stagedExportPath
        val format = pendingExportFormat
        val summary = OfflineColladaExportSummary(
            primCount = stagedExportPrimCount,
            geometryCount = stagedExportGeometryCount,
            triangleCount = stagedExportTriangleCount,
            fileCount = stagedExportFileCount,
            warnings = stagedExportWarningsText
                .split('\n')
                .filter { it.isNotBlank() },
        )
        clearStagedExport(deleteFile = false)
        isExportingCollada = true
        latestOnStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val stagedFile = OfflineColladaExportHelper.resolveStagedFile(ctx.cacheDir, path)
                    if (stagedFile == null || !stagedFile.isFile || !stagedFile.canRead()) {
                        try {
                            val _ = DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                        } catch (_: Exception) {
                            // Best-effort cleanup of empty SAF document when staged cache file is gone.
                        }
                        releaseActiveStagedExportProtection(path)
                        Result.failure(
                            FileNotFoundException(
                                ctx.getString(R.string.shell_saf_open_destination_failed),
                            ),
                        )
                    } else {
                        try {
                            SafDocumentWriter.writeStream(
                                context = ctx,
                                uri = uri,
                                openErrorMessage = ctx.getString(R.string.shell_saf_open_destination_failed),
                            ) { output ->
                                stagedFile.inputStream().use { input ->
                                    val _ = input.copyTo(output)
                                }
                                summary
                            }
                        } finally {
                            OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, path)
                            releaseActiveStagedExportProtection(path)
                        }
                    }
                }
                latestOnStatusBannerChange(
                    result.fold(
                        onSuccess = { completedSummary ->
                            BuildStudioStatus(
                                message = formatOfflineColladaExportSuccess(resources, format, completedSummary),
                                isError = false,
                            )
                        },
                        onFailure = { err ->
                            BuildStudioStatus(
                                message = formatOfflineColladaExportError(resources, err),
                                isError = true,
                            )
                        },
                    ),
                )
            } finally {
                // Also retire the stage if cancellation occurred before the IO block started.
                withContext(NonCancellable + Dispatchers.IO) {
                    OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, path)
                    releaseActiveStagedExportProtection(path)
                }
                isExportingCollada = false
            }
        }
    }

    val exportDaeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(OfflineColladaExportHelper.MIME_TYPE_DAE),
    ) { uri ->
        if (uri != null) {
            launchColladaWrite(uri)
        } else {
            clearStagedExport(deleteFile = true)
        }
    }

    val exportLodZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(OfflineColladaExportHelper.MIME_TYPE_ZIP),
    ) { uri ->
        if (uri != null) {
            launchColladaWrite(uri)
        } else {
            clearStagedExport(deleteFile = true)
        }
    }

    val startColladaExport: (
        targetPrims: List<SimObject>,
        format: OfflineColladaExportFormat,
        policy: PrimToColladaExporter.FaceLimitPolicy,
    ) -> Unit = { targetPrims, format, policy ->
        clearStagedExport(deleteFile = true)
        isExportingCollada = true
        latestOnStatusBannerChange(null)
        val _ = scope.launch {
            val activeStreamingTier = AssetStreamingTier.fromDeviceTier(latestDeviceTier)
            val spaceProvider: (File) -> Long = colladaAvailableSpaceBytesProvider
                ?: { dir -> queryColladaExportAllocatableSpaceBytes(ctx, dir) }
            var producedStage: OfflineStagedColladaExport? = null
            val stagedResult = try {
                val staged = withContext(Dispatchers.IO) {
                    OfflineColladaExportHelper.stageExportToCacheFile(
                        prims = targetPrims,
                        format = format,
                        cacheDir = ctx.cacheDir,
                        faceLimitPolicy = policy,
                        localTextureExists = effectiveLocalAssetStore::hasPng,
                        localTexturePngStreamer = effectiveLocalAssetStore::streamPngTo,
                        availableSpaceBytesProvider = spaceProvider,
                        meshBytesProvider = exportMeshBytesProvider,
                        sculptBytesProvider = exportSculptBytesProvider,
                        decodedMeshProvider = studioAssetResolver::peekMesh,
                        decodedSculptProvider = studioAssetResolver::peekSculpt,
                        baseMaterialProvider = exportBaseMaterialProvider,
                        materialOverridesProvider = state.scene::overridesFor,
                        maxMeshInflatedBytes = activeStreamingTier.meshMaxInflatedBytes,
                        maxSculptSourcePixels = activeStreamingTier.sculptMaxSourcePixels,
                    ).also { producedStage = it }
                }
                host?.activeColladaStagedExportPath = staged.file.absolutePath
                Result.success(staged)
            } catch (ce: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    OfflineColladaExportHelper.discardStagedFile(ctx.cacheDir, producedStage?.file?.absolutePath)
                }
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                isExportingCollada = false
            }
            stagedResult.fold(
                onSuccess = { staged ->
                    stagedExportPath = staged.file.absolutePath
                    pendingExportFormat = format
                    stagedExportPrimCount = staged.summary.primCount
                    stagedExportGeometryCount = staged.summary.geometryCount
                    stagedExportTriangleCount = staged.summary.triangleCount
                    stagedExportFileCount = staged.summary.fileCount
                    stagedExportWarningsText = staged.summary.warnings
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                    val filename = OfflineColladaExportHelper.suggestedFilename(format)
                    val launcher = when (format) {
                        OfflineColladaExportFormat.SINGLE_DAE -> exportDaeLauncher
                        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> exportLodZipLauncher
                    }
                    val _ = launcher.safeLaunch(filename) {
                        clearStagedExport(deleteFile = true)
                        latestOnStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(R.string.picker_file_unavailable),
                                isError = true,
                            ),
                        )
                    }
                },
                onFailure = { err ->
                    latestOnStatusBannerChange(
                        BuildStudioStatus(
                            message = formatOfflineColladaExportError(resources, err),
                            isError = true,
                        ),
                    )
                },
            )
        }
    }

    return OfflineBuildStudioFileLaunchers(
        pfsWorking = pfsWorking,
        isExportingCollada = isExportingCollada,
        launchOpenPfsPicker = launchOpenPfsPicker,
        launchSavePfsPicker = launchSavePfsPicker,
        launchRecoverPfs = ::launchRecoverPfs,
        startColladaExport = startColladaExport,
    )
}
