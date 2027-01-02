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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsImportResult
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.UUID

class OfflineBuildStudioFileLaunchers(
    val pfsWorking: Boolean,
    val isExportingCollada: Boolean,
    val setExportingCollada: (Boolean) -> Unit,
    val launchOpenPfsPicker: () -> Unit,
    val launchSavePfsPicker: () -> Unit,
    val launchRecoverPfs: (discardSessionEdits: Boolean) -> Unit,
    val clearStagedExport: (deleteFile: Boolean) -> Unit,
    val launchStagedColladaExport: (staged: OfflineStagedColladaExport, format: OfflineColladaExportFormat) -> Unit,
)

@Composable
fun rememberOfflineBuildStudioFileLaunchers(
    controller: OfflineBuildStudioController?,
    state: OfflineBuildStudioState,
    host: ViewerHost?,
    tierDefaults: DeviceTierDefaults,
    effectiveLocalAssetStore: StudioLocalAssetStore,
    effectiveTextureStore: LocalTextureStore,
    currentFallbackPbrMaterials: () -> Map<UUID, GltfMaterial>,
    currentFallbackBundledAssets: () -> Map<UUID, PfsBundledAsset>,
    onFallbackAssetsRestored: (Map<UUID, GltfMaterial>, Map<UUID, PfsBundledAsset>) -> Unit,
    resolvedOfflineBaseMaterialLookup: suspend (UUID) -> GltfMaterial?,
    onStatusBannerChange: (BuildStudioStatus?) -> Unit,
    onExternalPfsImported: () -> Unit = {},
    onProjectRecovered: () -> Unit = {},
): OfflineBuildStudioFileLaunchers {
    val ctx = LocalContext.current
    val resources = ctx.resources
    val scope = rememberCoroutineScope()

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
        onStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    try {
                        val fileName = resolveDocumentDisplayName(ctx, uri)
                        val imported = ctx.contentResolver.openInputStream(uri)?.use { input ->
                            if (controller != null) {
                                controller.importPfs(input)
                            } else {
                                importExternalPfsWithoutController(
                                    input = input,
                                    limits = tierDefaults.pfsReadLimits,
                                    effectiveLocalAssetStore = effectiveLocalAssetStore,
                                    state = state,
                                    onFallbackAssetsRestored = onFallbackAssetsRestored,
                                )
                            }
                        } ?: error(ctx.getString(ViewerResourceBridge.stringResByName("shell_dest_oar_import_open_failed", "Unable to open selected OAR archive")))
                        Result.success(fileName to imported)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                result.fold(
                    onSuccess = { (fileName, imported) ->
                        onExternalPfsImported()
                        val label = fileName ?: imported.project.manifest.projectName
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_opened", "Opened %1\$s (prims: %2\$d, assets: %3\$d)"),
                                    label,
                                    imported.project.prims.size,
                                    imported.project.assets.size,
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_failed", "Project operation failed: %1\$s"),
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
        onStatusBannerChange(null)
        val _ = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val fallbackProject = if (controller == null) {
                        buildFallbackPrimforgeProject(
                            projectName = OfflineBuildStudioController.DEFAULT_PROJECT_NAME,
                            state = state,
                            textureStore = effectiveTextureStore,
                            retainedPbrMaterials = currentFallbackPbrMaterials(),
                            retainedBundledAssets = currentFallbackBundledAssets(),
                            baseMaterialLookup = resolvedOfflineBaseMaterialLookup,
                        )
                    } else {
                        null
                    }
                    SafDocumentWriter.writeStream(
                        context = ctx,
                        uri = uri,
                        openErrorMessage = ctx.getString(ViewerResourceBridge.stringResByName("shell_dest_oar_open_failed", "Unable to open destination OAR file")),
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
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_saved", "Saved .pfs package (prims: %1\$d, size: %2\$s)"),
                                    exported.primCount,
                                    AssetCacheManager.formatBytes(exported.bytesWritten),
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_failed", "Project operation failed: %1\$s"),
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
            onStatusBannerChange(
                BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device.")),
                    isError = true,
                ),
            )
        }
    }

    val launchSavePfsPicker: () -> Unit = {
        val _ = savePfsLauncher.safeLaunch("linkpoint-offline-studio.pfs") {
            onStatusBannerChange(
                BuildStudioStatus(
                    message = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device.")),
                    isError = true,
                ),
            )
        }
    }

    fun launchRecoverPfs(discardSessionEdits: Boolean = false) {
        val activeController = controller ?: return
        pfsWorking = true
        onStatusBannerChange(null)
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
                        onProjectRecovered()
                        val primCount = recovered.project?.prims?.size ?: 0
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_recovered", "Recovered project (prims: %1\$d, journal: %2\$d)"),
                                    primCount,
                                    recovered.replayedJournalEntries.size,
                                ),
                                isError = false,
                            ),
                        )
                    },
                    onFailure = { err ->
                        onStatusBannerChange(
                            BuildStudioStatus(
                                message = ctx.getString(
                                    ViewerResourceBridge.stringResByName("shell_dest_pfs_failed", "Project operation failed: %1\$s"),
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
        onStatusBannerChange(null)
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
                                ctx.getString(ViewerResourceBridge.stringResByName("shell_saf_open_destination_failed", "Unable to open destination file")),
                            ),
                        )
                    } else {
                        try {
                            SafDocumentWriter.writeStream(
                                context = ctx,
                                uri = uri,
                                openErrorMessage = ctx.getString(ViewerResourceBridge.stringResByName("shell_saf_open_destination_failed", "Unable to open destination file")),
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
                onStatusBannerChange(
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

    return OfflineBuildStudioFileLaunchers(
        pfsWorking = pfsWorking,
        isExportingCollada = isExportingCollada,
        setExportingCollada = { isExportingCollada = it },
        launchOpenPfsPicker = launchOpenPfsPicker,
        launchSavePfsPicker = launchSavePfsPicker,
        launchRecoverPfs = { discardSessionEdits -> launchRecoverPfs(discardSessionEdits) },
        clearStagedExport = { deleteFile -> clearStagedExport(deleteFile) },
        launchStagedColladaExport = { staged, format ->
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
                onStatusBannerChange(
                    BuildStudioStatus(
                        message = ctx.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device.")),
                        isError = true,
                    ),
                )
            }
        },
    )
}

internal suspend fun importExternalPfsWithoutController(
    input: InputStream,
    limits: PfsReadLimits,
    effectiveLocalAssetStore: StudioLocalAssetStore,
    state: OfflineBuildStudioState,
    onFallbackAssetsRestored: (Map<UUID, GltfMaterial>, Map<UUID, PfsBundledAsset>) -> Unit,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
): PfsImportResult {
    val parsed = StudioPlanCodec.readProjectResult(
        input = input,
        limits = limits,
    )
    val isolated = OfflineBuildStudioController.isolateExternalPfsImport(parsed)
    val _ = LocalScenePrimMapper.restoreBundledLocalTextures(
        project = isolated.project,
        assetStore = effectiveLocalAssetStore,
    )
    val restored = LocalScenePrimMapper.restoreSceneSnapshot(isolated.project.prims)
    val restoredTaskAssetTexts = PrimforgeProjectCodec.extractTaskInventoryAssetTexts(isolated.project)
    withContext(mainDispatcher) {
        onFallbackAssetsRestored(
            isolated.project.pbrMaterials.toMap(),
            isolated.project.assets.filterNot { (id, asset) ->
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
            linkOrderByLocalId = restored.linkOrderByLocalId,
            primNameByLocalId = restored.primNameByLocalId,
            taskAssetTextByAssetId = restoredTaskAssetTexts,
        )
        state.restoreWorkspaceSettings(isolated.project.workspaceSettings)
    }
    return isolated
}
