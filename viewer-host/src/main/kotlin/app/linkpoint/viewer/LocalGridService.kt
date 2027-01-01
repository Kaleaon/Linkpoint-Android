package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.sim.IarImportSummary
import app.linkpoint.core.sim.IarInspectResult
import app.linkpoint.core.sim.IarReadLimits
import app.linkpoint.core.sim.LocalGridAccountInfo
import app.linkpoint.core.sim.LocalGridAccountStore
import app.linkpoint.core.sim.LocalGridIarCodec
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalGridServerConfig
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.OarArchiveAsset
import app.linkpoint.core.sim.OarExportResult
import app.linkpoint.core.sim.OarImportResult
import app.linkpoint.core.sim.OarReadLimits
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsExportResult
import app.linkpoint.core.sim.PfsImportResult
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioProjectRecoveryResult
import app.linkpoint.core.sim.StudioProjectRecoveryStatus
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

sealed interface LocalGridStatus {
    data object Stopped : LocalGridStatus
    data object Starting : LocalGridStatus
    data class Hosting(
        val loginUrl: String,
        val shareable: Boolean,
        val inviteCode: String?,
        val tlsFingerprintSha256: String? = null,
    ) : LocalGridStatus
    data class Failed(val message: String) : LocalGridStatus

    /**
     * Explicit, reflection-free wire status label for MCP JSON payloads so status values remain
     * stable across refactors.
     */
    val wireName: String
        get() = when (this) {
            Stopped -> "Stopped"
            Starting -> "Starting"
            is Hosting -> "Hosting"
            is Failed -> "Failed"
        }
}

/**
 * Thrown when an operation requires a running [LocalGridServer] (such as importing a parsed
 * `.iar` archive into the live local grid inventory and asset store) while no server is active.
 */
class LocalGridServerNotRunningException(
    message: String = "Local grid server is not running.",
) : IllegalStateException(message)

object LocalGridRuntime {
    private val mutableStatus = MutableStateFlow<LocalGridStatus>(LocalGridStatus.Stopped)
    val status: StateFlow<LocalGridStatus> = mutableStatus

    @Volatile private var secret: String? = null

    @Volatile private var activeServer: LocalGridServer? = null

    @Volatile private var retainedPbrMaterials: Map<UUID, GltfMaterial> = emptyMap()

    @Volatile private var retainedAssets: Map<UUID, PfsBundledAsset> = emptyMap()

    internal val retainedAssetCount: Int get() = retainedAssets.size
    internal val retainedPbrMaterialCount: Int get() = retainedPbrMaterials.size

    fun activeSecret(): String? = secret

    fun update(status: LocalGridStatus, secret: String? = null, server: LocalGridServer? = null) {
        this.secret = if (status is LocalGridStatus.Hosting) secret else null
        this.activeServer = if (status is LocalGridStatus.Hosting) server else null
        if (status !is LocalGridStatus.Hosting || server != null) {
            clearRetainedProjectResources()
        }
        mutableStatus.value = status
    }

    fun residentsFile(filesDir: File): File = File(filesDir, "local-grid/residents.properties")

    fun listAccounts(filesDir: File): List<LocalGridAccountInfo> = activeServer?.listAccounts() ?: LocalGridAccountStore.listAccounts(residentsFile(filesDir))

    fun createAccount(
        filesDir: File,
        firstName: String,
        lastName: String,
        password: String? = null,
    ): LocalGridAccountInfo {
        val running = activeServer
        return if (running != null) {
            running.createAccount(firstName, lastName, password)
        } else {
            LocalGridAccountStore.createAccount(residentsFile(filesDir), firstName, lastName, password)
        }
    }

    fun resetPassword(
        filesDir: File,
        firstName: String,
        lastName: String,
        newPassword: String,
    ): LocalGridAccountInfo {
        val running = activeServer
        return if (running != null) {
            running.resetPassword(firstName, lastName, newPassword)
        } else {
            LocalGridAccountStore.resetPassword(residentsFile(filesDir), firstName, lastName, newPassword)
        }
    }

    fun sceneObjects(): List<LocalScenePrim> = activeServer?.sceneObjectsSnapshot().orEmpty()

    fun exportOar(output: OutputStream): OarExportResult {
        val running = activeServer
        return if (running != null) {
            running.exportOar(output)
        } else {
            val retainedOarAssets = collectRetainedOarAssets(emptyList())
            LocalGridOarCodec.exportOar(
                regionName = LocalGridServer.REGION_NAME,
                prims = emptyList(),
                output = output,
                assets = retainedOarAssets,
            )
        }
    }

