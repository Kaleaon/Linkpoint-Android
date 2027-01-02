package app.linkpoint.viewer

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsExportResult
import app.linkpoint.core.sim.PfsImportResult
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioJournalEntry
import app.linkpoint.core.sim.StudioProjectRecoveryResult
import app.linkpoint.core.sim.StudioProjectRecoveryStatus
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.ui.OfflineBuildStudioState
import app.linkpoint.viewer.ui.bakeEditableMeshesForProject
import app.linkpoint.viewer.ui.canonicalBakedMeshName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.IdentityHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class OfflineBuildStudioPersistenceState(
    val isInitialized: Boolean = false,
    val isWorking: Boolean = false,
    val recoveryStatus: StudioProjectRecoveryStatus = StudioProjectRecoveryStatus(
        hasProjectFile = false,
        hasBackupFile = false,
        hasUncommittedTempFile = false,
        journalEntryCount = 0,
    ),
    val showRecoveryBanner: Boolean = false,
    val recoveredFromBackup: Boolean = false,
    val discardedTempFile: Boolean = false,
    val lastAutosaveTimestampMs: Long? = null,
    val lastErrorMessage: String? = null,
    val hasUnsavedChanges: Boolean = false,
    val isExternallyImportedProject: Boolean = false,
)

/**
 * [ViewerHost]-scoped controller for Offline Build Studio state and `.pfs` persistence.
 *
 * Hoists [OfflineBuildStudioState] across tab switches and configuration changes, performs
 * debounced atomic `.pfs` autosaves on [ioDispatcher] into a dedicated subdirectory under
 * `filesDir` (`offline-studio/active-project`), bundles/restores referenced local textures via
 * [StudioLocalAssetStore], and supports crash recovery without starting [LocalGridService].
 */
