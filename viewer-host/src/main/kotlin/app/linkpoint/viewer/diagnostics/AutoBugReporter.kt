package app.linkpoint.viewer.diagnostics

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.BugBreadcrumb
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.GitHubIssuePayload
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.PersistedSessionContext
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.TextureDecodeTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.diagnostics.UiFramePerformanceTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.bugAutoCaptureEnabled
import app.linkpoint.viewer.data.bugAutoSaveDownloadsEnabled
import app.linkpoint.viewer.data.bugAutoUploadEnabled
import app.linkpoint.viewer.data.bugLastExitTimestampMs
import app.linkpoint.viewer.data.bugUploadEndpoint
import app.linkpoint.viewer.getPackageInfoCompat
import app.linkpoint.viewer.net.evictConnectionPoolOffMainThread
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderBackendProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Automatic crash, native-exit/ANR, coroutine, renderer, and user bug-reporting engine.
 *
 * - Installs a JVM [Thread.UncaughtExceptionHandler] before renderer/session init so fatal crashes
 *   are persisted atomically and synchronously (`fd.sync()` + `SharedPreferences.commit()`) and
 *   sanitized on-device before delegating to the previous handler.
 * - On Android 11+ (API 30+), inspects [ActivityManager.getHistoricalProcessExitReasons] on startup
 *   to automatically capture native C++ (Filament / WebRTC) crashes and ANRs from the previous run.
 * - Deduplicates repeated errors via SHA-256 fingerprint, attaches sanitized breadcrumbs + mobile
 *   `.filamat` shader status, and performs hands-off background Schema v1 POSTs with Bearer auth
 *   to [DEFAULT_ENDPOINT] while keeping GitHub issue creation and Downloads export available.
 */