    private fun collectRetainedOarAssets(prims: List<LocalScenePrim>): Map<UUID, OarArchiveAsset> {
        val currentAssets = retainedAssets
        val currentMaterials = retainedPbrMaterials
        if (currentAssets.isEmpty() && currentMaterials.isEmpty()) return emptyMap()

        val referencedTypes = LocalGridOarCodec.collectReferencedAssetTypes(prims)
        val out = LinkedHashMap<UUID, OarArchiveAsset>()

        for ((id, assetType) in referencedTypes) {
            val mat = currentMaterials[id]
            if (mat != null) {
                val payload = LlsdBinary.encode(
                    mapOf(
                        "version" to "1.1",
                        "type" to GltfMaterial.ASSET_TYPE,
                        "data" to mat.toGltfJson(),
                    ),
                )
                val suffix = LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_MATERIAL)
                out[id] = OarArchiveAsset(
                    assetId = id,
                    assetType = LocalGridOarCodec.ASSET_TYPE_MATERIAL,
                    extension = suffix,
                    path = "assets/${id}_$suffix",
                    data = payload,
                )
                for (texId in mat.referencedTextureIds()) {
                    val texAsset = currentAssets[texId] ?: continue
                    if (texAsset.bytes.isNotEmpty() && texId !in out) {
                        out[texId] = texAsset.toOarArchiveAsset(LocalGridOarCodec.ASSET_TYPE_TEXTURE)
                    }
                }
                continue
            }
            val retained = currentAssets[id]
            if (retained != null && retained.bytes.isNotEmpty()) {
                out[id] = retained.toOarArchiveAsset(assetType)
            }
        }
        return out
    }

    private fun PfsBundledAsset.toOarArchiveAsset(fallbackAssetType: Int): OarArchiveAsset {
        val assetType = when (kind) {
            PfsAssetKind.TEXTURE, PfsAssetKind.SCULPT -> LocalGridOarCodec.ASSET_TYPE_TEXTURE
            PfsAssetKind.MESH -> LocalGridOarCodec.ASSET_TYPE_MESH
            PfsAssetKind.GLTF_MATERIAL -> LocalGridOarCodec.ASSET_TYPE_MATERIAL
            PfsAssetKind.SCRIPT -> LocalGridOarCodec.ASSET_TYPE_LSL
            PfsAssetKind.NOTECARD -> LocalGridOarCodec.ASSET_TYPE_NOTECARD
            PfsAssetKind.BINARY -> fallbackAssetType
        }
        val suffix = when {
            extension.equals("jp2", ignoreCase = true) || extension.equals("j2k", ignoreCase = true) -> "texture.jp2"
            extension.equals("png", ignoreCase = true) -> "texture.png"
            extension.equals("llmesh", ignoreCase = true) -> "mesh.llmesh"
            extension.equals("gltf", ignoreCase = true) -> "prmat.dat"
            extension.equals("lsl", ignoreCase = true) || extension.equals("slua", ignoreCase = true) -> "lsltext.lsl"
            extension.equals("txt", ignoreCase = true) || extension.equals("notecard", ignoreCase = true) -> "notecard.txt"
            extension.isNotBlank() -> extension
            else -> LocalGridOarCodec.assetFileSuffixForType(assetType)
        }
        return OarArchiveAsset(
            assetId = id,
            assetType = assetType,
            extension = suffix,
            path = "assets/${id}_$suffix",
            data = bytes.copyOf(),
        )
    }

    fun importOar(
        input: InputStream,
        limits: OarReadLimits = DeviceTierDefaults.STANDARD.oarReadLimits,
    ): OarImportResult {
        val running = activeServer
        return if (running != null) {
            clearRetainedProjectResources()
            running.importOar(input, limits)
        } else {
            val result = LocalGridOarCodec.importOar(input, limits)
            retainOarResources(result.assets)
            result
        }
    }

    fun inspectIar(
        input: InputStream,
        limits: IarReadLimits = DeviceTierDefaults.STANDARD.iarReadLimits,
    ): IarInspectResult = LocalGridIarCodec.inspectIar(input, limits)

    fun importParsedIar(
        parsed: IarInspectResult,
        selectedFolderIds: Set<java.util.UUID>? = null,
    ): IarImportSummary {
        val running = activeServer ?: throw LocalGridServerNotRunningException()
        return running.importParsedIar(parsed, selectedFolderIds = selectedFolderIds)
    }

    fun trimMemory(tier: MemoryTrimTier) {
        val service = LocalGridService.activeInstance
        if (service != null) {
            service.handleTrimMemory(tier)
        } else {
            activeServer?.trimMemory(tier)
        }
    }

    fun resolveDeviceTierDefaults(context: Context): DeviceTierDefaults = ViewerHostBridge.deviceTierDefaults(context)
        ?: DeviceTierDefaults.STANDARD

    fun studioProjectDir(filesDir: File): File = File(filesDir, "local-grid/studio-project")

    fun studioProjectStore(
        filesDir: File,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): StudioProjectStore = StudioProjectStore.forDeviceTier(
        projectDir = studioProjectDir(filesDir),
        tierDefaults = tierDefaults,
    )

    fun studioUndoJournalDir(filesDir: File): File = File(filesDir, "local-grid/studio-undo-journal")

    fun studioUndoJournalStore(
        filesDir: File,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): StudioProjectStore = StudioProjectStore.forDeviceTier(
        projectDir = studioUndoJournalDir(filesDir),
        tierDefaults = tierDefaults,
    )

    fun studioProjectStorageContributor(
        filesDir: File,
        tierDefaultsProvider: () -> DeviceTierDefaults,
    ): ExternalStorageContributor = ExternalStorageContributor(
        id = AssetCacheManager.CONTRIBUTOR_BUILD_STUDIO_PROJECTS,
        purgePriority = 13,
        bytesUsedProvider = {
            val tierDefaults = tierDefaultsProvider()
            studioProjectStore(filesDir, tierDefaults).totalBytesOnDisk() +
                studioUndoJournalStore(filesDir, tierDefaults).totalBytesOnDisk()
        },
        reclaimer = { bytesToFree ->
            val tierDefaults = tierDefaultsProvider()
            val primary = studioProjectStore(filesDir, tierDefaults).reclaimBytes(bytesToFree)
            val remaining = (bytesToFree - primary.bytesFreed).coerceAtLeast(0L)
            if (remaining > 0L) {
                val undoReclaimed = studioUndoJournalStore(filesDir, tierDefaults).reclaimBytes(remaining)
                PurgeResult(
                    filesRemoved = primary.filesRemoved + undoReclaimed.filesRemoved,
                    bytesFreed = primary.bytesFreed + undoReclaimed.bytesFreed,
                )
            } else {
                primary
            }
        },
        clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
    )

    private fun clearRetainedProjectResources() {
        retainedPbrMaterials = emptyMap()
        retainedAssets = emptyMap()
    }

    private fun retainProjectResources(project: PrimforgeProject) {
        retainedPbrMaterials = project.pbrMaterials.toMap()
        retainedAssets = project.assets.toMap()
    }

    private fun retainOarResources(assets: Map<UUID, OarArchiveAsset>) {
        if (assets.isEmpty()) {
            clearRetainedProjectResources()
            return
        }
        val nextMaterials = LinkedHashMap<UUID, GltfMaterial>()
        val nextAssets = LinkedHashMap<UUID, PfsBundledAsset>(assets.size)
        for ((id, asset) in assets) {
            if (asset.data.isEmpty()) continue
            if (asset.assetType == LocalGridOarCodec.ASSET_TYPE_MATERIAL) {
                val parsed = runCatching { GltfMaterial.parseAsset(asset.data) }.getOrNull()
                if (parsed != null) {
                    nextMaterials[id] = parsed
                    continue
                }
            }
            val kind = when (asset.assetType) {
                LocalGridOarCodec.ASSET_TYPE_TEXTURE -> PfsAssetKind.TEXTURE
                LocalGridOarCodec.ASSET_TYPE_MESH -> PfsAssetKind.MESH
                LocalGridOarCodec.ASSET_TYPE_MATERIAL -> PfsAssetKind.GLTF_MATERIAL
                LocalGridOarCodec.ASSET_TYPE_LSL -> PfsAssetKind.SCRIPT
                LocalGridOarCodec.ASSET_TYPE_NOTECARD -> PfsAssetKind.NOTECARD
                else -> PfsAssetKind.BINARY
            }
            val ext = asset.extension.substringAfterLast('.', "").ifBlank { kind.defaultExtension }
            nextAssets[id] = PfsBundledAsset(
                id = id,
                extension = ext,
                bytes = asset.data.copyOf(),
                kind = kind,
            )
        }
        retainedPbrMaterials = nextMaterials
        retainedAssets = nextAssets
    }

    private fun buildProjectSnapshot(
        projectName: String,
        prims: List<LocalScenePrim>,
        pbrMaterials: Map<UUID, GltfMaterial>,
        assets: Map<UUID, PfsBundledAsset>,
        textureStore: LocalTextureStore?,
        sourceServer: LocalGridServer? = activeServer,
    ): PrimforgeProject {
        val (mergedPbrMaterials, baseAssets) = if (sourceServer != null) {
            val collected = sourceServer.collectProjectAssets(
                prims = prims,
                pbrMaterials = pbrMaterials,
                assets = assets,
            )
            collected.pbrMaterials to collected.assets
        } else {
            val candidatePbrMaterials = LinkedHashMap<UUID, GltfMaterial>(retainedPbrMaterials.size + pbrMaterials.size)
            candidatePbrMaterials.putAll(retainedPbrMaterials)
            candidatePbrMaterials.putAll(pbrMaterials)

            val liveRefs = PrimforgeProjectCodec.collectLiveAssetReferences(
                prims = prims,
                pbrMaterials = candidatePbrMaterials,
            )
            val offlineAssets = LinkedHashMap<UUID, PfsBundledAsset>(retainedAssets.size + assets.size)
            for ((id, asset) in retainedAssets) {
                if (id in liveRefs.referencedAssetIds) {
                    offlineAssets[id] = asset
                }
            }
            for ((id, asset) in assets) {
                if (id in liveRefs.referencedAssetIds) {
                    offlineAssets[id] = asset
                }
            }
            liveRefs.pbrMaterials to offlineAssets
        }

        val localTextureAssets = if (textureStore != null) {
            LocalScenePrimMapper.collectReferencedLocalTextureAssets(
                prims = prims,
                textureStore = textureStore,
                pbrMaterials = mergedPbrMaterials,
            )
        } else {
            emptyMap()
        }
        val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(baseAssets.size + localTextureAssets.size)
        mergedAssets.putAll(baseAssets)
        mergedAssets.putAll(localTextureAssets)

        return PrimforgeProject(
            manifest = PfsManifest(projectName = projectName),
            regionName = LocalGridServer.REGION_NAME,
            prims = prims,
            pbrMaterials = mergedPbrMaterials,
            assets = mergedAssets,
        )
    }

    fun exportPfs(
        output: OutputStream,
        projectName: String = LocalGridServer.REGION_NAME,
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        assets: Map<UUID, PfsBundledAsset> = emptyMap(),
        textureStore: LocalTextureStore? = null,
    ): PfsExportResult {
        val running = activeServer
        val prims = running?.sceneObjectsSnapshot().orEmpty()
        val snapshot = buildProjectSnapshot(
            projectName = projectName,
            prims = prims,
            pbrMaterials = pbrMaterials,
            assets = assets,
            textureStore = textureStore,
            sourceServer = running,
        )
        return PrimforgeProjectCodec.write(
            project = snapshot,
            output = output,
        )
    }

    fun importPfs(
        input: InputStream,
        limits: PfsReadLimits = DeviceTierDefaults.STANDARD.pfsReadLimits,
    ): PfsImportResult {
        val running = activeServer
        return if (running != null) {
            clearRetainedProjectResources()
            running.importPfs(input = input, limits = limits)
        } else {
            val result = StudioPlanCodec.readProjectResult(input = input, limits = limits)
            retainProjectResources(result.project)
            result
        }
    }

    private val autosaveLock = Any()

    fun autosaveProject(
        filesDir: File,
        projectName: String = LocalGridServer.REGION_NAME,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
        prims: List<LocalScenePrim> = sceneObjects(),
        pbrMaterials: Map<UUID, GltfMaterial> = emptyMap(),
        assets: Map<UUID, PfsBundledAsset> = emptyMap(),
        textureStore: LocalTextureStore? = null,
        sourceServer: LocalGridServer? = activeServer,
    ): PfsExportResult = synchronized(autosaveLock) {
        val store = studioProjectStore(filesDir, tierDefaults)
        val project = buildProjectSnapshot(
            projectName = projectName,
            prims = prims,
            pbrMaterials = pbrMaterials,
            assets = assets,
            textureStore = textureStore,
            sourceServer = sourceServer,
        )
        store.saveAtomic(project, clearJournal = true)
    }

    fun inspectProjectRecovery(
        filesDir: File,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): StudioProjectRecoveryStatus = studioProjectStore(filesDir, tierDefaults).inspectRecovery()

    fun recoverProject(
        filesDir: File,
        tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
        targetServer: LocalGridServer? = activeServer,
    ): StudioProjectRecoveryResult {
        val store = studioProjectStore(filesDir, tierDefaults)
        val rawResult = store.openWithRecovery(
            limits = tierDefaults.pfsReadLimits,
        )
        val replayed = StudioProjectStore.replayJournalEntries(
            project = rawResult.project,
            entries = rawResult.replayedJournalEntries,
            defaultProjectName = LocalGridServer.REGION_NAME,
        )
        val result = rawResult.copy(
            project = replayed.project,
            replayedJournalEntries = replayed.appliedEntries,
        )
        val recoveredProject = result.project
        if (recoveredProject != null) {
            if (result.recoveredFromBackup || rawResult.replayedJournalEntries.isNotEmpty() || !store.projectFile.isFile) {
                val _ = store.saveAtomic(recoveredProject, clearJournal = true)
            }
            if (targetServer != null) {
                clearRetainedProjectResources()
                val _ = targetServer.importProjectAssets(recoveredProject)
                val recoveredPrims = recoveredProject.prims
                if (recoveredPrims.isNotEmpty() || replayed.appliedEntries.isNotEmpty()) {
                    targetServer.replaceSceneObjects(recoveredPrims)
                }
            } else {
                retainProjectResources(recoveredProject)
            }
        } else {
            store.clearJournal()
        }
        return result
    }
}