class OfflineBuildStudioController(
    private val filesDir: File,
    private val studioLocalAssetStore: StudioLocalAssetStore,
    private val tierDefaultsProvider: () -> DeviceTierDefaults,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val autosaveDebounceMs: Long = DEFAULT_AUTOSAVE_DEBOUNCE_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val formatError: (Throwable) -> String = { DEFAULT_PERSISTENCE_ERROR_MESSAGE },
) {
    val state: OfflineBuildStudioState = OfflineBuildStudioState()

    private val _persistenceState = MutableStateFlow(OfflineBuildStudioPersistenceState())
    val persistenceState: StateFlow<OfflineBuildStudioPersistenceState> = _persistenceState.asStateFlow()

    private val _retainedAssetsVersion = MutableStateFlow(0)
    val retainedAssetsVersion: StateFlow<Int> = _retainedAssetsVersion.asStateFlow()

    private sealed class PendingJournalWork {
        abstract val ordinal: Long

        data class ReadyEntry(
            override val ordinal: Long,
            val entry: StudioJournalEntry,
        ) : PendingJournalWork()

        data class PrimUpsert(
            override val ordinal: Long,
            val editKind: String,
            val beforePrim: LocalScenePrim?,
            val afterPrim: LocalScenePrim,
            val hasActiveEditableMesh: Boolean,
        ) : PendingJournalWork()

        data class PrimDelete(
            override val ordinal: Long,
            val localId: Long,
            val beforePrim: LocalScenePrim,
        ) : PendingJournalWork()

        data class MeshBake(
            override val ordinal: Long,
            val localId: Long,
            val meshName: String,
            val editableMesh: EditableStudioMesh,
        ) : PendingJournalWork()

        data class MeshClear(
            override val ordinal: Long,
            val localId: Long,
        ) : PendingJournalWork()
    }

    private data class JournalDrainResult(
        val capturedWatermarkSequence: Long,
        val firstPostCaptureSequence: Long?,
    )

    private data class StagedJournalMesh(
        val assetId: UUID,
        val sidecarFileName: String,
    )

    private data class AutosaveCapture(
        val prims: List<LocalScenePrim>,
        val editableMeshes: Map<Long, EditableStudioMesh>,
        val workspaceSettings: PfsWorkspaceSettings,
        val taskAssetTexts: Map<UUID, String>,
        val capturedOrdinal: Long,
    )

    private data class ProjectSnapshotInputs(
        val prims: List<LocalScenePrim>,
        val editableMeshes: Map<Long, EditableStudioMesh>,
        val workspaceSettings: PfsWorkspaceSettings,
        val taskAssetTexts: Map<UUID, String>,
    )

    private val ioMutex = Mutex()
    private val sessionId: String = UUID.randomUUID().toString()
    private val dirty = AtomicBoolean(false)
    private val userEditedBeforeInit = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val restoringProjectIntoState = AtomicBoolean(false)
    private val autosaveJobLock = Any()
    private val journalStateLock = Any()
    private val nextPendingJournalOrdinal = AtomicLong(0L)
    private var lastDrainedJournalSequence: Long = 0L
    private val firstSessionJournalSequence = AtomicLong(Long.MAX_VALUE)
    private val pendingJournalEntries = ConcurrentLinkedQueue<PendingJournalWork>()
    private var lastJournaledPrims: Map<Long, LocalScenePrim> = emptyMap()
    private var lastJournaledEditableMeshes: Map<Long, Pair<EditableStudioMesh, String>> = emptyMap()
    private var lastJournaledTaskAssetTexts: Map<UUID, String> = emptyMap()
    private var lastJournaledWorkspaceSettings: PfsWorkspaceSettings = PfsWorkspaceSettings().sanitized()
    private val activeBakedSculptByLocalId = HashMap<Long, SculptInfo>()
    private var debouncedAutosaveJob: Job? = null

    @Volatile
    private var retainedManifest: PfsManifest? = null

    @Volatile
    private var importedFromExternalPfs: Boolean = false

    fun isExternallyImportedProject(): Boolean = importedFromExternalPfs

    @Volatile
    private var retainedPbrMaterials: Map<UUID, GltfMaterial> = emptyMap()

    @Volatile
    private var retainedBundledAssets: Map<UUID, PfsBundledAsset> = emptyMap()

    fun retainedPbrMaterial(materialId: UUID): GltfMaterial? = retainedPbrMaterials[materialId]

    fun retainedNonTextureAsset(assetId: UUID): PfsBundledAsset? = retainedBundledAssets[assetId]?.takeIf { it.kind != PfsAssetKind.TEXTURE }

    fun retainedPbrMaterialsSnapshot(): Map<UUID, GltfMaterial> = retainedPbrMaterials

    fun retainedNonTextureAssetsSnapshot(): Map<UUID, PfsBundledAsset> = retainedBundledAssets.filterValues { it.kind != PfsAssetKind.TEXTURE }

    init {
        state.setOnSceneMutatedListener {
            userEditedBeforeInit.set(true)
            setDirtyAndPublish(true)
            enqueueEditJournalDeltas()
            scheduleDebouncedAutosave()
        }
        state.setOnSceneReplacedListener {
            if (!restoringProjectIntoState.get()) {
                setImportedFromExternalPfsAndPublish(false)
            }
        }
    }

    fun projectStore(): StudioProjectStore = studioProjectStore(filesDir, tierDefaultsProvider())

    /**
     * Inspects the dedicated offline studio project store on [ioDispatcher] and automatically
     * restores the latest intact `.pfs` autosave (plus bundled local textures) once per host
     * lifecycle, surfacing a recovery banner when interrupted temp/backup/journal artifacts exist.
     */
    suspend fun ensureLoaded() {
        if (initialized.get()) return
        ioMutex.withLock {
            if (initialized.get()) return
            withContext(ioDispatcher) {
                val _ = runCatching { studioLocalAssetStore.loadFromDisk() }
                val store = projectStore()
                val statusBefore = runCatching { store.inspectRecovery() }
                    .getOrDefault(_persistenceState.value.recoveryStatus)
                var recoveredFromBackup = false
                var discardedTempFile = false
                var loadError: String? = null
                var replayedDirty = false

                if (statusBefore.hasProjectFile || statusBefore.hasBackupFile || statusBefore.hasRecoveryData) {
                    val limits = tierDefaultsProvider().pfsReadLimits
                    val recovery = try {
                        store.openWithRecovery(limits = limits)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        loadError = formatPersistenceError(e)
                        null
                    }
                    if (recovery != null) {
                        recoveredFromBackup = recovery.recoveredFromBackup
                        discardedTempFile = recovery.discardedTempFile
                        val replayed = store.replayJournalEntries(
                            project = recovery.project,
                            entries = recovery.replayedJournalEntries,
                            defaultProjectName = DEFAULT_PROJECT_NAME,
                        )
                        val project = replayed.project
                        if (project != null && !userEditedBeforeInit.get()) {
                            importedFromExternalPfs = false
                            retainProjectMetadata(project)
                            val applied = restoreProjectIntoState(project, guardUserEdits = true)
                            if (applied && replayed.appliedEntries.isNotEmpty()) {
                                setDirtyAndPublish(true)
                                replayedDirty = true
                            }
                        }
                    }
                }

                val statusAfter = runCatching { store.inspectRecovery() }.getOrDefault(statusBefore)
                val shouldShowBanner = statusBefore.hasRecoveryData ||
                    statusAfter.hasRecoveryData ||
                    recoveredFromBackup ||
                    discardedTempFile

                initialized.set(true)
                publishPersistenceState { current ->
                    current.copy(
                        isInitialized = true,
                        recoveryStatus = statusAfter,
                        showRecoveryBanner = shouldShowBanner,
                        recoveredFromBackup = recoveredFromBackup,
                        discardedTempFile = discardedTempFile,
                        lastErrorMessage = loadError,
                    )
                }
                if (replayedDirty) {
                    scheduleDebouncedAutosave()
                }
            }
        }
    }

    /** Schedules an asynchronous flush of any pending unsaved scene edits on [ioDispatcher]. */
    fun flushPendingAutosave() {
        if (!dirty.get()) return
        cancelPendingDebounce()
        val _ = scope.launch(ioDispatcher) {
            val _ = runCatching { flushPendingAutosaveNow() }
        }
    }

    /**
     * Immediately writes any pending scene edits atomically to the dedicated offline studio
     * [StudioProjectStore] on [ioDispatcher]. Returns `null` if no edits are pending.
     */
    suspend fun flushPendingAutosaveNow(): PfsExportResult? {
        cancelPendingDebounce()
        return flushPendingAutosaveInternal()
    }

    private suspend fun flushPendingAutosaveInternal(): PfsExportResult? {
        return ioMutex.withLock {
            if (!dirty.getAndSet(false)) return@withLock null
            withContext(ioDispatcher) {
                try {
                    // Capture the scene, editable meshes, workspace settings, staged text assets, and pending journal ordinal together on the scene owner.
                    val capture = withContext(mainDispatcher) {
                        synchronized(journalStateLock) {
                            AutosaveCapture(
                                prims = state.buildLocalScenePrims(),
                                editableMeshes = state.editableMeshSnapshot(),
                                workspaceSettings = state.snapshotWorkspaceSettings(),
                                taskAssetTexts = state.taskAssetTextsSnapshot(),
                                capturedOrdinal = nextPendingJournalOrdinal.get(),
                            )
                        }
                    }
                    val project = buildProjectSnapshot(
                        projectName = DEFAULT_PROJECT_NAME,
                        prims = capture.prims,
                        workspaceSettings = capture.workspaceSettings,
                        editableMeshes = capture.editableMeshes,
                        taskAssetTexts = capture.taskAssetTexts,
                    )
                    val store = projectStore()
                    val drainBeforeSave = drainPendingJournalEntriesLocked(
                        store = store,
                        captureOrdinal = capture.capturedOrdinal,
                    )
                    val watermark = drainBeforeSave.capturedWatermarkSequence
                    val exported = store.saveAtomic(
                        project,
                        clearJournal = true,
                        clearJournalThroughSequence = watermark,
                        clearJournalSessionId = sessionId,
                    )
                    synchronized(journalStateLock) {
                        // Preserve the current-session floor for edits made after capture.
                        // Explicit recovery must still treat those unsaved edits as active.
                        if (firstSessionJournalSequence.get() <= watermark) {
                            val nextPostCapture = drainBeforeSave.firstPostCaptureSequence
                            firstSessionJournalSequence.set(
                                when {
                                    nextPostCapture != null -> nextPostCapture
                                    lastDrainedJournalSequence > watermark -> watermark + 1L
                                    else -> Long.MAX_VALUE
                                },
                            )
                        }
                    }
                    val _ = drainPendingJournalEntriesLocked(store)
                    val status = runCatching { store.inspectRecovery() }
                        .getOrDefault(_persistenceState.value.recoveryStatus)
                    publishPersistenceState { current ->
                        current.copy(
                            recoveryStatus = status,
                            lastAutosaveTimestampMs = clockMs(),
                            lastErrorMessage = null,
                        )
                    }
                    exported
                } catch (e: CancellationException) {
                    setDirtyAndPublish(true)
                    throw e
                } catch (e: Exception) {
                    setDirtyAndPublish(true) {
                        it.copy(lastErrorMessage = formatPersistenceError(e))
                    }
                    throw e
                }
            }
        }
    }

    /**
     * Explicitly runs [StudioProjectStore.openWithRecovery] using the active device tier's
     * [app.linkpoint.core.sim.PfsReadLimits] and restores both scene prims and bundled local
     * textures into [state] and [studioLocalAssetStore].
     *
     * When [discardSessionEdits] is `false` (default), recovery fails closed if active-session
     * edits exist. When `true` (after explicit user confirmation), current-session edits and
     * journal entries are discarded while preserving and replaying intact pre-session entries.
     */
    suspend fun recoverFromStore(discardSessionEdits: Boolean = false): StudioProjectRecoveryResult {
        cancelPendingDebounce()
        return ioMutex.withLock {
            _persistenceState.update { it.copy(isWorking = true, lastErrorMessage = null) }
            try {
                withContext(ioDispatcher) {
                    if (discardSessionEdits) {
                        cancelPendingDebounce()
                        synchronized(journalStateLock) {
                            pendingJournalEntries.clear()
                        }
                    } else {
                        // Sequence numbers are not session identities: edits made before initialization
                        // can start at 1 even when the existing journal contains higher sequences.
                        // Never rewrite or clear the journal as part of unconfirmed recovery.
                        check(!hasActiveSessionJournalEdits()) {
                            RECOVERY_UNSAVED_EDITS_MESSAGE
                        }
                    }
                    val store = projectStore()
                    val rawResult = store.openWithRecovery(limits = tierDefaultsProvider().pfsReadLimits)
                    val entriesToReplay = if (discardSessionEdits) {
                        rawResult.replayedJournalEntries.filterNot { it.sessionId == sessionId }
                    } else {
                        rawResult.replayedJournalEntries
                    }
                    val replayed = store.replayJournalEntries(
                        project = rawResult.project,
                        entries = entriesToReplay,
                        defaultProjectName = DEFAULT_PROJECT_NAME,
                    )
                    val result = rawResult.copy(
                        project = replayed.project,
                        replayedJournalEntries = replayed.appliedEntries,
                    )
                    val project = result.project
                    var replayedDirty = false
                    if (project != null) {
                        check(
                            restoreProjectIntoState(
                                project = project,
                                guardUserEdits = false,
                                guardSessionEdits = !discardSessionEdits,
                                resetSessionEditTracking = discardSessionEdits,
                            ),
                        ) {
                            RECOVERY_UNSAVED_EDITS_MESSAGE
                        }
                        retainProjectMetadata(project)
                        importedFromExternalPfs = false
                        replayedDirty = replayed.appliedEntries.isNotEmpty()
                        setDirtyAndPublish(replayedDirty)
                    } else if (discardSessionEdits) {
                        synchronized(journalStateLock) {
                            firstSessionJournalSequence.set(Long.MAX_VALUE)
                            pendingJournalEntries.clear()
                        }
                        userEditedBeforeInit.set(false)
                        importedFromExternalPfs = false
                    }
                    if (discardSessionEdits) {
                        val _ = store.pruneJournalEntriesForSession(sessionId)
                    }
                    val statusAfter = runCatching { store.inspectRecovery() }
                        .getOrDefault(_persistenceState.value.recoveryStatus)
                    publishPersistenceState { current ->
                        current.copy(
                            isInitialized = true,
                            isWorking = false,
                            recoveryStatus = statusAfter,
                            showRecoveryBanner = statusAfter.hasRecoveryData,
                            recoveredFromBackup = result.recoveredFromBackup,
                            discardedTempFile = result.discardedTempFile,
                            lastErrorMessage = null,
                        )
                    }
                    if (replayedDirty) {
                        scheduleDebouncedAutosave()
                    }
                    result
                }
            } catch (e: CancellationException) {
                publishPersistenceState { it.copy(isWorking = false) }
                throw e
            } catch (e: Exception) {
                publishPersistenceState {
                    it.copy(isWorking = false, lastErrorMessage = formatPersistenceError(e))
                }
                throw e
            }
        }
    }

    /** Returns the active project name from retained metadata, or [DEFAULT_PROJECT_NAME]. */
    fun currentProjectName(): String = retainedManifest?.projectName?.takeIf { it.isNotBlank() } ?: DEFAULT_PROJECT_NAME

    /**
     * Captures a [PrimforgeProject] snapshot of the active offline scene and its referenced
     * local textures on [ioDispatcher] without writing to disk or touching live sessions.
     */
    suspend fun snapshotProject(
        projectName: String = DEFAULT_PROJECT_NAME,
    ): PrimforgeProject = ioMutex.withLock {
        withContext(ioDispatcher) {
            buildProjectSnapshot(projectName)
        }
    }

    /**
     * Serializes the current offline scene and all referenced local texture PNGs to [output] as a
     * portable `.pfs` archive on [ioDispatcher].
     */
    suspend fun exportPfs(
        output: OutputStream,
        projectName: String = DEFAULT_PROJECT_NAME,
    ): PfsExportResult = ioMutex.withLock {
        _persistenceState.update { it.copy(isWorking = true, lastErrorMessage = null) }
        try {
            withContext(ioDispatcher) {
                val project = buildProjectSnapshot(projectName)
                PrimforgeProjectCodec.write(project = project, output = output)
            }
        } finally {
            _persistenceState.update { it.copy(isWorking = false) }
        }
    }

    /**
     * Resets the active offline studio session to a fresh local project with a newly generated
     * [PfsManifest.projectId], clearing retained external metadata and resetting external-import
     * taint tracking.
     */
    suspend fun startNewLocalProject(projectName: String = DEFAULT_PROJECT_NAME) {
        cancelPendingDebounce()
        ioMutex.withLock {
            withContext(ioDispatcher) {
                val freshProject = PrimforgeProject(
                    manifest = PfsManifest(projectName = projectName),
                    regionName = projectName,
                )
                importedFromExternalPfs = false
                retainProjectMetadata(freshProject)
                val _ = restoreProjectIntoState(
                    project = freshProject,
                    guardUserEdits = false,
                    resetSessionEditTracking = true,
                )
                synchronized(journalStateLock) {
                    pendingJournalEntries.clear()
                }
                setDirtyAndPublish(false) { current ->
                    current.copy(
                        isInitialized = true,
                        lastErrorMessage = null,
                    )
                }
            }
        }
    }

    /**
     * Imports a `.pfs` archive from [input] enforcing the active device tier's
     * [app.linkpoint.core.sim.PfsReadLimits], rotates `manifest.projectId` to a fresh local UUID
     * to isolate untrusted archives from existing live manifests, re-registers extracted local
     * textures into [studioLocalAssetStore], restores prims into [state], and atomically persists
     * the opened project as the active studio autosave.
     */
    suspend fun importPfs(input: InputStream): PfsImportResult {
        cancelPendingDebounce()
        return ioMutex.withLock {
            _persistenceState.update { it.copy(isWorking = true, lastErrorMessage = null) }
            try {
                withContext(ioDispatcher) {
                    val limits = tierDefaultsProvider().pfsReadLimits
                    val parsed = StudioPlanCodec.readProjectResult(input = input, limits = limits)
                    val imported = isolateExternalPfsImport(parsed)
                    importedFromExternalPfs = true
                    retainProjectMetadata(imported.project)
                    val _ = restoreProjectIntoState(imported.project, guardUserEdits = false)
                    dirty.set(true)
                    val store = projectStore()
                    var saveError: String? = null
                    var savedTimestampMs: Long? = _persistenceState.value.lastAutosaveTimestampMs
                    try {
                        val _ = store.saveAtomic(imported.project, clearJournal = true)
                        firstSessionJournalSequence.set(Long.MAX_VALUE)
                        dirty.set(false)
                        savedTimestampMs = clockMs()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        dirty.set(true)
                        saveError = formatPersistenceError(e)
                    }
                    val statusAfter = runCatching { store.inspectRecovery() }
                        .getOrDefault(_persistenceState.value.recoveryStatus)
                    publishPersistenceState { current ->
                        current.copy(
                            isInitialized = true,
                            isWorking = false,
                            recoveryStatus = statusAfter,
                            showRecoveryBanner = false,
                            recoveredFromBackup = false,
                            discardedTempFile = false,
                            lastAutosaveTimestampMs = savedTimestampMs,
                            lastErrorMessage = saveError,
                        )
                    }
                    imported
                }
            } catch (e: CancellationException) {
                publishPersistenceState { it.copy(isWorking = false) }
                throw e
            } catch (e: Exception) {
                publishPersistenceState {
                    it.copy(isWorking = false, lastErrorMessage = formatPersistenceError(e))
                }
                throw e
            }
        }
    }

    private fun formatPersistenceError(error: Throwable): String = formatError(error).takeIf { it.isNotBlank() } ?: DEFAULT_PERSISTENCE_ERROR_MESSAGE

    fun dismissRecoveryBanner() {
        _persistenceState.update { it.copy(showRecoveryBanner = false) }
    }

    private fun setDirtyAndPublish(
        isDirty: Boolean,
        transform: (OfflineBuildStudioPersistenceState) -> OfflineBuildStudioPersistenceState = { it },
    ) {
        dirty.set(isDirty)
        publishPersistenceState(transform)
    }

    private fun setImportedFromExternalPfsAndPublish(isExternal: Boolean) {
        importedFromExternalPfs = isExternal
        publishPersistenceState { it }
    }

    private fun publishPersistenceState(
        transform: (OfflineBuildStudioPersistenceState) -> OfflineBuildStudioPersistenceState,
    ) {
        _persistenceState.update { current ->
            transform(current).copy(
                hasUnsavedChanges = dirty.get(),
                isExternallyImportedProject = importedFromExternalPfs,
            )
        }
    }

    private fun syncJournalBaseline(
        prims: List<LocalScenePrim>,
        editableMeshes: Map<Long, EditableStudioMesh>,
        taskAssetTexts: Map<UUID, String>,
        workspaceSettings: PfsWorkspaceSettings,
    ) {
        synchronized(journalStateLock) {
            val primsById = prims.associateBy { it.localId }
            lastJournaledPrims = primsById
            lastJournaledEditableMeshes = editableMeshes
                .filterKeys { it in primsById }
                .mapValues { (localId, mesh) ->
                    val meshName = canonicalBakedMeshName(primsById[localId]?.name)
                    mesh to meshName
                }
            lastJournaledTaskAssetTexts = HashMap(taskAssetTexts)
            lastJournaledWorkspaceSettings = workspaceSettings.sanitized()
            activeBakedSculptByLocalId.clear()
            pendingJournalEntries.clear()
        }
    }

    private fun enqueueEditJournalDeltas() {
        val currentPrims = state.buildLocalScenePrims().associateBy { it.localId }
        val currentEditableMeshes = state.editableMeshSnapshot()
        val currentEditableWithNames = LinkedHashMap<Long, Pair<EditableStudioMesh, String>>(currentEditableMeshes.size)
        for ((localId, mesh) in currentEditableMeshes) {
            val prim = currentPrims[localId] ?: continue
            val meshName = canonicalBakedMeshName(prim.name)
            currentEditableWithNames[localId] = mesh to meshName
        }
        val currentTaskAssetTexts = state.taskAssetTextsSnapshot()
        val currentWorkspaceSettings = state.snapshotWorkspaceSettings().sanitized()
        val deltas = ArrayList<PendingJournalWork>()
        synchronized(journalStateLock) {
            val previousPrims = lastJournaledPrims
            val previousEditableMeshes = lastJournaledEditableMeshes
            val previousTaskAssetTexts = lastJournaledTaskAssetTexts
            val previousWorkspaceSettings = lastJournaledWorkspaceSettings

            val taskAssetKindById = HashMap<UUID, PfsAssetKind>()
            for (prim in previousPrims.values) {
                for (item in prim.taskInventory) {
                    val assetId = item.assetId ?: continue
                    if (item.isScript) {
                        taskAssetKindById[assetId] = PfsAssetKind.SCRIPT
                    } else if (item.isNotecard) {
                        taskAssetKindById[assetId] = PfsAssetKind.NOTECARD
                    }
                }
            }
            for (prim in currentPrims.values) {
                for (item in prim.taskInventory) {
                    val assetId = item.assetId ?: continue
                    if (item.isScript) {
                        taskAssetKindById[assetId] = PfsAssetKind.SCRIPT
                    } else if (item.isNotecard) {
                        taskAssetKindById[assetId] = PfsAssetKind.NOTECARD
                    }
                }
            }

            // 1. Editable mesh bakes & clears (encoded and staged on ioDispatcher inside ioMutex).
            for ((localId, meshWithName) in currentEditableWithNames) {
                if (previousEditableMeshes[localId] != meshWithName) {
                    val _ = deltas.add(
                        PendingJournalWork.MeshBake(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            localId = localId,
                            meshName = meshWithName.second,
                            editableMesh = meshWithName.first,
                        ),
                    )
                }
            }
            for (localId in previousEditableMeshes.keys) {
                if (localId !in currentEditableWithNames && localId in currentPrims) {
                    val _ = deltas.add(
                        PendingJournalWork.MeshClear(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            localId = localId,
                        ),
                    )
                }
            }

            // 2. Prim creations, updates, and deletions.
            for ((localId, afterPrim) in currentPrims) {
                val beforePrim = previousPrims[localId]
                val hasActiveEditableMesh = localId in currentEditableWithNames
                val meshRemovedWithOriginalSculpt =
                    localId in previousEditableMeshes && !hasActiveEditableMesh && afterPrim.sculpt != null
                if (beforePrim == null) {
                    val _ = deltas.add(
                        PendingJournalWork.PrimUpsert(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
                            beforePrim = null,
                            afterPrim = afterPrim,
                            hasActiveEditableMesh = hasActiveEditableMesh,
                        ),
                    )
                } else if (beforePrim != afterPrim || meshRemovedWithOriginalSculpt) {
                    val _ = deltas.add(
                        PendingJournalWork.PrimUpsert(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                            beforePrim = beforePrim,
                            afterPrim = afterPrim,
                            hasActiveEditableMesh = hasActiveEditableMesh,
                        ),
                    )
                }
            }
            for ((localId, beforePrim) in previousPrims) {
                if (localId !in currentPrims) {
                    val _ = deltas.add(
                        PendingJournalWork.PrimDelete(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            localId = localId,
                            beforePrim = beforePrim,
                        ),
                    )
                }
            }

            // 3. Staged task text assets (scripts & notecards).
            for ((assetId, afterText) in currentTaskAssetTexts) {
                val beforeText = previousTaskAssetTexts[assetId]
                if (beforeText == null || beforeText != afterText) {
                    val kind = taskAssetKindById[assetId] ?: PfsAssetKind.NOTECARD
                    val editKind = if (beforeText == null) {
                        StudioProjectStore.JOURNAL_EDIT_KIND_CREATE
                    } else {
                        StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE
                    }
                    val _ = deltas.add(
                        PendingJournalWork.ReadyEntry(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            entry = StudioJournalEntry(
                                sequence = 0L,
                                localId = 0L,
                                editKind = editKind,
                                beforeJson = "",
                                afterJson = PrimforgeProjectCodec.encodeTaskTextJson(afterText),
                                sessionId = sessionId,
                                recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_TASK_TEXT_ASSET,
                                assetId = assetId.toString(),
                                assetKind = kind.name,
                                assetExtension = kind.defaultExtension,
                            ),
                        ),
                    )
                }
            }
            for (assetId in previousTaskAssetTexts.keys) {
                if (assetId !in currentTaskAssetTexts) {
                    val kind = taskAssetKindById[assetId] ?: PfsAssetKind.NOTECARD
                    val _ = deltas.add(
                        PendingJournalWork.ReadyEntry(
                            ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                            entry = StudioJournalEntry(
                                sequence = 0L,
                                localId = 0L,
                                editKind = StudioProjectStore.JOURNAL_EDIT_KIND_DELETE,
                                beforeJson = "",
                                afterJson = "",
                                sessionId = sessionId,
                                recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_TASK_TEXT_ASSET,
                                assetId = assetId.toString(),
                                assetKind = kind.name,
                                assetExtension = kind.defaultExtension,
                            ),
                        ),
                    )
                }
            }

            // 4. Workspace settings.
            if (currentWorkspaceSettings != previousWorkspaceSettings) {
                val _ = deltas.add(
                    PendingJournalWork.ReadyEntry(
                        ordinal = nextPendingJournalOrdinal.incrementAndGet(),
                        entry = StudioJournalEntry(
                            sequence = 0L,
                            localId = 0L,
                            editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                            beforeJson = PrimforgeProjectCodec.encodeWorkspaceSettingsJson(previousWorkspaceSettings),
                            afterJson = PrimforgeProjectCodec.encodeWorkspaceSettingsJson(currentWorkspaceSettings),
                            sessionId = sessionId,
                            recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_WORKSPACE_SETTINGS,
                        ),
                    ),
                )
            }

            lastJournaledPrims = currentPrims
            lastJournaledEditableMeshes = currentEditableWithNames
            lastJournaledTaskAssetTexts = HashMap(currentTaskAssetTexts)
            lastJournaledWorkspaceSettings = currentWorkspaceSettings
            for (pending in deltas) {
                val _ = pendingJournalEntries.add(pending)
            }
        }
        if (deltas.isEmpty()) return
        val _ = scope.launch(ioDispatcher) {
            val _ = runCatching {
                ioMutex.withLock {
                    val _ = drainPendingJournalEntriesLocked(projectStore())
                }
            }
        }
    }

    private fun drainPendingJournalEntriesLocked(
        store: StudioProjectStore,
        captureOrdinal: Long? = null,
    ): JournalDrainResult {
        var watermarkSequence = synchronized(journalStateLock) {
            lastDrainedJournalSequence
        }
        var firstPostCaptureSequence: Long? = null
        val stagedMeshes = IdentityHashMap<EditableStudioMesh, HashMap<String, StagedJournalMesh>>()
        while (true) {
            val pending = pendingJournalEntries.peek() ?: break
            // Keep a failed append queued rather than silently discarding the edit.
            val written = when (pending) {
                is PendingJournalWork.ReadyEntry -> store.appendJournalEntryAssigningSequence(pending.entry)

                is PendingJournalWork.MeshBake -> {
                    val byName = stagedMeshes.getOrPut(pending.editableMesh) { HashMap() }
                    val staged = byName.getOrPut(pending.meshName) {
                        val llMeshBytes = pending.editableMesh.encodeToLlMesh(name = pending.meshName)
                        val assetId = UUID.nameUUIDFromBytes(llMeshBytes)
                        val sidecarFileName = store.stageJournalAsset(
                            bytes = llMeshBytes,
                            extension = PfsAssetKind.MESH.defaultExtension,
                        )
                        StagedJournalMesh(
                            assetId = assetId,
                            sidecarFileName = sidecarFileName,
                        )
                    }
                    val entry = StudioJournalEntry(
                        sequence = 0L,
                        localId = pending.localId,
                        editKind = StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                        beforeJson = "",
                        afterJson = "",
                        sessionId = sessionId,
                        recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_MESH_BAKE,
                        assetId = staged.assetId.toString(),
                        assetKind = PfsAssetKind.MESH.name,
                        assetExtension = PfsAssetKind.MESH.defaultExtension,
                        sidecarFileName = staged.sidecarFileName,
                        sculptType = StudioProjectStore.DEFAULT_MESH_SCULPT_TYPE,
                    )
                    val appended = store.appendJournalEntryAssigningSequence(entry)
                    synchronized(journalStateLock) {
                        activeBakedSculptByLocalId[pending.localId] = SculptInfo(
                            assetId = staged.assetId,
                            type = StudioProjectStore.DEFAULT_MESH_SCULPT_TYPE,
                        )
                    }
                    appended
                }

                is PendingJournalWork.MeshClear -> {
                    val entry = StudioJournalEntry(
                        sequence = 0L,
                        localId = pending.localId,
                        editKind = StudioProjectStore.JOURNAL_EDIT_KIND_DELETE,
                        beforeJson = "",
                        afterJson = "",
                        sessionId = sessionId,
                        recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_MESH_CLEAR,
                    )
                    val appended = store.appendJournalEntryAssigningSequence(entry)
                    synchronized(journalStateLock) {
                        val _ = activeBakedSculptByLocalId.remove(pending.localId)
                    }
                    appended
                }

                is PendingJournalWork.PrimUpsert -> {
                    val activeSculpt = if (pending.hasActiveEditableMesh) {
                        synchronized(journalStateLock) { activeBakedSculptByLocalId[pending.afterPrim.localId] }
                    } else {
                        null
                    }
                    val resolvedAfter = if (activeSculpt != null) {
                        pending.afterPrim.copy(sculpt = activeSculpt)
                    } else {
                        pending.afterPrim
                    }
                    val resolvedBefore = pending.beforePrim?.let { before ->
                        if (activeSculpt != null && before.sculpt == null) {
                            before.copy(sculpt = activeSculpt)
                        } else {
                            before
                        }
                    }
                    val entry = StudioJournalEntry(
                        sequence = 0L,
                        localId = resolvedAfter.localId,
                        editKind = pending.editKind,
                        beforeJson = resolvedBefore?.let(PrimforgeProjectCodec::encodePrimJson).orEmpty(),
                        afterJson = PrimforgeProjectCodec.encodePrimJson(resolvedAfter),
                        sessionId = sessionId,
                        recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_PRIM,
                    )
                    store.appendJournalEntryAssigningSequence(entry)
                }

                is PendingJournalWork.PrimDelete -> {
                    val activeSculpt = synchronized(journalStateLock) { activeBakedSculptByLocalId[pending.localId] }
                    val resolvedBefore = if (activeSculpt != null && pending.beforePrim.sculpt == null) {
                        pending.beforePrim.copy(sculpt = activeSculpt)
                    } else {
                        pending.beforePrim
                    }
                    val entry = StudioJournalEntry(
                        sequence = 0L,
                        localId = pending.localId,
                        editKind = StudioProjectStore.JOURNAL_EDIT_KIND_DELETE,
                        beforeJson = PrimforgeProjectCodec.encodePrimJson(resolvedBefore),
                        afterJson = "",
                        sessionId = sessionId,
                        recordKind = StudioProjectStore.JOURNAL_RECORD_KIND_PRIM,
                    )
                    val appended = store.appendJournalEntryAssigningSequence(entry)
                    synchronized(journalStateLock) {
                        val _ = activeBakedSculptByLocalId.remove(pending.localId)
                    }
                    appended
                }
            }
            synchronized(journalStateLock) {
                lastDrainedJournalSequence = written.sequence
                val _ = firstSessionJournalSequence.compareAndSet(Long.MAX_VALUE, written.sequence)
                val _ = pendingJournalEntries.poll()
                if (captureOrdinal != null) {
                    if (pending.ordinal <= captureOrdinal) {
                        watermarkSequence = written.sequence
                    } else if (firstPostCaptureSequence == null) {
                        firstPostCaptureSequence = written.sequence
                    }
                } else {
                    watermarkSequence = written.sequence
                }
            }
        }
        return JournalDrainResult(
            capturedWatermarkSequence = watermarkSequence,
            firstPostCaptureSequence = firstPostCaptureSequence,
        )
    }

    private fun scheduleDebouncedAutosave() {
        synchronized(autosaveJobLock) {
            debouncedAutosaveJob?.cancel()
            debouncedAutosaveJob = scope.launch(ioDispatcher) {
                if (autosaveDebounceMs > 0L) {
                    delay(autosaveDebounceMs)
                }
                val _ = runCatching { flushPendingAutosaveInternal() }
            }
        }
    }

    private fun cancelPendingDebounce() {
        synchronized(autosaveJobLock) {
            debouncedAutosaveJob?.cancel()
            debouncedAutosaveJob = null
        }
    }

    private fun retainProjectMetadata(project: PrimforgeProject) {
        retainedManifest = project.manifest
        retainedPbrMaterials = project.pbrMaterials.toMap()
        retainedBundledAssets = project.assets.filterNot { (id, asset) ->
            LocalScenePrimMapper.isManagedLocalPngTexture(id, asset)
        }
        _retainedAssetsVersion.update { it + 1 }
    }

    private fun hasActiveSessionJournalEdits(): Boolean = synchronized(journalStateLock) {
        firstSessionJournalSequence.get() != Long.MAX_VALUE || pendingJournalEntries.isNotEmpty()
    }

    private suspend fun restoreProjectIntoState(
        project: PrimforgeProject,
        guardUserEdits: Boolean,
        guardSessionEdits: Boolean = false,
        resetSessionEditTracking: Boolean = false,
    ): Boolean {
        val _ = LocalScenePrimMapper.restoreBundledLocalTextures(
            project = project,
            assetStore = studioLocalAssetStore,
        )
        val restored = LocalScenePrimMapper.restoreSceneSnapshot(project.prims)
        val restoredTaskAssetTexts = PrimforgeProjectCodec.extractTaskInventoryAssetTexts(project)
        return withContext(mainDispatcher) {
            if ((!guardUserEdits || !userEditedBeforeInit.get()) &&
                (!guardSessionEdits || !hasActiveSessionJournalEdits())
            ) {
                restoringProjectIntoState.set(true)
                try {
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
                } finally {
                    restoringProjectIntoState.set(false)
                }
                state.restoreWorkspaceSettings(project.workspaceSettings)
                syncJournalBaseline(
                    prims = project.prims,
                    editableMeshes = emptyMap(),
                    taskAssetTexts = restoredTaskAssetTexts,
                    workspaceSettings = state.snapshotWorkspaceSettings(),
                )
                if (resetSessionEditTracking) {
                    synchronized(journalStateLock) {
                        firstSessionJournalSequence.set(Long.MAX_VALUE)
                    }
                    userEditedBeforeInit.set(false)
                }
                true
            } else {
                false
            }
        }
    }

    private suspend fun buildProjectSnapshot(projectName: String): PrimforgeProject {
        val inputs = withContext(mainDispatcher) {
            ProjectSnapshotInputs(
                prims = state.buildLocalScenePrims(),
                editableMeshes = state.editableMeshSnapshot(),
                workspaceSettings = state.snapshotWorkspaceSettings(),
                taskAssetTexts = state.taskAssetTextsSnapshot(),
            )
        }
        return buildProjectSnapshot(
            projectName = projectName,
            prims = inputs.prims,
            workspaceSettings = inputs.workspaceSettings,
            editableMeshes = inputs.editableMeshes,
            taskAssetTexts = inputs.taskAssetTexts,
        )
    }

    private fun buildProjectSnapshot(
        projectName: String,
        prims: List<LocalScenePrim>,
        workspaceSettings: PfsWorkspaceSettings,
        editableMeshes: Map<Long, EditableStudioMesh> = emptyMap(),
        taskAssetTexts: Map<UUID, String> = emptyMap(),
    ): PrimforgeProject {
        val (bakedPrims, bakedMeshAssets) = bakeEditableMeshesForProject(prims, editableMeshes)
        val liveRefs = PrimforgeProjectCodec.collectLiveAssetReferences(
            prims = bakedPrims,
            pbrMaterials = retainedPbrMaterials,
        )
        val livePbrMaterials = liveRefs.pbrMaterials
        val liveAssetIds = liveRefs.referencedAssetIds
        val liveRetainedAssets = LinkedHashMap<UUID, PfsBundledAsset>()
        for ((id, asset) in retainedBundledAssets) {
            if (id in liveAssetIds) {
                liveRetainedAssets[id] = asset
            }
        }
        val textureAssets = LocalScenePrimMapper.collectReferencedLocalTextureAssets(
            prims = bakedPrims,
            textureStore = studioLocalAssetStore,
            pbrMaterials = livePbrMaterials,
        )
        val taskTextAssets = PrimforgeProjectCodec.collectTaskInventoryTextAssets(
            prims = bakedPrims,
            taskAssetTexts = taskAssetTexts,
        )
        val mergedAssets = LinkedHashMap<UUID, PfsBundledAsset>(
            liveRetainedAssets.size + textureAssets.size + bakedMeshAssets.size + taskTextAssets.size,
        )
        mergedAssets.putAll(liveRetainedAssets)
        mergedAssets.putAll(textureAssets)
        mergedAssets.putAll(bakedMeshAssets)
        mergedAssets.putAll(taskTextAssets)
        val baseManifest = retainedManifest
        val effectiveName = if (
            projectName == DEFAULT_PROJECT_NAME &&
            baseManifest != null &&
            baseManifest.projectName.isNotBlank()
        ) {
            baseManifest.projectName
        } else {
            projectName
        }
        val manifest = baseManifest?.copy(
            schemaVersion = PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
            projectName = effectiveName,
            updatedAtUtc = Instant.now().toString(),
        ) ?: PfsManifest(projectName = effectiveName)
        return PrimforgeProject(
            manifest = manifest,
            regionName = effectiveName,
            prims = bakedPrims,
            pbrMaterials = livePbrMaterials,
            assets = mergedAssets,
            workspaceSettings = workspaceSettings,
        )
    }

    companion object {
        const val DEFAULT_AUTOSAVE_DEBOUNCE_MS: Long = 1_500L
        const val DEFAULT_PROJECT_NAME: String = "Offline Build Studio"
        const val ACTIVE_PROJECT_SUBDIR: String = "offline-studio/active-project"
        private const val RECOVERY_UNSAVED_EDITS_MESSAGE =
            "Recovery cannot replace unsaved edits. Export the current scene separately before reopening the saved project."
        private const val DEFAULT_PERSISTENCE_ERROR_MESSAGE =
            "Could not load or save the offline studio project."

        fun isolateExternalPfsImport(imported: PfsImportResult): PfsImportResult {
            val originalProjectId = imported.project.manifest.projectId
            var isolatedProjectId = UUID.randomUUID().toString()
            while (isolatedProjectId == originalProjectId) {
                isolatedProjectId = UUID.randomUUID().toString()
            }
            return imported.copy(
                project = imported.project.copy(
                    manifest = imported.project.manifest.copy(projectId = isolatedProjectId),
                ),
            )
        }

        fun projectDir(filesDir: File): File = File(filesDir, ACTIVE_PROJECT_SUBDIR)

        fun studioProjectStore(
            filesDir: File,
            tierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
        ): StudioProjectStore = StudioProjectStore.forDeviceTier(
            projectDir = projectDir(filesDir),
            tierDefaults = tierDefaults,
        )

        fun storageContributor(
            filesDir: File,
            tierDefaultsProvider: () -> DeviceTierDefaults,
        ): ExternalStorageContributor = ExternalStorageContributor(
            id = AssetCacheManager.CONTRIBUTOR_OFFLINE_STUDIO_PROJECT,
            purgePriority = 14,
            bytesUsedProvider = { studioProjectStore(filesDir, tierDefaultsProvider()).totalBytesOnDisk() },
            reclaimer = { bytesToFree -> studioProjectStore(filesDir, tierDefaultsProvider()).reclaimBytes(bytesToFree) },
            clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
        )
    }
}