class AutoBugReporter(
    internal val context: Context?,
    internal val prefs: Prefs,
    internal val reportsDir: File,
    installDefaultHandler: Boolean = true,
    internal val urlLauncher: ((Context?, String) -> Boolean)? = null,
    internal val downloadsExporter: ((Context?, String, String) -> BugReportSaveResult)? = null,
    internal val appKey: String = readManifestAppKey(context),
    internal val reportUploader: ((endpoint: String, payload: ByteArray, headers: Map<String, String>) -> Int)? = null,
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    maxReportsDirBytes: Long = DEFAULT_MAX_REPORTS_DIR_BYTES,
    internal val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    deferStartupActivation: Boolean = false,
) : app.linkpoint.viewer.world.WorldErrorReporter {
    override fun captureRendererError(
        throwable: Throwable,
        title: String,
        syncToDisk: Boolean,
    ) {
        val _ =
            captureException(
                throwable = throwable,
                severity = BugReportSeverity.RENDERER_ERROR,
                title = title,
                syncToDisk = syncToDisk,
            )
    }

    @Volatile
    internal var effectiveMaxReportsDirBytes: Long = maxReportsDirBytes.coerceAtLeast(0L)

    val maxReportsDirBytes: Long get() = effectiveMaxReportsDirBytes

    internal val uploadHttpClientDelegate: Lazy<OkHttpClient> = lazy {
        createAutoBugReportUploadHttpClient(endpointPolicy)
    }

    internal val uploadHttpClient: OkHttpClient by uploadHttpClientDelegate

    val isUploadHttpClientInitialized: Boolean
        get() = uploadHttpClientDelegate.isInitialized()

    constructor(
        context: Context,
        prefs: Prefs,
        deferStartupActivation: Boolean = true,
    ) : this(
        context = context,
        prefs = prefs,
        reportsDir = File(context.filesDir, "bug_reports"),
        installDefaultHandler = true,
        urlLauncher = null,
        downloadsExporter = null,
        appKey = readManifestAppKey(context),
        reportUploader = null,
        maxReportsDirBytes = prefs.deviceTierDefaults.bugReportsMaxBytes,
        endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        deferStartupActivation = deferStartupActivation,
    )

    internal val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val diskQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    internal val appVersion = AppVersion.read(context)

    internal val breadcrumbLock = Any()
    internal val breadcrumbs = ArrayDeque<BugBreadcrumb>(MAX_BREADCRUMBS)
    private val _breadcrumbRevision = MutableStateFlow(0L)
    val breadcrumbRevision: StateFlow<Long> = _breadcrumbRevision.asStateFlow()
    internal val storeLock = Any()
    internal val diskLoadLock = Any()
    internal val uploadMutex = Mutex()
    internal val autoExportedReportIds = HashSet<String>()
    internal val preUiCrashMarker = File(reportsDir, PRE_UI_CRASH_MARKER_NAME)
    private val sessionContextFile = File(reportsDir, SESSION_CONTEXT_NAME)
    internal val undoStagingRootDir = File(reportsDir, UNDO_STAGING_DIR_NAME)
    internal val activeUndoTokensLock = Any()
    internal val activeUndoTokens = HashSet<String>()

    /**
     * Previous run's persisted session context, loaded before this run records any
     * breadcrumb (which overwrites the file). Attached to ApplicationExitInfo reports
     * so native crash / ANR / LMK reports carry the dead run's breadcrumbs, screen,
     * region and connection state. Rotated away after exit ingestion.
     */
    @Volatile
    private var previousRunContext: PersistedSessionContext? = null

    @Volatile
    private var previousRunContextLoaded = false

    private val sessionContextLock = Any()
    private val pendingSessionContext = AtomicReference<PersistedSessionContext?>(null)
    private val sessionContextWriteScheduled = AtomicBoolean(false)

    /**
     * Loads the previous run's persisted session context exactly once. Called on
     * [ioDispatcher] from init, and synchronously under [sessionContextLock]
     * before any session-context write or exit-report ingestion that could
     * otherwise overwrite or miss it -- never from the constructor.
     */
    internal fun loadPreviousRunContextIfNeeded() {
        if (previousRunContextLoaded) return
        synchronized(sessionContextLock) {
            if (previousRunContextLoaded) return
            previousRunContext = loadPersistedSessionContext()
            previousRunContextLoaded = true
        }
    }

    @Volatile
    private var currentScreen: String = "—"

    @Volatile internal var authRejectedDuringSession = false

    internal val diskLoaded = AtomicBoolean(false)
    private val previousExitInspected = AtomicBoolean(false)
    private val interactiveActivated = AtomicBoolean(false)
    private val sessionContextPersistEnabled = AtomicBoolean(false)
    private val diskWorkerStarted = AtomicBoolean(false)
    val diskLoadCount = AtomicInteger(0)
    val startupFlushThreadJoinCount = AtomicInteger(0)
    val trimMemoryCallCount = AtomicInteger(0)

    internal val _reports = MutableStateFlow<List<BugReport>>(emptyList())
    val reports: StateFlow<List<BugReport>> = _reports.asStateFlow()

    /** Set when an unacknowledged fatal crash or native/ANR exit from a previous run is pending review. */
    internal val _pendingCrashPrompt = MutableStateFlow<BugReport?>(null)
    val pendingCrashPrompt: StateFlow<BugReport?> = _pendingCrashPrompt.asStateFlow()

    @Volatile
    internal var crashPromptSuppressed = false

    val isCrashPromptSuppressed: Boolean
        get() = crashPromptSuppressed

    fun setCrashPromptSuppressed(suppressed: Boolean) {
        synchronized(storeLock) {
            crashPromptSuppressed = suppressed
            _pendingCrashPrompt.value =
                if (suppressed) {
                    null
                } else {
                    selectPendingCrash(_reports.value, preferredId = prefs.unacknowledgedCrashId)
                }
        }
    }

    internal fun publishPendingCrashPromptLocked(candidate: BugReport?) {
        _pendingCrashPrompt.value = if (crashPromptSuppressed) null else candidate
    }

    internal val _uploadingReports = MutableStateFlow(false)
    val uploadingReports: StateFlow<Boolean> = _uploadingReports.asStateFlow()

    internal val _lastUploadSummary = MutableStateFlow<String?>(null)
    val lastUploadSummary: StateFlow<String?> = _lastUploadSummary.asStateFlow()

    internal val _lastDownloadsExport = MutableStateFlow<String?>(null)
    val lastDownloadsExport: StateFlow<String?> = _lastDownloadsExport.asStateFlow()

    val autoCaptureEnabled = MutableStateFlow(prefs.bugAutoCaptureEnabled)
    val autoUploadEnabled = MutableStateFlow(prefs.bugAutoUploadEnabled)
    val autoSaveToDownloadsEnabled = MutableStateFlow(prefs.bugAutoSaveDownloadsEnabled)
    val uploadEndpoint = MutableStateFlow(sanitizeConfiguredEndpoint(prefs.bugUploadEndpoint))
    val hasConfiguredAppKey: Boolean get() = appKey.isNotBlank()

    private fun sanitizeConfiguredEndpoint(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (isValidEndpoint(trimmed, endpointPolicy)) {
            trimmed
        } else {
            Log.w(TAG, "Ignoring disallowed persisted bug upload endpoint under active endpoint policy")
            ""
        }
    }

    /** Resyncs bug-reporting preference flows immediately after settings import or reset. */
    fun reloadPreferences() {
        autoCaptureEnabled.value = prefs.bugAutoCaptureEnabled
        autoUploadEnabled.value = prefs.bugAutoUploadEnabled
        autoSaveToDownloadsEnabled.value = prefs.bugAutoSaveDownloadsEnabled
        val rawEndpoint = prefs.bugUploadEndpoint
        val sanitizedEndpoint = sanitizeConfiguredEndpoint(rawEndpoint)
        if (rawEndpoint.trim() != sanitizedEndpoint) {
            prefs.bugUploadEndpoint = sanitizedEndpoint
        }
        uploadEndpoint.value = sanitizedEndpoint
    }

    /** Optional binary Downloads exporter hook for Robolectric / JVM tests. */
    @Volatile var binaryDownloadsExporter: ((Context?, String, ByteArray, String) -> BugReportSaveResult)? = null

    /**
     * Test-only override allowing [uploadSingleReport] to exercise OkHttp [endpointPolicy] checks
     * against synthetic non-loopback hostnames in JVM unit tests without a real Android [context].
     */
    @Volatile var bypassTestEnvironmentUploadGuard: Boolean = false

    /** Live context & connectivity providers attached once [ViewerHost] finishes initializing. */
    @Volatile var contextProvider: (() -> SessionContextSnapshot)? = null
        set(value) {
            field = value
            if (value != null) scheduleSessionContextPersist()
        }

    @Volatile var networkOnlineProvider: () -> Boolean = { true }

    data class SessionContextSnapshot(
        val gridName: String = "—",
        val avatarName: String = "—",
        val regionName: String = "—",
        val connectionState: String = "—",
        val currentScreen: String = "—",
        val layoutPack: String = "—",
        val palette: String = "—",
        val telemetryLines: List<String> = emptyList(),
        val pipelineTelemetry: RenderPipelineTelemetry? = null,
        val frameTelemetry: FramePerformanceTelemetry? = null,
        val uiFrameTelemetry: UiFramePerformanceTelemetry? = null,
        val textureDecodeTelemetry: TextureDecodeTelemetry? = null,
        val streamerStats: TextureStreamerTelemetry? = null,
        val avatarComplexity: AvatarComplexitySummary? = null,
        val thermalGovernor: ThermalGovernorTelemetry? = null,
        val simTelemetry: SimTelemetry? = null,
        val assetTelemetry: AssetPipelineTelemetry? = null,
        val networkTelemetry: NetworkTelemetry? = null,
        val gpuTextureEvictions: Long = 0L,
        val gpuTextureEvictedBytes: Long = 0L,
    )

    data class UploadBatchResult(
        val attempted: Int,
        val sent: Int,
        val failed: Int,
    )

    data class SingleUploadResult(
        val uploaded: Boolean,
        val message: String,
    )

    internal sealed class UploadOutcome {
        data object Sent : UploadOutcome()

        data object AuthRejected : UploadOutcome()

        data object DroppedTooLarge : UploadOutcome()

        data object SecretRejected : UploadOutcome()

        data class TransientFailure(
            val error: String,
        ) : UploadOutcome()
    }

    val coroutineExceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            Log.e(TAG, "Uncaught coroutine exception", throwable)
            captureException(
                throwable = throwable,
                severity = BugReportSeverity.NON_FATAL_ERROR,
                title = "Coroutine failure: ${throwable::class.simpleName}",
            )
        }

    init {
        if (installDefaultHandler) {
            installUncaughtHandler()
        }
        MobileMaterialCompiler.onCompileFailure = { name, err ->
            captureException(
                throwable = err,
                severity = BugReportSeverity.RENDERER_ERROR,
                title = "Mobile .filamat compile failed: $name",
            )
        }
        recordBreadcrumb(
            "lifecycle",
            "AutoBugReporter initialized (v${appVersion.versionName})",
        )
        if (!deferStartupActivation) {
            activateInteractiveSession()
        }
    }

    private fun ensureDiskWorkerStarted() {
        if (!diskWorkerStarted.compareAndSet(false, true)) return
        val _ = scope.launch {
            for (task in diskQueue) {
                try {
                    task()
                } catch (t: Throwable) {
                    Log.e(TAG, "Serialized bug report disk operation failed", t)
                }
            }
        }
    }

    /**
     * Idempotently activates the interactive startup sequence on [ioDispatcher]:
     * hydrates persisted reports, loads previous session context, inspects historical
     * process exit reasons, triggers launch auto-upload when enabled, and auto-saves
     * any pending crash to Downloads if configured.
     */
    fun activateInteractiveSession() {
        if (!interactiveActivated.compareAndSet(false, true)) return
        enqueueDiskWork {
            // Startup disk work (report load, previous-context load, exit
            // inspection) runs here on ioDispatcher before any queued session-context
            // writes so the current run's breadcrumbs cannot overwrite
            // .session_context before exit ingestion reads it.
            ensureLoadedFromDisk()
            loadPreviousRunContextIfNeeded()
            inspectPreviousProcessExitReasons()
            // Launch flush first so any crash queue persisted by a previous run uploads in the background.
            if (shouldAutoUpload()) {
                uploadPendingReportsAsync("launch")
            }
            if (autoSaveToDownloadsEnabled.value) {
                _pendingCrashPrompt.value?.let { pendingCrash ->
                    autoSaveReportToDownloadsAsync(pendingCrash)
                }
            }
        }
        sessionContextPersistEnabled.set(true)
        scheduleSessionContextPersist()
    }

    /**
     * Triggers lazy background hydration of persisted reports from disk if they have not
     * yet been loaded or were released by [trimMemory]. Fast no-op when already hydrated.
     */
    fun ensureReportsHydratedAsync() {
        if (diskLoaded.get()) return
        enqueueDiskWork {
            ensureLoadedFromDisk()
        }
    }

    /**
     * Releases evictable in-memory diagnostic payloads and idle upload sockets under memory pressure.
     *
     * - Evicts idle sockets from [uploadHttpClient] only when already initialized (never forcing lazy init).
     * - Clears cached [previousRunContext] once exit-reason ingestion has completed (or on API < 30).
     * - On [MemoryTrimTier.NORMAL] and [MemoryTrimTier.AGGRESSIVE], releases hydrated [_reports]
     *   from RAM and resets [diskLoaded] so reports reload cleanly from disk on next access.
     * - Preserves [_pendingCrashPrompt] and all persisted files on disk.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val _ = trimMemoryCallCount.incrementAndGet()
        if (uploadHttpClientDelegate.isInitialized()) {
            evictConnectionPoolOffMainThread(uploadHttpClientDelegate.value.connectionPool)
        }
        synchronized(sessionContextLock) {
            if (previousExitInspected.get() || (context != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.R)) {
                previousRunContext = null
            }
        }
        if (tier == MemoryTrimTier.NORMAL || tier == MemoryTrimTier.AGGRESSIVE) {
            synchronized(diskLoadLock) {
                synchronized(storeLock) {
                    _reports.value = emptyList()
                    diskLoaded.set(false)
                }
            }
        }
    }

    internal fun enqueueDiskWork(block: suspend () -> Unit) {
        ensureDiskWorkerStarted()
        val _ = diskQueue.trySend(block)
    }

    internal suspend fun <T> runSerializedDiskWork(block: () -> T): T {
        ensureDiskWorkerStarted()
        val result = CompletableDeferred<T>()
        diskQueue.send {
            try {
                val _ = result.complete(block())
            } catch (t: Throwable) {
                val _ = result.completeExceptionally(t)
            }
        }
        return result.await()
    }

    suspend fun awaitPendingDiskWork() {
        runSerializedDiskWork {}
    }

    fun setAutoCaptureEnabled(enabled: Boolean) {
        prefs.bugAutoCaptureEnabled = enabled
        autoCaptureEnabled.value = enabled
        recordBreadcrumb("settings", "Automatic bug capture ${if (enabled) "enabled" else "disabled"}")
    }

    fun setAutoUploadEnabled(enabled: Boolean) {
        prefs.bugAutoUploadEnabled = enabled
        autoUploadEnabled.value = enabled
        authRejectedDuringSession = false
        recordBreadcrumb("settings", "Automatic bug upload ${if (enabled) "enabled" else "disabled"}")
        if (enabled && shouldAutoUpload()) {
            uploadPendingReportsAsync("settings")
        }
    }

    fun setAutoSaveToDownloadsEnabled(enabled: Boolean) {
        prefs.bugAutoSaveDownloadsEnabled = enabled
        autoSaveToDownloadsEnabled.value = enabled
        recordBreadcrumb("settings", "Auto-save bug reports to Downloads ${if (enabled) "enabled" else "disabled"}")
    }

    fun setUploadEndpoint(url: String) {
        val trimmed = url.trim()
        if (trimmed.isNotEmpty() && !isValidEndpoint(trimmed, endpointPolicy)) {
            Log.w(TAG, "Rejected disallowed bug report upload endpoint under active endpoint policy")
            return
        }
        prefs.bugUploadEndpoint = trimmed
        uploadEndpoint.value = trimmed
        authRejectedDuringSession = false
        if (shouldAutoUpload()) {
            uploadPendingReportsAsync("endpoint_updated")
        }
    }

    /** Trigger a background flush after login completes (`ConnectionState.CONNECTED`). */
    fun onLoginCompleted() {
        if (autoUploadEnabled.value) {
            uploadPendingReportsAsync("login")
        }
    }

    /** Trigger a background flush when device internet connectivity returns. */
    fun onConnectivityRestored() {
        if (autoUploadEnabled.value) {
            uploadPendingReportsAsync("connectivity")
        }
    }

    fun recordBreadcrumb(
        category: String,
        message: String,
    ) {
        val sanitized = BugReportSanitizer.sanitize(message).take(240)
        synchronized(breadcrumbLock) {
            // Suppress consecutive duplicates: a repeating state emission (e.g.
            // "Entered region X" on every ~1 s position sync, issue #50) must
            // not flood the ring and evict the diagnostics that explain a crash.
            val last = breadcrumbs.lastOrNull()
            if (last != null && last.category == category && last.message == sanitized) return
            if (breadcrumbs.size >= MAX_BREADCRUMBS) breadcrumbs.removeFirst()
            breadcrumbs.addLast(BugBreadcrumb(System.currentTimeMillis(), category, sanitized))
            _breadcrumbRevision.value += 1L
        }
        scheduleSessionContextPersist()
    }

    /** Record the visible screen/tab; persisted so exit-info reports name where the user was. */
    fun noteCurrentScreen(screen: String) {
        val clean = BugReportSanitizer.sanitize(screen).take(60)
        if (clean.isBlank() || clean == currentScreen) return
        currentScreen = clean
        recordBreadcrumb("nav", "Screen: $clean")
    }

    private fun loadPersistedSessionContext(): PersistedSessionContext? = runCatching {
        if (!sessionContextFile.isFile) return null
        BugReportFormatter.persistedContextFromJson(sessionContextFile.readText())
    }.getOrNull()

    private fun captureSessionContextSnapshot(): PersistedSessionContext {
        val snap = runCatching { contextProvider?.invoke() }.getOrNull()
        return PersistedSessionContext(
            savedAtMs = System.currentTimeMillis(),
            currentScreen = snap?.currentScreen?.takeIf { it.isNotBlank() && it != "—" } ?: currentScreen,
            gridName = snap?.gridName ?: "—",
            avatarName = snap?.avatarName ?: "—",
            regionName = snap?.regionName ?: "—",
            connectionState = snap?.connectionState ?: "—",
            layoutPack = snap?.layoutPack ?: "—",
            palette = snap?.palette ?: "—",
            breadcrumbs = synchronized(breadcrumbLock) { breadcrumbs.toList() },
            telemetryLines = snap?.telemetryLines?.takeLast(20) ?: emptyList(),
        )
    }

    /**
     * Captures an immutable session context snapshot on the caller thread, stores it with
     * latest-wins coalescing in [pendingSessionContext], and schedules a single serialized
     * writer task on [diskQueue] so UI navigation never blocks on disk I/O or races on
     * `.session_context.tmp`.
     */
    private fun scheduleSessionContextPersist() {
        if (!sessionContextPersistEnabled.get()) return
        pendingSessionContext.set(captureSessionContextSnapshot())
        if (sessionContextWriteScheduled.compareAndSet(false, true)) {
            enqueueDiskWork {
                drainPendingSessionContext(forceSync = false)
            }
        }
    }

    private fun drainPendingSessionContext(forceSync: Boolean) {
        sessionContextWriteScheduled.set(false)
        val snapshot = pendingSessionContext.getAndSet(null) ?: return
        writeSessionContextFile(snapshot, forceSync = forceSync)
    }

    /**
     * Synchronously flushes the latest session context with `fd.sync()` for fatal/crash
     * paths where the process may terminate immediately after returning.
     */
    internal fun persistSessionContextSync() {
        val _ = pendingSessionContext.getAndSet(null)
        writeSessionContextFile(captureSessionContextSnapshot(), forceSync = true)
    }

    /**
     * Persists [context] atomically (tmp + rename), redacted before write. Routine navigation
     * writes skip `fd.sync()` to avoid stalling eMMC/UFS storage on every tab switch, while
     * crash/fatal flush paths pass `forceSync = true`.
     */
    private fun writeSessionContextFile(
        context: PersistedSessionContext,
        forceSync: Boolean,
    ) {
        synchronized(sessionContextLock) {
            // Load-before-overwrite, serialized with the startup init load.
            loadPreviousRunContextIfNeeded()
            val _ = runCatching {
                val _ = reportsDir.mkdirs()
                val bytes = BugReportFormatter.persistedContextToJson(context).toByteArray(Charsets.UTF_8)
                val tmp = File(reportsDir, "$SESSION_CONTEXT_NAME.tmp")
                writeBytesDurably(tmp, bytes, forceSync = forceSync)
                if (!tmp.renameTo(sessionContextFile)) {
                    writeBytesDurably(sessionContextFile, bytes, forceSync = forceSync)
                    val _ = tmp.delete()
                }
            }
        }
    }

    fun recentBreadcrumbs(limit: Int = 30): List<BugBreadcrumb> = synchronized(breadcrumbLock) {
        breadcrumbs.toList().takeLast(limit.coerceIn(1, MAX_BREADCRUMBS))
    }

    fun captureException(
        throwable: Throwable,
        severity: BugReportSeverity = BugReportSeverity.NON_FATAL_ERROR,
        title: String? = null,
        threadName: String = Thread.currentThread().name,
        syncToDisk: Boolean = false,
    ): BugReport? {
        if (!autoCaptureEnabled.value && severity != BugReportSeverity.USER_FEEDBACK) return null
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val rawStack = sw.toString()
        val rawMsg = throwable.message ?: throwable.toString()
        val resolvedTitle = title ?: "${throwable::class.simpleName ?: "Exception"}: ${rawMsg.take(80)}"
        val report =
            buildReport(
                severity = severity,
                title = resolvedTitle,
                exceptionClass = throwable::class.java.name,
                message = rawMsg,
                stackTrace = rawStack,
                threadName = threadName,
            )
        return persistAndPublish(report, syncToDisk = syncToDisk)
    }

    fun captureEvent(
        severity: BugReportSeverity,
        title: String,
        message: String,
        details: String = "",
        userNotes: String = "",
        sceneReportMarkdown: String = "",
        sceneReportJson: String = "",
        sceneObjectCount: Int = 0,
        sceneDrawnCount: Int = 0,
        snapshotJpegBytes: ByteArray? = null,
        snapshotWidthPx: Int = 0,
        snapshotHeightPx: Int = 0,
        snapshotMimeType: String? = null,
        snapshotThumbnailDataUri: String? = null,
    ): BugReport? {
        if (!autoCaptureEnabled.value && severity != BugReportSeverity.USER_FEEDBACK) return null
        val reportId =
            java.util.UUID
                .randomUUID()
                .toString()
        val storedSnapName =
            if (snapshotJpegBytes != null && snapshotJpegBytes.isNotEmpty()) {
                writeSnapshotAttachmentFile(reportId, snapshotJpegBytes)
            } else {
                null
            }
        val report =
            buildReport(
                id = reportId,
                severity = severity,
                title = title,
                exceptionClass = null,
                message = message,
                stackTrace = details,
                threadName = Thread.currentThread().name,
                userNotes = userNotes,
                sceneReportMarkdown = sceneReportMarkdown,
                sceneReportJson = sceneReportJson,
                sceneObjectCount = sceneObjectCount,
                sceneDrawnCount = sceneDrawnCount,
                snapshotFileName = storedSnapName,
                snapshotWidthPx =
                if (storedSnapName != null || !snapshotThumbnailDataUri.isNullOrBlank()) snapshotWidthPx else 0,
                snapshotHeightPx =
                if (storedSnapName != null || !snapshotThumbnailDataUri.isNullOrBlank()) snapshotHeightPx else 0,
                snapshotMimeType =
                if (storedSnapName != null || !snapshotThumbnailDataUri.isNullOrBlank()) {
                    snapshotMimeType ?: "image/jpeg"
                } else {
                    null
                },
                snapshotThumbnailDataUri = snapshotThumbnailDataUri,
            )
        return persistAndPublish(report, syncToDisk = false)
    }

    /**
     * Captures a single canonical [BugReport] for a 3D Mesh Integrity Scan [summary].
     *
     * All mesh-scan submission paths share this title/message/details format so repeated
     * actions on the same scan deduplicate to one report and one fingerprint.
     */
    fun captureMeshIntegrityScanReport(summary: SceneMeshScanSummary): BugReport? {
        if (summary.flaggedCount <= 0) return null
        return captureEvent(
            severity = BugReportSeverity.RENDERER_ERROR,
            title = "3D Mesh Integrity Scan: ${summary.flaggedCount} flagged (normals=${summary.reversedNormalsCount}, uvs=${summary.invertedUvsCount}, scale=${summary.negativeScalingCount})",
            message = "Automated 3D asset metadata audit found ${summary.flaggedCount} flagged asset(s) out of ${summary.totalAssetsScanned} scanned.",
            details = MeshAssetDiagnostics.formatMarkdownReport(summary),
        )
    }

    /** Returns the verified local snapshot image file stored alongside a [BugReport], or null. */
    fun snapshotFileFor(report: BugReport): File? {
        val rawName = BugReportSanitizer.sanitizeReport(report).snapshotFileName ?: return null
        val candidate = File(reportsDir, rawName)
        return candidate.takeIf { it.parentFile?.absolutePath == reportsDir.absolutePath && it.exists() && it.isFile }
    }

    /** Reads the full-resolution companion snapshot JPEG bytes for [report], if present on disk. */
    fun readSnapshotBytes(report: BugReport): ByteArray? = runCatching { snapshotFileFor(report)?.readBytes() }.getOrNull()

    private fun writeSnapshotAttachmentFile(
        reportId: String,
        bytes: ByteArray,
    ): String? = try {
        reportsDir.mkdirs()
        val fileName = "$reportId.snapshot.jpg"
        val target = File(reportsDir, fileName)
        writeBytesDurably(target, bytes, forceSync = false)
        fileName
    } catch (t: Throwable) {
        Log.e(TAG, "Failed writing snapshot attachment for $reportId", t)
        null
    }

    internal fun deleteReportFilesLocked(report: BugReport) {
        File(reportsDir, "${report.id}.json").delete()
        File(reportsDir, "${report.id}.snapshot.jpg").delete()
        report.snapshotFileName?.let { safeName ->
            val snapFile = File(reportsDir, safeName)
            if (snapFile.parentFile?.absolutePath == reportsDir.absolutePath) {
                snapFile.delete()
            }
        }
    }

    fun updateUserNotes(
        reportId: String,
        notes: String,
    ) {
        ensureLoadedFromDisk()
        val sanitized = BugReportSanitizer.sanitize(notes).take(2000)
        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val updated =
                _reports.value.map { r ->
                    if (r.id == reportId) {
                        r.copy(userNotes = sanitized).also { toPersist += it }
                    } else {
                        r
                    }
                }
            _reports.value = updated
            if (_pendingCrashPrompt.value?.id == reportId) {
                publishPendingCrashPromptLocked(updated.firstOrNull { it.id == reportId })
            }
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
    }

    fun markReviewed(
        reportId: String,
        dismiss: Boolean = false,
    ) {
        ensureLoadedFromDisk()
        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val updated =
                _reports.value.map { r ->
                    if (r.id == reportId) {
                        val nextStatus =
                            if (dismiss &&
                                r.status == BugReportStatus.PENDING
                            ) {
                                BugReportStatus.DISMISSED
                            } else {
                                r.status
                            }
                        r.copy(reviewed = true, status = nextStatus).also { toPersist += it }
                    } else {
                        r
                    }
                }
            _reports.value = updated
            val nextPending = selectPendingCrash(updated, preferredId = null)
            publishPendingCrashPromptLocked(nextPending)
            prefs.setUnacknowledgedCrashId(nextPending?.id)
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
    }

    /**
     * Dismisses the post-crash popup on LoginScreen and marks unacknowledged crash prompts as
     * reviewed/dismissed so the dialog does not reappear on subsequent launches. Disk writes are
     * serialized on [ioDispatcher] so UI clicks never block the main thread.
     */
    fun dismissCrashPrompt(reportId: String? = _pendingCrashPrompt.value?.id) {
        ensureLoadedFromDisk()
        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val updated =
                _reports.value.map { r ->
                    if (r.id == reportId || isUnacknowledgedCrash(r)) {
                        val nextStatus =
                            if (r.status ==
                                BugReportStatus.PENDING
                            ) {
                                BugReportStatus.DISMISSED
                            } else {
                                r.status
                            }
                        r.copy(reviewed = true, status = nextStatus).also { toPersist += it }
                    } else {
                        r
                    }
                }
            _reports.value = updated
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashId(null)
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
    }

    /** Re-opens the crash report popup dialog on the login screen for [reportId] (or the most recent crash). */
    fun reopenCrashPrompt(reportId: String? = null) {
        ensureLoadedFromDisk()
        val reopened: BugReport =
            synchronized(storeLock) {
                val target =
                    if (reportId != null) {
                        _reports.value.firstOrNull { it.id == reportId }
                    } else {
                        _reports.value.firstOrNull { isCrashSeverity(it.severity) }
                    } ?: return
                val reopenedStatus =
                    if (target.status == BugReportStatus.DISMISSED) {
                        BugReportStatus.PENDING
                    } else {
                        target.status
                    }
                val next = target.copy(reviewed = false, status = reopenedStatus)
                _reports.value = _reports.value.map { if (it.id == next.id) next else it }
                publishPendingCrashPromptLocked(next)
                prefs.setUnacknowledgedCrashId(next.id)
                next
            }
        enqueueDiskWork {
            writeReportFile(reopened, forceSync = false)
        }
    }

    /**
     * Builds a sanitized, URL-encoded GitHub new-issue URL for `Kaleaon/Linkpoint-Android`,
     * copies the full sanitized Markdown report to the clipboard, opens the browser/GitHub app,
     * and marks the crash acknowledged so the popup will not repeat. Disk persistence is offloaded
     * to [ioDispatcher] while clipboard and browser intents remain on the caller's thread.
     */
    fun sendBugReportToGitHub(
        ctx: Context?,
        report: BugReport,
        additionalNotes: String = "",
        maxEncodedUrlLength: Int = GitHubBugReportBuilder.DEFAULT_MAX_ENCODED_URL_LENGTH,
    ): GitHubIssuePayload {
        if (additionalNotes.isNotBlank()) {
            updateUserNotes(report.id, additionalNotes)
        }
        val latest =
            synchronized(storeLock) {
                _reports.value.firstOrNull { it.id == report.id } ?: report
            }
        val payload =
            GitHubBugReportBuilder.build(
                report = latest,
                additionalNotes = additionalNotes,
                maxEncodedUrlLength = maxEncodedUrlLength,
            )
        if (ctx != null) {
            copyTextToClipboard(ctx, "Linkpoint Bug Report", payload.fullMarkdown)
        }
        val launched =
            urlLauncher?.invoke(ctx, payload.issueUrl)
                ?: (ctx != null && launchBrowserUrl(ctx, payload.issueUrl))
        val shareLaunched =
            if (!launched && urlLauncher == null && ctx != null) {
                runCatching { shareReport(ctx, latest) }.getOrDefault(false)
            } else {
                false
            }
        val delivered = launched || shareLaunched

        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val exists = _reports.value.any { it.id == latest.id }
            val updated =
                if (!delivered) {
                    _reports.value
                } else if (exists) {
                    _reports.value.map { r ->
                        if (r.id == latest.id) {
                            r
                                .copy(status = BugReportStatus.SENT, reviewed = true, lastUploadError = null)
                                .also { toPersist += it }
                        } else if (isUnacknowledgedCrash(r)) {
                            r.copy(reviewed = true).also { toPersist += it }
                        } else {
                            r
                        }
                    }
                } else {
                    val saved =
                        latest
                            .copy(status = BugReportStatus.SENT, reviewed = true, lastUploadError = null)
                            .also { toPersist += it }
                    listOf(saved) + _reports.value
                }
            _reports.value = updated
            if (delivered) {
                _pendingCrashPrompt.value = null
                prefs.setUnacknowledgedCrashId(null)
            }
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
        return payload
    }

    internal fun buildOrCaptureUserFeedbackReport(
        summary: String,
        cleanNotes: String,
        sceneReportMarkdown: String,
        sceneReportJson: String,
        sceneObjectCount: Int,
        sceneDrawnCount: Int,
        snapshotJpegBytes: ByteArray?,
        snapshotWidthPx: Int,
        snapshotHeightPx: Int,
        snapshotMimeType: String?,
        snapshotThumbnailDataUri: String?,
    ): BugReport {
        val cleanSummary = summary.trim().ifBlank { "Bug report from Linkpoint v${appVersion.versionName}" }
        val message = cleanNotes.ifBlank { cleanSummary }
        return captureEvent(
            severity = BugReportSeverity.USER_FEEDBACK,
            title = cleanSummary,
            message = message,
            userNotes = cleanNotes,
            sceneReportMarkdown = sceneReportMarkdown,
            sceneReportJson = sceneReportJson,
            sceneObjectCount = sceneObjectCount,
            sceneDrawnCount = sceneDrawnCount,
            snapshotJpegBytes = snapshotJpegBytes,
            snapshotWidthPx = snapshotWidthPx,
            snapshotHeightPx = snapshotHeightPx,
            snapshotMimeType = snapshotMimeType,
            snapshotThumbnailDataUri = snapshotThumbnailDataUri,
        ) ?: buildReport(
            severity = BugReportSeverity.USER_FEEDBACK,
            title = cleanSummary,
            exceptionClass = null,
            message = message,
            stackTrace = "",
            threadName = Thread.currentThread().name,
            userNotes = cleanNotes,
            sceneReportMarkdown = sceneReportMarkdown,
            sceneReportJson = sceneReportJson,
            sceneObjectCount = sceneObjectCount,
            sceneDrawnCount = sceneDrawnCount,
            snapshotWidthPx = snapshotWidthPx,
            snapshotHeightPx = snapshotHeightPx,
            snapshotMimeType = snapshotMimeType,
            snapshotThumbnailDataUri = snapshotThumbnailDataUri,
        )
    }

    /**
     * Convenience helper for manual "Send bug report" submission: creates a sanitized user report
     * with live session/device diagnostics and opens it as a pre-filled GitHub issue.
     */
    fun createAndSendManualBugReportToGitHub(
        ctx: Context?,
        summary: String,
        notes: String,
        maxEncodedUrlLength: Int = GitHubBugReportBuilder.DEFAULT_MAX_ENCODED_URL_LENGTH,
        sceneReportMarkdown: String = "",
        sceneReportJson: String = "",
        sceneObjectCount: Int = 0,
        sceneDrawnCount: Int = 0,
        snapshotJpegBytes: ByteArray? = null,
        snapshotWidthPx: Int = 0,
        snapshotHeightPx: Int = 0,
        snapshotMimeType: String? = null,
        snapshotThumbnailDataUri: String? = null,
    ): GitHubIssuePayload {
        val cleanNotes = notes.trim()
        val created =
            buildOrCaptureUserFeedbackReport(
                summary = summary,
                cleanNotes = cleanNotes,
                sceneReportMarkdown = sceneReportMarkdown,
                sceneReportJson = sceneReportJson,
                sceneObjectCount = sceneObjectCount,
                sceneDrawnCount = sceneDrawnCount,
                snapshotJpegBytes = snapshotJpegBytes,
                snapshotWidthPx = snapshotWidthPx,
                snapshotHeightPx = snapshotHeightPx,
                snapshotMimeType = snapshotMimeType,
                snapshotThumbnailDataUri = snapshotThumbnailDataUri,
            )
        return sendBugReportToGitHub(
            ctx = ctx,
            report = created,
            additionalNotes = cleanNotes,
            maxEncodedUrlLength = maxEncodedUrlLength,
        )
    }

    fun deleteReport(reportId: String) {
        val removed =
            synchronized(storeLock) {
                val target = _reports.value.firstOrNull { it.id == reportId }
                val remaining = _reports.value.filterNot { it.id == reportId }
                _reports.value = remaining
                val nextPending = selectPendingCrash(remaining, preferredId = prefs.unacknowledgedCrashId)
                publishPendingCrashPromptLocked(nextPending)
                prefs.setUnacknowledgedCrashId(nextPending?.id)
                target
            }
        enqueueDiskWork {
            if (removed != null) {
                deleteReportFilesLocked(removed)
            } else {
                val _ = File(reportsDir, "$reportId.json").delete()
                val _ = File(reportsDir, "$reportId.snapshot.jpg").delete()
            }
        }
    }

    /** Immutable pre-clear snapshot metadata for Undo (backing files are staged on disk). */
    data class ReportsSnapshot(
        val reports: List<BugReport>,
        val pendingCrashId: String?,
        val stagingToken: String? = null,
    )

    /** Lightweight handle to a clear-all undo batch staged on disk under [UNDO_STAGING_DIR_NAME]. */
    data class ClearAllUndoHandle(
        val token: String,
        val clearedCount: Int,
        val pendingCrashId: String?,
        val stagingSucceeded: Boolean = true,
    )

    internal fun isProtectedReportsDirEntry(file: File): Boolean {
        val name = file.name
        return name == SESSION_CONTEXT_NAME ||
            name == "$SESSION_CONTEXT_NAME.tmp" ||
            name == UNDO_STAGING_DIR_NAME
    }

    private fun undoStagingDirFor(token: String): File? {
        if (token.isBlank() || token.contains('/') || token.contains('\\') || token == "." || token == "..") {
            return null
        }
        val candidate = File(undoStagingRootDir, token)
        return if (candidate.parentFile?.absolutePath == undoStagingRootDir.absolutePath) {
            candidate
        } else {
            null
        }
    }

    private fun pruneEmptyUndoStagingRoot() {
        if (undoStagingRootDir.isDirectory && undoStagingRootDir.listFiles()?.isEmpty() == true) {
            val _ = runCatching { undoStagingRootDir.delete() }
        }
    }

    private fun deleteUndoStagingDir(stagingDir: File) {
        if (stagingDir.exists()) {
            val _ = runCatching { stagingDir.deleteRecursively() }
        }
        pruneEmptyUndoStagingRoot()
    }

    private fun deleteClearableReportFiles() {
        reportsDir.listFiles()?.forEach { file ->
            if (file.isFile && !isProtectedReportsDirEntry(file)) {
                val _ = file.delete()
            }
        }
    }

    private fun restoreStagedFilesFromToken(token: String): Boolean {
        val wasActive = synchronized(activeUndoTokensLock) { activeUndoTokens.remove(token) }
        val stagingDir = undoStagingDirFor(token) ?: return false
        // Missing or expired handles cannot erase potentially recoverable data.
        if (!wasActive || !stagingDir.isDirectory) return false
        val restored = UndoStagingFiles.restore(stagingDir, reportsDir)
        pruneEmptyUndoStagingRoot()
        return restored
    }

    fun snapshotReports(): ReportsSnapshot {
        ensureLoadedFromDisk()
        return synchronized(storeLock) {
            val clearableFiles =
                reportsDir
                    .listFiles()
                    ?.filter { it.isFile && !isProtectedReportsDirEntry(it) }
                    ?: error("Unable to enumerate diagnostic files")
            val stagingToken =
                if (clearableFiles.isNotEmpty()) {
                    val token = UUID.randomUUID().toString()
                    val stagingDir = undoStagingDirFor(token)
                    check(stagingDir != null && stagingDir.mkdirs()) { "Unable to stage diagnostic snapshot" }
                    check(UndoStagingFiles.copySnapshot(clearableFiles, stagingDir)) { "Unable to copy diagnostic snapshot" }
                    synchronized(activeUndoTokensLock) {
                        val _ = activeUndoTokens.add(token)
                    }
                    token
                } else {
                    null
                }
            ReportsSnapshot(
                reports = _reports.value.toList(),
                pendingCrashId = prefs.unacknowledgedCrashId,
                stagingToken = stagingToken,
            )
        }
    }

    /** Reads the pre-clear snapshot off the main thread on the serialized [ioDispatcher] queue. */
    suspend fun snapshotReportsAsync(): ReportsSnapshot = runSerializedDiskWork { snapshotReports() }

    private fun applyRestoreInMemory(snapshot: ReportsSnapshot) {
        synchronized(storeLock) {
            val merged =
                (snapshot.reports + _reports.value)
                    .distinctBy { it.id }
                    .sortedByDescending { it.timestampMs }
            _reports.value = merged
            val nextPending = selectPendingCrash(merged, preferredId = snapshot.pendingCrashId)
            publishPendingCrashPromptLocked(nextPending)
            prefs.setUnacknowledgedCrashId(nextPending?.id)
        }
    }

    private fun restoreSnapshotFiles(snapshot: ReportsSnapshot): Boolean {
        val token = snapshot.stagingToken ?: return true
        return synchronized(storeLock) { restoreStagedFilesFromToken(token) }
    }

    fun restoreReports(snapshot: ReportsSnapshot) {
        applyRestoreInMemory(snapshot)
        enqueueDiskWork {
            if (!restoreSnapshotFiles(snapshot)) {
                Log.w(TAG, "Diagnostic snapshot restoration incomplete; staged files retained")
            }
        }
    }

    /** Restores a pre-clear snapshot on the serialized [ioDispatcher] queue. */
    suspend fun restoreReportsAsync(snapshot: ReportsSnapshot) {
        runSerializedDiskWork {
            check(restoreSnapshotFiles(snapshot)) { "Diagnostic snapshot restoration incomplete; staged files retained" }
            applyRestoreInMemory(snapshot)
        }
    }

    /**
     * Clears all captured reports while staging their backing files on disk under
     * [UNDO_STAGING_DIR_NAME] using non-replacing moves so Undo holds zero report bytes on the JVM heap.
     */
    suspend fun clearAllForUndoAsync(): ClearAllUndoHandle = runSerializedDiskWork {
        ensureLoadedFromDisk()
        val token = UUID.randomUUID().toString()
        synchronized(storeLock) {
            val pending = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId
            val clearableFiles = reportsDir.listFiles()
                ?.filter { it.isFile && !isProtectedReportsDirEntry(it) }
                ?: return@synchronized ClearAllUndoHandle(token, 0, pending, stagingSucceeded = false)
            val stagingDir = undoStagingDirFor(token)
            if (stagingDir == null || !stagingDir.mkdirs() || !UndoStagingFiles.stage(clearableFiles, stagingDir)) {
                pruneEmptyUndoStagingRoot()
                return@synchronized ClearAllUndoHandle(token, 0, pending, stagingSucceeded = false)
            }
            synchronized(activeUndoTokensLock) {
                val _ = activeUndoTokens.add(token)
            }
            val count = _reports.value.size
            _reports.value = emptyList()
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashId(null)
            ClearAllUndoHandle(token, count, pending)
        }
    }

    /**
     * Restores a clear-all undo batch previously staged by [clearAllForUndoAsync].
     * Missing staging directories and incomplete restores are reported as failures; newer files
     * are never overwritten, and any remaining staged bytes are retained.
     */
    suspend fun restoreClearedReportsAsync(handle: ClearAllUndoHandle): Boolean = runSerializedDiskWork {
        synchronized(storeLock) {
            if (!handle.stagingSucceeded) return@synchronized false
            val restored = restoreStagedFilesFromToken(handle.token)
            val loaded =
                reportsDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                    ?.mapNotNull { f -> runCatching { BugReportFormatter.fromJson(f.readText()) }.getOrNull() }
                    ?.sortedByDescending { it.timestampMs }
                    .orEmpty()
            val merged =
                (_reports.value + loaded)
                    .distinctBy { it.id }
                    .sortedByDescending { it.timestampMs }
            _reports.value = merged
            val nextPending =
                selectPendingCrash(
                    merged,
                    preferredId = _pendingCrashPrompt.value?.id ?: handle.pendingCrashId,
                )
            publishPendingCrashPromptLocked(nextPending)
            prefs.setUnacknowledgedCrashId(nextPending?.id)
            diskLoaded.set(true)
            restored
        }
    }

    /** Permanently discards an un-restored clear-all staging directory off the caller thread. */
    fun discardUndoClear(handle: ClearAllUndoHandle) {
        val stagingDir = undoStagingDirFor(handle.token) ?: return
        enqueueDiskWork {
            val wasActive = synchronized(activeUndoTokensLock) { activeUndoTokens.remove(handle.token) }
            if (wasActive) deleteUndoStagingDir(stagingDir)
        }
    }

    private fun clearReportsInMemory() {
        synchronized(storeLock) {
            _reports.value = emptyList()
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashId(null)
        }
    }

    fun clearAll() {
        clearReportsInMemory()
        enqueueDiskWork {
            deleteClearableReportFiles()
        }
    }

    /** Clears all reports on the serialized [ioDispatcher] queue. */
    suspend fun clearAllAsync() {
        runSerializedDiskWork {
            clearReportsInMemory()
            deleteClearableReportFiles()
        }
    }

    fun isRemoteUploadBlocked(endpoint: String): Boolean = isRemoteUploadBlockedImpl(endpoint)

    fun uploadPendingReportsAsync(reason: String = "manual") = uploadPendingReportsAsyncImpl(reason)

    fun markPreUiCrash() = markPreUiCrashImpl()

    fun flushPendingReportsBlocking(timeoutMs: Long = STARTUP_FLUSH_TIMEOUT_MS) = flushPendingReportsBlockingImpl(timeoutMs)

    suspend fun uploadPendingReportsNow(): UploadBatchResult = uploadPendingReportsNowImpl()

    suspend fun uploadReportByIdNow(reportId: String): SingleUploadResult = uploadReportByIdNowImpl(reportId)

    fun uploadReportNow(reportId: String) = uploadReportNowImpl(reportId)

    fun saveReportToDownloads(
        ctx: Context?,
        report: BugReport,
        additionalNotes: String = "",
        markAsReviewed: Boolean = true,
    ): BugReportSaveResult = saveReportToDownloadsImpl(ctx, report, additionalNotes, markAsReviewed)

    fun saveAllReportsToDownloads(ctx: Context?): BugReportSaveResult = saveAllReportsToDownloadsImpl(ctx)

    fun exportSessionLogToDownloads(
        ctx: Context?,
        extraDiagnosticsLines: List<String> = emptyList(),
    ): BugReportSaveResult = exportSessionLogToDownloadsImpl(ctx, extraDiagnosticsLines)

    fun createAndSaveManualReportToDownloads(
        ctx: Context?,
        summary: String,
        notes: String,
        sceneReportMarkdown: String = "",
        sceneReportJson: String = "",
        sceneObjectCount: Int = 0,
        sceneDrawnCount: Int = 0,
        snapshotJpegBytes: ByteArray? = null,
        snapshotWidthPx: Int = 0,
        snapshotHeightPx: Int = 0,
        snapshotMimeType: String? = null,
        snapshotThumbnailDataUri: String? = null,
    ): Pair<BugReport, BugReportSaveResult> = createAndSaveManualReportToDownloadsImpl(
        ctx = ctx,
        summary = summary,
        notes = notes,
        sceneReportMarkdown = sceneReportMarkdown,
        sceneReportJson = sceneReportJson,
        sceneObjectCount = sceneObjectCount,
        sceneDrawnCount = sceneDrawnCount,
        snapshotJpegBytes = snapshotJpegBytes,
        snapshotWidthPx = snapshotWidthPx,
        snapshotHeightPx = snapshotHeightPx,
        snapshotMimeType = snapshotMimeType,
        snapshotThumbnailDataUri = snapshotThumbnailDataUri,
    )

    fun shareReport(
        ctx: Context,
        report: BugReport,
    ) = shareReportImpl(ctx, report)

    fun copyReportToClipboard(
        ctx: Context,
        report: BugReport,
    ) = copyReportToClipboardImpl(ctx, report)

    fun copyDiagnosticMarkdownToClipboard(
        ctx: Context,
        label: String,
        markdown: String,
    ) = copyDiagnosticMarkdownToClipboardImpl(ctx, label, markdown)

    fun createUncaughtExceptionHandler(
        previous: Thread.UncaughtExceptionHandler?,
    ): Thread.UncaughtExceptionHandler = CrashUncaughtHandler(this, previous)

    private fun installUncaughtHandler() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        val unwrappedPrevious = if (current is CrashUncaughtHandler) current.previous else current
        Thread.setDefaultUncaughtExceptionHandler(CrashUncaughtHandler(this, unwrappedPrevious))
    }

    private class CrashUncaughtHandler(
        val reporter: AutoBugReporter,
        val previous: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(
            thread: Thread,
            throwable: Throwable,
        ) {
            try {
                reporter.captureException(
                    throwable = throwable,
                    severity = BugReportSeverity.FATAL_CRASH,
                    title = "Fatal crash on ${thread.name}: ${throwable::class.simpleName ?: "Exception"}",
                    threadName = thread.name,
                    syncToDisk = true,
                )
            } catch (_: Throwable) {
                // Never mask the original crash inside the crash handler.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    data class HistoricalExitRecord(
        val reason: Int,
        val status: Int = 0,
        val timestampMs: Long,
        val processName: String,
        val description: String? = null,
        val traceText: String = "",
        val importance: Int = 0,
        val pssKb: Long = 0L,
        val rssKb: Long = 0L,
        val pid: Int = 0,
        val traceSource: String = "",
    )

    data class ExtractedExitTrace(
        val text: String,
        val source: String,
    )

    /**
     * On Android 11+ (API 30+), inspect OS process exit history so JVM crashes, native C++
     * Filament/WebRTC SIGSEGV crashes, and ANRs from the previous launch are captured automatically.
     */
    internal fun inspectPreviousProcessExitReasons() {
        val ctx = context ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!autoCaptureEnabled.value) return
        // The blocking startup flush and the async init coroutine can both reach
        // here; ingest each launch's exit history exactly once.
        if (!previousExitInspected.compareAndSet(false, true)) return
        try {
            val am = ctx.getSystemService(ActivityManager::class.java) ?: return
            val reasons = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            val records =
                reasons.map { info ->
                    val extractedTrace =
                        runCatching {
                            extractBoundedExitTrace(info.traceInputStream)
                        }.getOrElse {
                            ExtractedExitTrace(text = "", source = "read_error")
                        }
                    HistoricalExitRecord(
                        reason = info.reason,
                        status = info.status,
                        timestampMs = info.timestamp,
                        processName = info.processName.ifBlank { ctx.packageName },
                        description = info.description,
                        traceText = extractedTrace.text,
                        importance = info.importance,
                        pssKb = info.pss,
                        rssKb = info.rss,
                        pid = info.pid,
                        traceSource = extractedTrace.source,
                    )
                }
            ingestHistoricalExitRecords(records)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to inspect historical process exit reasons", t)
        } finally {
            synchronized(sessionContextLock) {
                previousRunContext = null
            }
        }
    }

    @SuppressLint("InlinedApi")
    fun ingestHistoricalExitRecords(records: List<HistoricalExitRecord>) {
        loadPreviousRunContextIfNeeded()
        if (!autoCaptureEnabled.value) return
        val lastSeenTs = prefs.bugLastExitTimestampMs
        var newestTs = lastSeenTs
        for (info in records) {
            if (info.timestampMs <= lastSeenTs) continue
            val interesting =
                info.reason == ApplicationExitInfo.REASON_CRASH ||
                    info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                    info.reason == ApplicationExitInfo.REASON_ANR ||
                    info.reason == ApplicationExitInfo.REASON_LOW_MEMORY
            if (!interesting) continue
            if (info.timestampMs > newestTs) newestTs = info.timestampMs
            // If UncaughtExceptionHandler already persisted a FATAL_CRASH right around this exit, skip duplicate
            val alreadyCapturedJvmCrash =
                info.reason == ApplicationExitInfo.REASON_CRASH &&
                    _reports.value.any {
                        it.severity == BugReportSeverity.FATAL_CRASH &&
                            kotlin.math.abs(it.timestampMs - info.timestampMs) < 15_000L
                    }
            if (alreadyCapturedJvmCrash) continue
            val reasonLabel =
                when (info.reason) {
                    ApplicationExitInfo.REASON_CRASH -> "App Crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native Crash (SIG${info.status})"
                    ApplicationExitInfo.REASON_ANR -> "Application Not Responding (ANR)"
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "Low Memory Kill (LMK)"
                    else -> "Process Exit (${info.reason})"
                }
            val severity =
                if (info.reason == ApplicationExitInfo.REASON_CRASH) {
                    BugReportSeverity.FATAL_CRASH
                } else {
                    BugReportSeverity.NATIVE_OR_ANR
                }
            val exitMessage = formatHistoricalExitMessage(info, reasonLabel)
            val exitStackTrace = formatHistoricalExitStackTrace(info)
            if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE &&
                RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                    stackTrace = exitStackTrace,
                    message = exitMessage,
                )
            ) {
                RenderBackendProbe.recordVulkanAutoFallback(
                    prefs,
                    currentAppVersion = RenderBackendProbe.formatAppVersionToken(
                        versionName = appVersion.versionName,
                        versionCode = appVersion.versionCode,
                    ),
                )
                Log.w(
                    TAG,
                    "Detected Filament Vulkan native crash in previous run; latching Auto mode to Filament OpenGL ES for current build fingerprint",
                )
            }
            val report =
                buildReport(
                    severity = severity,
                    title = "$reasonLabel in ${info.processName}",
                    exceptionClass = reasonLabel,
                    message = exitMessage,
                    stackTrace = exitStackTrace,
                    threadName = "native/system",
                    timestampMs = info.timestampMs,
                    previousContext = previousRunContext?.forExit(info.timestampMs),
                )
            val saved = persistAndPublish(report, syncToDisk = false)
            if (autoSaveToDownloadsEnabled.value) {
                autoSaveReportToDownloadsAsync(saved)
            }
        }
        // Previous run's context has served its exit reports; rotate it away so it
        // is never attached to a later, unrelated report.
        previousRunContext = null
        if (newestTs > lastSeenTs) {
            prefs.bugLastExitTimestampMs = newestTs
            if (shouldAutoUpload()) {
                uploadPendingReportsAsync()
            }
        }
    }

    private fun buildReport(
        id: String =
            java.util.UUID
                .randomUUID()
                .toString(),
        severity: BugReportSeverity,
        title: String,
        exceptionClass: String?,
        message: String,
        stackTrace: String,
        threadName: String,
        userNotes: String = "",
        timestampMs: Long = System.currentTimeMillis(),
        sceneReportMarkdown: String = "",
        sceneReportJson: String = "",
        sceneObjectCount: Int = 0,
        sceneDrawnCount: Int = 0,
        snapshotFileName: String? = null,
        snapshotWidthPx: Int = 0,
        snapshotHeightPx: Int = 0,
        snapshotMimeType: String? = null,
        snapshotThumbnailDataUri: String? = null,
        previousContext: PersistedSessionContext? = null,
    ): BugReport {
        val cleanTitle = BugReportSanitizer.sanitize(title).take(160)
        val cleanException = exceptionClass?.let { BugReportSanitizer.sanitize(it).take(160) }
        val cleanMsg = BugReportSanitizer.sanitize(message).take(1200)
        val cleanStack = BugReportSanitizer.sanitize(stackTrace).take(64_000)
        val cleanNotes = BugReportSanitizer.sanitize(userNotes).take(2000)
        val liveSnap = runCatching { contextProvider?.invoke() }.getOrNull() ?: SessionContextSnapshot()
        // Exit-info reports describe the dead run: prefer its persisted context over
        // this run's live (near-empty) snapshot and breadcrumb ring.
        val snap = if (previousContext != null) {
            SessionContextSnapshot(
                gridName = previousContext.gridName,
                avatarName = previousContext.avatarName,
                regionName = previousContext.regionName,
                connectionState = previousContext.connectionState,
                currentScreen = previousContext.currentScreen,
                layoutPack = previousContext.layoutPack,
                palette = previousContext.palette,
                telemetryLines = previousContext.telemetryLines,
            )
        } else {
            liveSnap
        }
        val crumbs = previousContext?.breadcrumbs
            ?: synchronized(breadcrumbLock) { breadcrumbs.toList() }
        val materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList())
        val fp = BugReportSanitizer.fingerprint(severity, cleanException, cleanTitle, cleanStack)

        val releaseName = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() }
        val androidVer =
            if (releaseName != null) {
                "$releaseName (API ${Build.VERSION.SDK_INT})"
            } else if (Build.VERSION.SDK_INT > 0) {
                "API ${Build.VERSION.SDK_INT}"
            } else {
                "—"
            }
        val deviceParts =
            listOfNotNull(
                Build.MANUFACTURER?.takeIf { it.isNotBlank() },
                Build.MODEL?.takeIf { it.isNotBlank() },
            )
        val deviceLabel = if (deviceParts.isNotEmpty()) deviceParts.joinToString(" ") else "—"
        val abiLabel = Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() } ?: "—"

        val rawReport =
            BugReport(
                id = id,
                timestampMs = timestampMs,
                fingerprint = fp,
                severity = severity,
                title = cleanTitle,
                exceptionClass = cleanException,
                message = cleanMsg,
                stackTrace = cleanStack,
                threadName = threadName.ifBlank { "—" },
                appVersion = currentAppVersionLabel(),
                filamentVersion = MobileMaterialCompiler.FILAMENT_VERSION,
                androidVersion = androidVer,
                deviceModel = deviceLabel,
                abi = abiLabel,
                gridName = snap.gridName,
                avatarName = snap.avatarName,
                regionName = snap.regionName,
                connectionState = snap.connectionState,
                currentScreen = snap.currentScreen.takeIf { it.isNotBlank() && it != "—" } ?: currentScreen,
                layoutPack = snap.layoutPack,
                palette = snap.palette,
                materialStatuses = materialStatuses,
                breadcrumbs = crumbs,
                telemetryLines = snap.telemetryLines.map { BugReportSanitizer.sanitize(it) }.take(20),
                userNotes = cleanNotes,
                status = BugReportStatus.PENDING,
                reviewed = false,
                sceneReportMarkdown = sceneReportMarkdown,
                sceneReportJson = sceneReportJson,
                sceneObjectCount = sceneObjectCount,
                sceneDrawnCount = sceneDrawnCount,
                snapshotFileName = snapshotFileName,
                snapshotWidthPx = snapshotWidthPx,
                snapshotHeightPx = snapshotHeightPx,
                snapshotMimeType = snapshotMimeType,
                snapshotThumbnailDataUri = snapshotThumbnailDataUri,
            )
        return BugReportSanitizer.sanitizeReport(rawReport)
    }

    internal fun currentAppVersionLabel(): String = "${appVersion.versionName} (${appVersion.versionCode})"

    fun updateMaxReportsDirBytes(newMaxBytes: Long) = updateMaxReportsDirBytesImpl(newMaxBytes)

    fun totalReportsDirBytes(): Long = totalReportsDirBytesImpl()

    fun reclaimBytes(bytesToFree: Long): PurgeResult = reclaimBytesImpl(bytesToFree)

    companion object {
        internal const val TAG = "AutoBugReporter"
        const val BUG_REPORT_KEY_META_DATA = "app.linkpoint.viewer.BUG_REPORT_KEY"
        private const val BUG_REPORT_KEY_PLACEHOLDER = "BUG_REPORT_KEY_DEFAULT_VALUE"
        private const val MAX_BREADCRUMBS = 60

        /**
         * Reads the bug-report ingest key stamped into the merged manifest's
         * `<application>` `<meta-data>` post-compile so `BuildConfig` stays
         * stable and cacheable across verify and publish builds.
         *
         * Returns `""` when [context] is null, package metadata is unavailable,
         * or no key was stamped.
         */
        fun readManifestAppKey(context: Context?): String {
            if (context == null) return ""
            val info =
                runCatching {
                    val pm = context.packageManager ?: return@runCatching null
                    val pkg = context.packageName ?: return@runCatching null
                    pm.getPackageInfoCompat(pkg, PackageManager.GET_META_DATA)
                }.getOrNull()
            return appKeyFromPackageInfo(info)
        }

        fun appKeyFromPackageInfo(info: PackageInfo?): String {
            val raw = info?.applicationInfo?.metaData?.getString(BUG_REPORT_KEY_META_DATA)
            return normalizeAppKey(raw)
        }

        fun normalizeAppKey(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed == BUG_REPORT_KEY_PLACEHOLDER) "" else trimmed
        }
        internal const val MAX_STORED_REPORTS = 50
        const val DEFAULT_MAX_REPORTS_DIR_BYTES = 20L * 1024L * 1024L

        /** Keep FileProvider share exports alive for 24 hours before sweeping. */
        const val SHARED_EXPORT_TTL_MS = 24L * 60L * 60L * 1000L

        /** Protect freshly created FileProvider exports from automatic eviction during active sharing. */
        const val SHARED_EXPORT_ACTIVE_GRACE_MS = 10L * 60L * 1000L

        fun sharedExportsBytesUsed(sharedDir: File): Long = sharedExportsBytesUsedImpl(sharedDir)

        fun sweepExpiredSharedExports(
            sharedDir: File,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = SHARED_EXPORT_TTL_MS,
        ): Int = sweepExpiredSharedExportsImpl(sharedDir, nowMs, maxAgeMs)

        fun reclaimSharedExports(
            sharedDir: File,
            bytesToFree: Long,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = SHARED_EXPORT_TTL_MS,
            activeGraceMs: Long = SHARED_EXPORT_ACTIVE_GRACE_MS,
            bypassGraceWindow: Boolean = false,
        ): PurgeResult = reclaimSharedExportsImpl(
            sharedDir = sharedDir,
            bytesToFree = bytesToFree,
            nowMs = nowMs,
            maxAgeMs = maxAgeMs,
            activeGraceMs = activeGraceMs,
            bypassGraceWindow = bypassGraceWindow,
        )

        /** Lightweight marker file indicating a previous launch died pre-UI with a synced report. */
        const val PRE_UI_CRASH_MARKER_NAME = ".pre_ui_crash"
        private const val SESSION_CONTEXT_NAME = ".session_context"
        internal const val UNDO_STAGING_DIR_NAME = ".undo_staging"

        /** Bounded wait for the marker-gated pre-init startup flush. */
        const val STARTUP_FLUSH_TIMEOUT_MS = 500L

        /** Repeats of an uploaded fingerprint inside this window do not re-upload. */
        internal const val REPEAT_UPLOAD_WINDOW_MS = 6L * 60L * 60L * 1000L
        internal const val TEST_UPLOAD_BLOCKED_MESSAGE =
            "Remote bug report upload disabled in test environment."
        const val MAX_EXIT_TRACE_READ_BYTES = 64 * 1024
        const val MAX_EXIT_TRACE_LINES = 120
        const val MAX_EXIT_TRACE_CHARS = 6_000
        const val DEFAULT_ENDPOINT = BugReportFormatter.DEFAULT_ENDPOINT

        fun extractBoundedExitTrace(
            inputStream: InputStream?,
            maxReadBytes: Int = MAX_EXIT_TRACE_READ_BYTES,
            maxLines: Int = MAX_EXIT_TRACE_LINES,
            maxChars: Int = MAX_EXIT_TRACE_CHARS,
        ): ExtractedExitTrace = extractBoundedExitTraceImpl(inputStream, maxReadBytes, maxLines, maxChars)

        @SuppressLint("InlinedApi")
        fun exitReasonName(reason: Int): String = exitReasonNameImpl(reason)

        fun posixSignalName(status: Int): String? = posixSignalNameImpl(status)

        fun processImportanceName(importance: Int): String = processImportanceNameImpl(importance)

        @SuppressLint("InlinedApi")
        fun formatHistoricalExitMessage(
            info: HistoricalExitRecord,
            reasonLabel: String,
        ): String = formatHistoricalExitMessageImpl(info, reasonLabel)

        @SuppressLint("InlinedApi")
        fun formatHistoricalExitStackTrace(info: HistoricalExitRecord): String = formatHistoricalExitStackTraceImpl(info)

        fun isRunningInTestEnvironment(): Boolean {
            if (Build.VERSION.SDK_INT == 0) return true
            if (Build.FINGERPRINT?.equals("robolectric", ignoreCase = true) == true) return true
            if (System.getProperty("org.gradle.test.worker") != null) return true
            if (isClassPresent("org.junit.Test") || isClassPresent("org.junit.jupiter.api.Test")) return true
            return false
        }

        private fun isClassPresent(className: String): Boolean = runCatching { Class.forName(className, false, AutoBugReporter::class.java.classLoader) }.isSuccess

        internal const val UPLOAD_TIMEOUT_SECONDS: Long = 10L
        internal val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun isValidEndpoint(
            raw: String,
            endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        ): Boolean = isValidEndpointImpl(raw, endpointPolicy)

        fun isDefaultEndpoint(raw: String): Boolean = isDefaultEndpointImpl(raw)

        internal fun isLoopbackEndpoint(raw: String): Boolean = isLoopbackEndpointImpl(raw)

        tailrec fun Context.findActivity(): Activity? = when (this) {
            is Activity -> this
            is ContextWrapper -> baseContext.findActivity()
            else -> null
        }

        fun buildBrowserViewIntent(
            url: String,
            addNewTaskFlag: Boolean,
        ): Intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun buildShareReportChooserIntent(
            ctx: Context,
            title: String,
            markdownPreview: String,
            mdUri: Uri,
            snapUri: Uri?,
            addNewTaskFlag: Boolean,
            sceneJsonUri: Uri? = null,
        ): Intent = BugReportExporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = title,
            markdownPreview = markdownPreview,
            mdUri = mdUri,
            snapUri = snapUri,
            addNewTaskFlag = addNewTaskFlag,
            sceneJsonUri = sceneJsonUri,
        )
    }
}