/** Hosts a single Linkpoint-compatible region while the persistent notification is present. */
open class LocalGridService : Service() {
    data class StartRequest(
        val enabled: Boolean,
        val shareable: Boolean,
        val accessCode: String,
    )

    open val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val serviceJob = SupervisorJob()
    private val serviceScope by lazy { CoroutineScope(serviceJob + ioDispatcher) }
    private val serverLock = Any()
    private val autosaveStateLock = Any()
    private val startupGeneration = AtomicLong(0L)

    @Volatile var server: LocalGridServer? = null

    @Volatile private var serverSaveGeneration = 0L
    private var lastSavedServer: LocalGridServer? = null
    private var lastSavedSceneRevision: Long = NO_SAVED_REVISION

    @Volatile private var lastTeardownAutosaveFuture: Future<*>? = null

    @Volatile private var startupJob: Job? = null

    @Volatile private var isDestroyed = false

    @Volatile private var idleWatchdogExecutor: ScheduledExecutorService? = null

    @Volatile private var idleWatchdogFuture: ScheduledFuture<*>? = null

    @Volatile private var periodicAutosaveFuture: ScheduledFuture<*>? = null

    private val nsdAdvertiser by lazy { LocalGridNsdAdvertiser(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Never silently resurrect a `dataSync` foreground service on a null-intent OS restart.
        if (intent == null) {
            shutdownAndStop(clearEnabledPref = false, updateStatusToStopped = true, startId = startId)
            return START_NOT_STICKY
        }

        val request = readStartRequest(intent)
        if (!request.enabled) {
            tryPromoteForegroundForStop(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_STOPPING)))
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true, startId = startId)
            return START_NOT_STICKY
        }

        persistStartPrefs(request.shareable)
        val _ = enqueueTeardownAutosave()
        cancelStartupAndStopServer()
        LocalGridRuntime.update(LocalGridStatus.Starting)
        activeInstance = this

        try {
            startForegroundNow(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_STARTING)))
        } catch (e: Exception) {
            val _ = runCatching {
                Log.w(TAG, "LocalGrid foreground start failed (${e::class.java.simpleName}): ${e.message}", e)
            }
            val fallback = localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_ERROR_START_FAILED))
            LocalGridRuntime.update(
                LocalGridStatus.Failed(
                    ViewerHostBridge.formatExceptionUserFacing(this, e, fallbackMessage = fallback),
                ),
            )
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
            return START_NOT_STICKY
        }

        val shareable = request.shareable
        val serverSecret = if (shareable) request.accessCode else generateLocalSecret()
        val inviteCode = if (shareable) serverSecret else null
        val storageFile = resolveStorageFile()
        val generation = startupGeneration.incrementAndGet()

        startupJob = serviceScope.launch {
            try {
                val host = if (shareable) lanAddress() else "127.0.0.1"
                val rootDir = resolveStudioFilesDir()
                val saveState = rootDir?.let(::projectSaveState)
                // The previous host's teardown must commit before reading the same project.
                // Only this startup worker waits; onDestroy remains non-blocking.
                if (saveState != null) awaitProjectTeardown(saveState)
                ensureActive()
                val grid = createAndStartServer(
                    storageFile = storageFile,
                    advertisedHost = host,
                    bindAddress = host,
                    inviteCode = serverSecret,
                )
                val (restored, saveGeneration) = try {
                    if (saveState != null) {
                        var restoredGeneration: Pair<StudioProjectRecoveryResult?, Long>? = null
                        while (restoredGeneration == null) {
                            awaitProjectTeardown(saveState)
                            restoredGeneration = synchronized(saveState) {
                                ensureActive()
                                // Recheck publication under the same short lock before advancing
                                // generation; a shutdown may have queued while the grid started.
                                val nextGeneration = synchronized(saveState.pendingLock) {
                                    if (saveState.pendingTeardown == null) ++saveState.generation else null
                                }
                                nextGeneration?.let { restoreSavedProjectNow(grid) to it }
                            }
                        }
                        checkNotNull(restoredGeneration)
                    } else {
                        restoreSavedProjectNow(grid) to 0L
                    }
                } catch (e: Exception) {
                    val _ = runCatching { grid.close() }
                    throw e
                }
                val initialSavedRevision = if (
                    restored != null &&
                    restored.project != null &&
                    !restored.recoveredFromBackup &&
                    restored.replayedJournalEntries.isEmpty() &&
                    rootDir != null &&
                    LocalGridRuntime.studioProjectStore(rootDir, resolveDeviceTierDefaults()).projectFile.isFile
                ) {
                    grid.sceneRevision
                } else {
                    NO_SAVED_REVISION
                }
                val loginUrl = grid.endpoint.loginUrl
                val tlsFingerprintSha256 = grid.endpoint.tlsCertSha256Fingerprint
                val installed = synchronized(serverLock) {
                    if (!isActive || isDestroyed || startupGeneration.get() != generation) {
                        false
                    } else {
                        synchronized(autosaveStateLock) {
                            lastSavedServer = grid
                            lastSavedSceneRevision = initialSavedRevision
                        }
                        serverSaveGeneration = saveGeneration
                        server = grid
                        LocalGridRuntime.update(
                            LocalGridStatus.Hosting(loginUrl, shareable, inviteCode, tlsFingerprintSha256),
                            secret = serverSecret,
                            server = grid,
                        )
                        true
                    }
                }
                if (!installed) {
                    val _ = runCatching { grid.close() }
                    return@launch
                }
                if (isActive && !isDestroyed && startupGeneration.get() == generation) {
                    if (shareable) {
                        registerNsdAdvertisement(
                            serviceName = LocalGridServer.REGION_NAME,
                            port = grid.endpoint.httpPort,
                            regionName = LocalGridServer.REGION_NAME,
                            tlsFingerprintSha256 = tlsFingerprintSha256,
                        )
                    } else {
                        unregisterNsdAdvertisement()
                    }
                    updateNotification(
                        if (shareable) {
                            localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_LAN_VISITORS), loginUrl)
                        } else {
                            localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_DEVICE_ONLY))
                        },
                    )
                    startIdleWatchdog()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val _ = runCatching {
                    Log.w(TAG, "LocalGrid startup failed (${e::class.java.simpleName}): ${e.message}", e)
                }
                val fallback = localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_ERROR_START_FAILED))
                val errorMessage = ViewerHostBridge.formatExceptionUserFacing(this@LocalGridService, e, fallbackMessage = fallback)
                val shouldFail = synchronized(serverLock) {
                    if (!isActive || isDestroyed || startupGeneration.get() != generation) {
                        false
                    } else {
                        LocalGridRuntime.update(LocalGridStatus.Failed(errorMessage))
                        true
                    }
                }
                if (shouldFail) {
                    shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 dataSync cap: stop cleanly instead of being killed (#79 class).
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout(startId, fgsType)
    }

    /** Android 14 (API 34) timeout callback fallback. */
    override fun onTimeout(startId: Int) {
        handleForegroundTimeout(startId, fgsType = 0)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val _ = runCatching {
            Log.i(TAG, "App task removed; shutting down LocalGrid foreground service.")
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val tier = mapTrimMemoryLevel(level, resolveDeviceTierDefaults().tier) ?: return
        handleTrimMemory(tier)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        handleTrimMemory(MemoryTrimTier.AGGRESSIVE)
    }

    internal fun handleTrimMemory(tier: MemoryTrimTier) {
        val active = server ?: return
        active.trimMemory(tier)
        if (tier == MemoryTrimTier.AGGRESSIVE && active.connectedPeerCount == 0) {
            val _ = runCatching {
                Log.i(
                    TAG,
                    "Aggressive memory trim with no connected peers; stopping idle LocalGrid service.",
                )
            }
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        isDestroyed = true
        cancelIdleWatchdog()
        val _ = enqueueTeardownAutosave()
        cancelStartupAndStopServer()
        serviceJob.cancel()
        stopForegroundNotification()
        if (LocalGridRuntime.status.value !is LocalGridStatus.Failed) {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
        super.onDestroy()
    }

    private fun handleForegroundTimeout(startId: Int, fgsType: Int) {
        val _ = runCatching {
            Log.w(
                TAG,
                "Foreground service timeout reached (startId=$startId, fgsType=$fgsType); stopping LocalGrid immediately.",
            )
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
    }

    private fun localizedString(@StringRes resId: Int, vararg formatArgs: Any): String {
        val localized = LocalizedContextProvider.wrap(this)
        return runCatching {
            if (formatArgs.isEmpty()) {
                localized.getString(resId)
            } else {
                localized.getString(resId, *formatArgs)
            }
        }.getOrNull().orEmpty()
    }

    private fun shutdownAndStop(
        clearEnabledPref: Boolean,
        updateStatusToStopped: Boolean,
        startId: Int? = null,
    ) {
        cancelIdleWatchdog()
        val _ = enqueueTeardownAutosave()
        cancelStartupAndStopServer()
        if (clearEnabledPref) {
            setLocalGridEnabledPref(false)
        }
        if (updateStatusToStopped) {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
        stopForegroundNotification()
        if (startId != null) {
            requestStopSelf(startId)
        } else {
            requestStopSelf()
        }
    }

    private fun cancelStartupAndStopServer() {
        cancelIdleWatchdog()
        unregisterNsdAdvertisement()
        val _ = startupGeneration.incrementAndGet()
        startupJob?.cancel()
        startupJob = null
        stopServer()
    }

    private fun startIdleWatchdog() {
        synchronized(serverLock) {
            cancelIdleWatchdogLocked()
            if (isDestroyed || server == null) return
            val executor = Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "linkpoint-local-grid-idle-watchdog").apply { isDaemon = true }
            }
            idleWatchdogExecutor = executor
            idleWatchdogFuture = executor.scheduleWithFixedDelay(
                { val _ = runCatching { evaluateIdleWatchdogNow() } },
                IDLE_WATCHDOG_CHECK_INTERVAL_MS,
                IDLE_WATCHDOG_CHECK_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
            periodicAutosaveFuture = executor.scheduleWithFixedDelay(
                { val _ = runCatching { autosaveActiveProjectNow() } },
                PERIODIC_AUTOSAVE_INTERVAL_MS,
                PERIODIC_AUTOSAVE_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun cancelIdleWatchdog() {
        synchronized(serverLock) {
            cancelIdleWatchdogLocked()
        }
    }

    private fun cancelIdleWatchdogLocked() {
        val _ = runCatching { idleWatchdogFuture?.cancel(false) }
        idleWatchdogFuture = null
        val _ = runCatching { periodicAutosaveFuture?.cancel(false) }
        periodicAutosaveFuture = null
        val _ = runCatching { idleWatchdogExecutor?.shutdown() }
        idleWatchdogExecutor = null
    }

    /**
     * Restores the latest persisted local-region `.pfs` project into [targetServer] before
     * publishing [server] or starting periodic autosaves so restarts never overwrite saved scenes.
     */
    open fun restoreSavedProjectNow(
        targetServer: LocalGridServer? = server,
    ): StudioProjectRecoveryResult? {
        val grid = targetServer ?: return null
        val rootDir = resolveStudioFilesDir() ?: return null
        return runCatching {
            LocalGridRuntime.recoverProject(
                filesDir = rootDir,
                tierDefaults = resolveDeviceTierDefaults(),
                targetServer = grid,
            )
        }.onFailure { err ->
            val _ = runCatching { Log.w(TAG, "LocalGrid project restore failed: ${err.message}") }
        }.getOrNull()
    }

    /**
     * Persists the active [LocalGridServer] scene atomically via [LocalGridRuntime.autosaveProject].
     * Skips writing when no server is hosted or when the scene revision matches the last saved
     * revision and `project.pfs` already exists on disk.
     */
    open fun autosaveActiveProjectNow(): PfsExportResult? {
        val (active, saveGeneration) = synchronized(serverLock) {
            (server ?: return null) to serverSaveGeneration
        }
        val rootDir = resolveStudioFilesDir() ?: return null
        val tierDefaults = resolveDeviceTierDefaults()
        val revision = active.sceneRevision
        val alreadySaved = synchronized(autosaveStateLock) {
            lastSavedServer === active && lastSavedSceneRevision == revision
        }
        if (alreadySaved && LocalGridRuntime.studioProjectStore(rootDir, tierDefaults).projectFile.isFile) {
            return null
        }
        val snapshot = AutosaveSnapshot(
            server = active,
            revision = revision,
            generation = saveGeneration,
            prims = active.sceneObjectsSnapshot(),
        )
        return runCatching {
            persistAutosaveSnapshot(
                snapshot = snapshot,
                rootDir = rootDir,
                tierDefaults = tierDefaults,
            )
        }.getOrNull()
    }

    private data class AutosaveSnapshot(
        val server: LocalGridServer,
        val revision: Long,
        val generation: Long,
        val prims: List<LocalScenePrim>,
    )

    private fun enqueueTeardownAutosave(): Future<*>? {
        val (active, saveGeneration) = synchronized(serverLock) {
            (server ?: return null) to serverSaveGeneration
        }
        val rootDir = resolveStudioFilesDir() ?: return null
        val tierDefaults = resolveDeviceTierDefaults()
        val revision = active.sceneRevision
        val alreadySaved = synchronized(autosaveStateLock) {
            lastSavedServer === active && lastSavedSceneRevision == revision
        }
        val snapshot = AutosaveSnapshot(
            server = active,
            revision = revision,
            generation = saveGeneration,
            prims = active.sceneObjectsSnapshot(),
        )
        val saveState = projectSaveState(rootDir)
        val pending = PendingTeardown {
            if (!alreadySaved || !LocalGridRuntime.studioProjectStore(rootDir, tierDefaults).projectFile.isFile) {
                val _ = persistAutosaveSnapshot(
                    snapshot = snapshot,
                    rootDir = rootDir,
                    tierDefaults = tierDefaults,
                )
            }
        }
        // Publish dispatch and its future under a short lock distinct from the disk lock.
        // Startup cannot observe a partially published teardown, and teardown never waits for I/O.
        val future = synchronized(saveState.pendingLock) {
            pending.future = try {
                dispatchTeardownAutosave { pending.save() }
            } catch (e: Exception) {
                CompletableFuture<Unit>().apply { val _ = completeExceptionally(e) }
            }
            saveState.pendingTeardown = pending
            pending.future
        }
        lastTeardownAutosaveFuture = future
        return future
    }

    private fun persistAutosaveSnapshot(
        snapshot: AutosaveSnapshot,
        rootDir: File,
        tierDefaults: DeviceTierDefaults,
    ): PfsExportResult? = try {
        val saveState = projectSaveState(rootDir)
        synchronized(saveState) {
            // A periodic worker can outlive cancellation; never let its old snapshot
            // overwrite a newer generation or a more recent save of this generation.
            if (snapshot.generation != saveState.generation) return@synchronized null
            val alreadySaved = synchronized(autosaveStateLock) {
                lastSavedServer === snapshot.server && lastSavedSceneRevision >= snapshot.revision
            }
            if (alreadySaved && LocalGridRuntime.studioProjectStore(rootDir, tierDefaults).projectFile.isFile) {
                return@synchronized null
            }
            val result = LocalGridRuntime.autosaveProject(
                filesDir = rootDir,
                tierDefaults = tierDefaults,
                prims = snapshot.prims,
                sourceServer = snapshot.server,
            )
            synchronized(autosaveStateLock) {
                lastSavedServer = snapshot.server
                lastSavedSceneRevision = snapshot.revision
            }
            result
        }
    } catch (err: Exception) {
        val _ = runCatching { Log.w(TAG, "LocalGrid autosave failed: ${err.message}") }
        throw err
    }

    private fun awaitProjectTeardown(saveState: ProjectSaveState) {
        while (true) {
            val pending = synchronized(saveState.pendingLock) { saveState.pendingTeardown } ?: return
            try {
                val _ = pending.future.get()
            } catch (_: ExecutionException) {
                // Retry the exact immutable snapshot before restoring; on repeated failure
                // the caller fails startup and retains the snapshot for another retry.
                pending.save()
            } catch (_: java.util.concurrent.CancellationException) {
                pending.save()
            }
            synchronized(saveState.pendingLock) {
                if (saveState.pendingTeardown === pending) saveState.pendingTeardown = null
            }
        }
    }

    open fun dispatchTeardownAutosave(task: () -> Unit): Future<*> = teardownAutosaveExecutor.submit(task)

    fun awaitPendingTeardownAutosave(timeoutMs: Long = 5_000L): Boolean {
        val future = lastTeardownAutosaveFuture ?: return true
        return runCatching {
            val _ = future.get(timeoutMs, TimeUnit.MILLISECONDS)
            true
        }.getOrDefault(false)
    }

    open fun resolveStudioFilesDir(): File? = runCatching { filesDir }.getOrNull()
        ?: runCatching { resolveStorageFile().parentFile }.getOrNull()

    open fun resolveDeviceTierDefaults(): DeviceTierDefaults = runCatching {
        LocalGridRuntime.resolveDeviceTierDefaults(this)
    }.getOrDefault(DeviceTierDefaults.STANDARD)

    /**
     * Checks whether the local grid has been idle beyond its allowed foreground window and stops
     * the service proactively to preserve Android 15+'s `dataSync` foreground service quota.
     *
     * @return `true` if the service was stopped due to inactivity.
     */
    fun evaluateIdleWatchdogNow(): Boolean {
        val activeServer = server ?: return false
        val idleMs = (nowMs() - activeServer.lastActivityAtMs).coerceAtLeast(0L)
        val connected = activeServer.connectedPeerCount > 0
        val thresholdMs = if (connected) IDLE_CONNECTED_TIMEOUT_MS else IDLE_DISCONNECTED_TIMEOUT_MS
        if (idleMs < thresholdMs) return false

        val _ = runCatching {
            Log.i(
                TAG,
                "Local grid idle for ${idleMs / 1_000L}s (connected=$connected); stopping foreground service to conserve dataSync quota.",
            )
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
        return true
    }

    open fun nowMs(): Long = System.currentTimeMillis()

    private fun stopServer() {
        val active = synchronized(serverLock) {
            val current = server
            server = null
            current
        }
        val _ = runCatching { active?.close() }
    }

    private fun tryPromoteForegroundForStop(text: String) {
        val _ = runCatching { startForegroundNow(text) }
    }

    open fun readStartRequest(intent: Intent): StartRequest {
        val prefs = Prefs(this)
        val enabled = intent.getBooleanExtra(EXTRA_ENABLED, prefs.localGridEnabled)
        val shareable = intent.getBooleanExtra(EXTRA_SHAREABLE, prefs.localGridShareable)
        return StartRequest(
            enabled = enabled,
            shareable = shareable,
            accessCode = prefs.localGridAccessCode,
        )
    }

    open fun persistStartPrefs(shareable: Boolean) {
        val _ = runCatching {
            val prefs = Prefs(this)
            prefs.localGridShareable = shareable
            prefs.localGridEnabled = true
        }
    }

    open fun setLocalGridEnabledPref(enabled: Boolean) {
        val _ = runCatching { Prefs(this).localGridEnabled = enabled }
    }

    open fun resolveStorageFile(): File = File(filesDir, "local-grid/residents.properties")

    open fun createAndStartServer(
        storageFile: File,
        advertisedHost: String,
        bindAddress: String,
        inviteCode: String,
    ): LocalGridServer = createServer(
        storageFile = storageFile,
        advertisedHost = advertisedHost,
        bindAddress = bindAddress,
        inviteCode = inviteCode,
        serverConfig = resolveDeviceTierDefaults().localGridServerConfig,
    ).start()

    open fun createServer(
        storageFile: File,
        advertisedHost: String,
        bindAddress: String,
        inviteCode: String,
        serverConfig: LocalGridServerConfig,
    ): LocalGridServer = LocalGridServer(
        storageFile = storageFile,
        advertisedHost = advertisedHost,
        bindAddress = bindAddress,
        inviteCode = inviteCode,
        clock = ::nowMs,
        config = serverConfig,
    )

    open fun lanAddress(): String {
        val interfaces = NetworkInterface.getNetworkInterfaces()
            ?: throw IllegalStateException(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_ERROR_NO_NETWORK_INTERFACE)))
        val addresses = Collections.list(interfaces)
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .sortedBy { if (it.name.startsWith("wlan", true) || it.name.startsWith("wifi", true)) 0 else 1 }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress }
            .filterNotNull()
            .filter(::isPrivateLanAddress)
        return addresses.firstOrNull()
            ?: throw IllegalStateException(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_ERROR_NO_LAN_ADDRESS)))
    }

    private fun isPrivateLanAddress(host: String): Boolean {
        val octets = host.split('.').mapNotNull(String::toIntOrNull)
        if (octets.size != 4) return false
        return octets[0] == 10 ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168)
    }

    open fun registerNsdAdvertisement(
        serviceName: String,
        port: Int,
        regionName: String,
        tlsFingerprintSha256: String? = null,
    ) {
        nsdAdvertiser.register(
            serviceName = serviceName,
            port = port,
            regionName = regionName,
            tlsFingerprintSha256 = tlsFingerprintSha256,
        )
    }

    open fun unregisterNsdAdvertisement() {
        nsdAdvertiser.unregisterAll()
    }

    open fun startForegroundNow(text: String) {
        ensureNotificationChannel(this)
        startForeground(
            NOTIFICATION_ID,
            notification(text),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    open fun stopForegroundNotification() {
        val _ = runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    open fun requestStopSelf() {
        stopSelf()
    }

    open fun requestStopSelf(startId: Int) {
        stopSelf(startId)
    }

    open fun updateNotification(text: String) {
        val _ = runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(text))
        }
    }

    private fun notification(text: String): Notification {
        val localized = LocalizedContextProvider.wrap(this)
        val openApp = PendingIntent.getActivity(
            this,
            1,
            ViewerHostBridge.mainActivityIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setContentTitle(localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_NOTIFICATION_TITLE)))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "LocalGridService"
        const val EXTRA_ENABLED = "local_grid_enabled"
        const val EXTRA_SHAREABLE = "local_grid_shareable"
        const val IDLE_DISCONNECTED_TIMEOUT_MS = 15L * 60L * 1_000L
        const val IDLE_CONNECTED_TIMEOUT_MS = 60L * 60L * 1_000L
        const val PERIODIC_AUTOSAVE_INTERVAL_MS = 2L * 60L * 1_000L
        private const val IDLE_WATCHDOG_CHECK_INTERVAL_MS = 60L * 1_000L
        private const val NO_SAVED_REVISION = -1L
        private const val CHANNEL_ID = "local_grid"
        private const val NOTIFICATION_ID = 2
        private const val LOCAL_SECRET_LENGTH = 16
        private const val LOCAL_SECRET_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

        private class PendingTeardown(task: () -> Unit) {
            lateinit var future: Future<*>

            @Volatile private var retry: (() -> Unit)? = task

            @Synchronized
            fun save() {
                val task = retry ?: return
                task()
                retry = null
            }
        }

        private class ProjectSaveState {
            var generation: Long = 0L
            val pendingLock = Any()
            var pendingTeardown: PendingTeardown? = null
        }

        private val projectSaveStates = ConcurrentHashMap<String, ProjectSaveState>()

        private fun projectSaveState(rootDir: File): ProjectSaveState = projectSaveStates.computeIfAbsent(runCatching { rootDir.canonicalPath }.getOrElse { rootDir.absoluteFile.normalize().path }) { ProjectSaveState() }

        private val teardownAutosaveExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "linkpoint-local-grid-teardown-io").apply { isDaemon = true }
        }

        @Volatile
        var activeInstance: LocalGridService? = null

        fun ensureNotificationChannel(context: Context) {
            val localized = LocalizedContextProvider.wrap(context)
            val manager = localized.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_NOTIFICATION_CHANNEL)),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        fun refreshActiveNotification(context: Context) {
            val instance = activeInstance ?: return
            val localized = LocalizedContextProvider.wrap(context)
            val text = when (val status = LocalGridRuntime.status.value) {
                is LocalGridStatus.Hosting -> if (status.shareable) {
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_LAN_VISITORS), status.loginUrl)
                } else {
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_DEVICE_ONLY))
                }

                LocalGridStatus.Starting -> localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.LOCAL_GRID_STATUS_STARTING))

                is LocalGridStatus.Failed -> status.message

                LocalGridStatus.Stopped -> return
            }
            val _ = runCatching { instance.updateNotification(text) }
        }

        fun generateLocalSecret(random: SecureRandom = SecureRandom()): String = buildString(LOCAL_SECRET_LENGTH) {
            repeat(LOCAL_SECRET_LENGTH) {
                append(LOCAL_SECRET_ALPHABET[random.nextInt(LOCAL_SECRET_ALPHABET.length)])
            }
        }
    }
}
