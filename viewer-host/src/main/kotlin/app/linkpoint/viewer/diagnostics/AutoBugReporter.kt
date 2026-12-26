package app.linkpoint.viewer.diagnostics

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.BugBreadcrumb
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.GitHubIssuePayload
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.PersistedSessionContext
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.AppVersion
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.getPackageInfoCompat
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.security.SensitiveClipboard
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.RenderBackendProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.net.InetAddress
import java.net.URI
import java.time.Instant
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.TimeUnit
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
    private val context: Context?,
    private val prefs: Prefs,
    private val reportsDir: File,
    installDefaultHandler: Boolean = true,
    private val urlLauncher: ((Context?, String) -> Boolean)? = null,
    private val downloadsExporter: ((Context?, String, String) -> BugReportSaveResult)? = null,
    private val appKey: String = readManifestAppKey(context),
    private val reportUploader: ((endpoint: String, payload: ByteArray, headers: Map<String, String>) -> Int)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    maxReportsDirBytes: Long = DEFAULT_MAX_REPORTS_DIR_BYTES,
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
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
    private var effectiveMaxReportsDirBytes: Long = maxReportsDirBytes.coerceAtLeast(0L)

    val maxReportsDirBytes: Long get() = effectiveMaxReportsDirBytes

    private val policyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = endpointPolicy.resolveAndValidate(hostname)
    }

    private val peerIpInterceptor = Interceptor { chain ->
        val peerAddress = chain.connection()?.route()?.socketAddress?.address
            ?: throw EndpointBlockedException("Missing peer socket address for ${chain.request().url.host}")
        endpointPolicy.validateAddress(peerAddress, chain.request().url.host)
        chain.proceed(chain.request())
    }

    private val uploadHttpClientDelegate: Lazy<OkHttpClient> = lazy {
        OkHttpClient.Builder()
            .connectTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(policyDns)
            .addNetworkInterceptor(peerIpInterceptor)
            .build()
    }

    private val uploadHttpClient: OkHttpClient by uploadHttpClientDelegate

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

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val diskQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val appVersion = AppVersion.read(context)

    private val breadcrumbLock = Any()
    private val breadcrumbs = ArrayDeque<BugBreadcrumb>(MAX_BREADCRUMBS)
    private val _breadcrumbRevision = MutableStateFlow(0L)
    val breadcrumbRevision: StateFlow<Long> = _breadcrumbRevision.asStateFlow()
    private val storeLock = Any()
    private val diskLoadLock = Any()
    private val uploadMutex = Mutex()
    private val autoExportedReportIds = HashSet<String>()
    private val preUiCrashMarker = File(reportsDir, PRE_UI_CRASH_MARKER_NAME)
    private val sessionContextFile = File(reportsDir, SESSION_CONTEXT_NAME)
    private val undoStagingRootDir = File(reportsDir, UNDO_STAGING_DIR_NAME)
    private val activeUndoTokensLock = Any()
    private val activeUndoTokens = HashSet<String>()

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
    private fun loadPreviousRunContextIfNeeded() {
        if (previousRunContextLoaded) return
        synchronized(sessionContextLock) {
            if (previousRunContextLoaded) return
            previousRunContext = loadPersistedSessionContext()
            previousRunContextLoaded = true
        }
    }

    @Volatile
    private var currentScreen: String = "—"

    @Volatile private var authRejectedDuringSession = false

    private val diskLoaded = AtomicBoolean(false)
    private val previousExitInspected = AtomicBoolean(false)
    private val interactiveActivated = AtomicBoolean(false)
    private val sessionContextPersistEnabled = AtomicBoolean(false)
    private val diskWorkerStarted = AtomicBoolean(false)
    val diskLoadCount = AtomicInteger(0)
    val startupFlushThreadJoinCount = AtomicInteger(0)
    val trimMemoryCallCount = AtomicInteger(0)

    private val _reports = MutableStateFlow<List<BugReport>>(emptyList())
    val reports: StateFlow<List<BugReport>> = _reports.asStateFlow()

    /** Set when an unacknowledged fatal crash or native/ANR exit from a previous run is pending review. */
    private val _pendingCrashPrompt = MutableStateFlow<BugReport?>(null)
    val pendingCrashPrompt: StateFlow<BugReport?> = _pendingCrashPrompt.asStateFlow()

    @Volatile
    private var crashPromptSuppressed = false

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

    private fun publishPendingCrashPromptLocked(candidate: BugReport?) {
        _pendingCrashPrompt.value = if (crashPromptSuppressed) null else candidate
    }

    private val _uploadingReports = MutableStateFlow(false)
    val uploadingReports: StateFlow<Boolean> = _uploadingReports.asStateFlow()

    private val _lastUploadSummary = MutableStateFlow<String?>(null)
    val lastUploadSummary: StateFlow<String?> = _lastUploadSummary.asStateFlow()

    private val _lastDownloadsExport = MutableStateFlow<String?>(null)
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

    private sealed class UploadOutcome {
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
            val _ = runCatching {
                uploadHttpClientDelegate.value.connectionPool.evictAll()
            }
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
        if (tier == MemoryTrimTier.AGGRESSIVE) {
            synchronized(activeUndoTokensLock) {
                activeUndoTokens.clear()
            }
            enqueueDiskWork {
                deleteAllUndoStagingDirs()
            }
        }
    }

    private fun enqueueDiskWork(block: suspend () -> Unit) {
        ensureDiskWorkerStarted()
        val _ = diskQueue.trySend(block)
    }

    private suspend fun <T> runSerializedDiskWork(block: () -> T): T {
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
    private fun persistSessionContextSync() {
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

    private fun deleteReportFilesLocked(report: BugReport) {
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
        if (!launched && urlLauncher == null && ctx != null) {
            val _ = runCatching { shareReport(ctx, latest) }
        }

        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val exists = _reports.value.any { it.id == latest.id }
            val updated =
                if (exists) {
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
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashId(null)
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
        return payload
    }

    private fun buildOrCaptureUserFeedbackReport(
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
    )

    private fun isProtectedReportsDirEntry(file: File): Boolean {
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

    private fun copyFileStreaming(
        source: File,
        target: File,
    ): Boolean = runCatching {
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                val _ = input.copyTo(output, bufferSize = 8192)
            }
        }
        true
    }.getOrElse {
        val _ = runCatching { target.delete() }
        false
    }

    private fun moveFileWithFallback(
        source: File,
        target: File,
    ): Boolean {
        if (source.renameTo(target)) return true
        if (copyFileStreaming(source, target)) {
            val _ = runCatching { source.delete() }
            return true
        }
        return false
    }

    private fun pruneEmptyUndoStagingRoot() {
        if (undoStagingRootDir.isDirectory && undoStagingRootDir.listFiles().isNullOrEmpty()) {
            val _ = runCatching { undoStagingRootDir.delete() }
        }
    }

    private fun deleteUndoStagingDir(stagingDir: File) {
        if (stagingDir.exists()) {
            val _ = runCatching { stagingDir.deleteRecursively() }
        }
        pruneEmptyUndoStagingRoot()
    }

    private fun deleteAllUndoStagingDirs() {
        if (undoStagingRootDir.exists()) {
            val _ = runCatching { undoStagingRootDir.deleteRecursively() }
        }
    }

    private fun cleanupOrphanedUndoStagingDirs() {
        if (!undoStagingRootDir.isDirectory) return
        val activeSnapshot = synchronized(activeUndoTokensLock) { activeUndoTokens.toSet() }
        for (entry in undoStagingRootDir.listFiles().orEmpty()) {
            if (entry.name !in activeSnapshot) {
                val _ = runCatching { entry.deleteRecursively() }
            }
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

    private fun restoreStagedFilesFromToken(token: String) {
        val wasActive = synchronized(activeUndoTokensLock) { activeUndoTokens.remove(token) }
        val stagingDir = undoStagingDirFor(token) ?: return
        if (!wasActive || !stagingDir.isDirectory) {
            if (!wasActive && stagingDir.exists()) {
                deleteUndoStagingDir(stagingDir)
            }
            return
        }
        if (!reportsDir.exists()) {
            val _ = reportsDir.mkdirs()
        }
        for (stagedFile in stagingDir.listFiles().orEmpty()) {
            if (!stagedFile.isFile) continue
            val target = File(reportsDir, stagedFile.name)
            // Never overwrite newer report files created after Clear All before Undo.
            if (target.exists()) continue
            val _ = moveFileWithFallback(stagedFile, target)
        }
        deleteUndoStagingDir(stagingDir)
    }

    fun snapshotReports(): ReportsSnapshot {
        ensureLoadedFromDisk()
        return synchronized(storeLock) {
            val clearableFiles =
                reportsDir
                    .listFiles()
                    .orEmpty()
                    .filter { it.isFile && !isProtectedReportsDirEntry(it) }
            val stagingToken =
                if (clearableFiles.isNotEmpty()) {
                    val token = UUID.randomUUID().toString()
                    val stagingDir = undoStagingDirFor(token)
                    if (stagingDir != null && (stagingDir.isDirectory || stagingDir.mkdirs())) {
                        synchronized(activeUndoTokensLock) {
                            val _ = activeUndoTokens.add(token)
                        }
                        for (file in clearableFiles) {
                            val _ = copyFileStreaming(file, File(stagingDir, file.name))
                        }
                        token
                    } else {
                        null
                    }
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

    private fun restoreSnapshotFiles(snapshot: ReportsSnapshot) {
        val token = snapshot.stagingToken ?: return
        restoreStagedFilesFromToken(token)
    }

    fun restoreReports(snapshot: ReportsSnapshot) {
        applyRestoreInMemory(snapshot)
        enqueueDiskWork {
            restoreSnapshotFiles(snapshot)
        }
    }

    /** Restores a pre-clear snapshot on the serialized [ioDispatcher] queue. */
    suspend fun restoreReportsAsync(snapshot: ReportsSnapshot) {
        runSerializedDiskWork {
            restoreSnapshotFiles(snapshot)
            applyRestoreInMemory(snapshot)
        }
    }

    /**
     * Clears all captured reports while staging their backing files on disk under
     * [UNDO_STAGING_DIR_NAME] via atomic renames so Undo holds zero report bytes on the JVM heap.
     */
    suspend fun clearAllForUndoAsync(): ClearAllUndoHandle = runSerializedDiskWork {
        ensureLoadedFromDisk()
        val token = UUID.randomUUID().toString()
        val (clearedCount, pendingCrashId) =
            synchronized(storeLock) {
                val count = _reports.value.size
                val pending = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId
                _reports.value = emptyList()
                _pendingCrashPrompt.value = null
                prefs.setUnacknowledgedCrashId(null)
                count to pending
            }
        val clearableFiles =
            reportsDir
                .listFiles()
                .orEmpty()
                .filter { it.isFile && !isProtectedReportsDirEntry(it) }
        if (clearableFiles.isNotEmpty()) {
            val stagingDir = undoStagingDirFor(token)
            if (stagingDir != null && (stagingDir.isDirectory || stagingDir.mkdirs())) {
                synchronized(activeUndoTokensLock) {
                    val _ = activeUndoTokens.add(token)
                }
                for (file in clearableFiles) {
                    val _ = moveFileWithFallback(file, File(stagingDir, file.name))
                }
            }
        }
        ClearAllUndoHandle(
            token = token,
            clearedCount = clearedCount,
            pendingCrashId = pendingCrashId,
        )
    }

    /**
     * Restores a clear-all undo batch previously staged by [clearAllForUndoAsync].
     * Missing or already-purged staging directories are treated as a safe no-op, and newer
     * report files created after Clear All are never overwritten.
     */
    suspend fun restoreClearedReportsAsync(handle: ClearAllUndoHandle) {
        runSerializedDiskWork {
            val wasActive = synchronized(activeUndoTokensLock) { activeUndoTokens.remove(handle.token) }
            val stagingDir = undoStagingDirFor(handle.token) ?: return@runSerializedDiskWork
            if (!wasActive || !stagingDir.isDirectory) {
                if (!wasActive && stagingDir.exists()) {
                    deleteUndoStagingDir(stagingDir)
                }
                return@runSerializedDiskWork
            }
            if (!reportsDir.exists()) {
                val _ = reportsDir.mkdirs()
            }
            for (stagedFile in stagingDir.listFiles().orEmpty()) {
                if (!stagedFile.isFile) continue
                val target = File(reportsDir, stagedFile.name)
                if (target.exists()) continue
                val _ = moveFileWithFallback(stagedFile, target)
            }
            deleteUndoStagingDir(stagingDir)

            val loaded =
                reportsDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                    ?.mapNotNull { f -> runCatching { BugReportFormatter.fromJson(f.readText()) }.getOrNull() }
                    ?.sortedByDescending { it.timestampMs }
                    .orEmpty()
            synchronized(storeLock) {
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
            }
        }
    }

    /** Permanently discards an un-restored clear-all staging directory off the caller thread. */
    fun discardUndoClear(handle: ClearAllUndoHandle) {
        synchronized(activeUndoTokensLock) {
            val _ = activeUndoTokens.remove(handle.token)
        }
        val stagingDir = undoStagingDirFor(handle.token) ?: return
        enqueueDiskWork {
            deleteUndoStagingDir(stagingDir)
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

    /**
     * Automatic (unsolicited) uploads only ever run on a real Android device, where [context] is
     * present and the process is not executing inside a JUnit/Gradle/Robolectric test runtime.
     * JVM unit tests construct this class with `context = null` (or mocked contexts) while default
     * prefs leave auto-upload on against the production endpoint — without this guard every
     * synthetic crash a test captures is POSTed to the production bug-report endpoint.
     */
    private fun shouldAutoUpload(): Boolean = (context != null || reportUploader != null) &&
        (reportUploader != null || !isRunningInTestEnvironment()) &&
        autoUploadEnabled.value &&
        isValidEndpoint(uploadEndpoint.value, endpointPolicy) &&
        appKey.isNotBlank()

    /**
     * Blocks real outbound HTTP uploads to non-loopback endpoints when running in a unit/test
     * environment or without an Android [context], unless a test-injected [reportUploader] handles
     * the upload in-memory. Local loopback (`127.0.0.1` / `localhost`) endpoints remain allowed so
     * unit tests can verify HTTP serialization, headers, and retries against a local test server.
     */
    fun isRemoteUploadBlocked(endpoint: String): Boolean {
        if (reportUploader != null) return false
        if (bypassTestEnvironmentUploadGuard) return false
        if (isLoopbackEndpoint(endpoint)) return false
        return context == null || isRunningInTestEnvironment()
    }

    fun uploadPendingReportsAsync(reason: String = "manual") {
        val endpoint = uploadEndpoint.value.trim()
        if (!isValidEndpoint(endpoint, endpointPolicy) || appKey.isBlank()) return
        if (isRemoteUploadBlocked(endpoint)) return
        if (authRejectedDuringSession && reason != "manual") return
        scope.launch {
            flushPendingInternal(isManual = false)
        }
    }

    /**
     * Records a lightweight marker file indicating a pre-UI startup crash was persisted with
     * `syncToDisk = true` (issue #577). Only when this marker exists will the next launch run
     * [flushPendingReportsBlocking] synchronously on the main thread. Never throws.
     */
    fun markPreUiCrash() {
        try {
            val _ = reportsDir.mkdirs()
            writeBytesDurably(preUiCrashMarker, byteArrayOf(1), forceSync = true)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed writing pre-UI crash marker", t)
        }
    }

    private fun clearPreUiCrashMarker() {
        try {
            if (preUiCrashMarker.exists()) {
                val _ = preUiCrashMarker.delete()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed clearing pre-UI crash marker", t)
        }
    }

    /**
     * Startup flush that cannot lose the race against a repeat pre-UI death
     * (issue #577): gated strictly on [PRE_UI_CRASH_MARKER_NAME] so normal cold
     * starts perform zero synchronous disk scans, IPC, or thread joins. When the
     * marker is present, loads persisted reports and previous-exit records once,
     * then — only when something is actually pending — waits a bounded time
     * ([STARTUP_FLUSH_TIMEOUT_MS]) for the upload before the caller proceeds into
     * heavy native/host init. Never throws.
     */
    fun flushPendingReportsBlocking(timeoutMs: Long = STARTUP_FLUSH_TIMEOUT_MS) {
        try {
            if (!preUiCrashMarker.exists()) return
            ensureLoadedFromDisk()
            loadPreviousRunContextIfNeeded()
            inspectPreviousProcessExitReasons()
            if (!shouldAutoUpload()) {
                clearPreUiCrashMarker()
                return
            }
            val currentVersion = currentAppVersionLabel()
            val hasPending = _reports.value.any { r ->
                r.status == BugReportStatus.PENDING ||
                    (r.status == BugReportStatus.FAILED && r.uploadRejectedAppVersion != currentVersion)
            }
            if (!hasPending) {
                clearPreUiCrashMarker()
                return
            }
            // Blocking socket IO ignores coroutine cancellation, so bound the
            // wait with a daemon thread join instead: on timeout the upload
            // keeps running in the background and startup proceeds.
            val flushThread = Thread {
                runBlocking { flushPendingInternal(isManual = false) }
            }.apply {
                isDaemon = true
                name = "bug-report-startup-flush"
            }
            startupFlushThreadJoinCount.incrementAndGet()
            flushThread.start()
            flushThread.join(timeoutMs)
            if (flushThread.isAlive) {
                Log.w(TAG, "Startup bug-report flush still running after ${timeoutMs}ms; continuing startup")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Startup bug-report flush failed; reports remain queued", t)
        }
    }

    /**
     * Uploads all pending/retriable sanitized reports as Schema v1 JSON with `Authorization: Bearer`
     * to the configured collector endpoint, updating [uploadingReports] and [lastUploadSummary].
     */
    suspend fun uploadPendingReportsNow(): UploadBatchResult = flushPendingInternal(isManual = true)

    /** Localized upload summary; English fallback keeps context-free unit tests stable. */
    private fun uploadMessage(resId: Int, fallback: String, vararg args: Any): String = context?.getString(resId, *args) ?: fallback

    /** Quantity-aware variant of [uploadMessage] for `<plurals>` upload summaries. */
    private fun uploadQuantityMessage(resId: Int, quantity: Int, fallback: String, vararg args: Any): String = context?.resources?.getQuantityString(resId, quantity, *args) ?: fallback

    /** Localized save-result message; English fallback keeps context-free unit tests stable. */
    private fun saveMessage(ctx: Context?, resId: Int, fallback: String, vararg args: Any): String = (ctx ?: context)?.getString(resId, *args) ?: fallback

    /** Quantity-aware variant of [saveMessage] for `<plurals>` save-result messages. */
    private fun saveQuantityMessage(ctx: Context?, resId: Int, quantity: Int, fallback: String, vararg args: Any): String = (ctx ?: context)?.resources?.getQuantityString(resId, quantity, *args) ?: fallback

    private suspend fun flushPendingInternal(isManual: Boolean): UploadBatchResult = withContext(ioDispatcher) {
        uploadMutex.withLock {
            val endpoint = uploadEndpoint.value.trim()
            if (!isValidEndpoint(endpoint, endpointPolicy)) {
                _lastUploadSummary.value =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_CONFIGURE_ENDPOINT),
                        "Configure a valid HTTPS reporting endpoint first.",
                    )
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            if (appKey.isBlank()) {
                _lastUploadSummary.value =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_INGEST_KEY_MISSING_MANY),
                        "Ingest key not configured; reports remain safely queued on device.",
                    )
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            if (isRemoteUploadBlocked(endpoint)) {
                _lastUploadSummary.value =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                        TEST_UPLOAD_BLOCKED_MESSAGE,
                    )
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            if (!isManual && authRejectedDuringSession) {
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            if (!isManual && !networkOnlineProvider() && !isLoopbackEndpoint(endpoint)) {
                _lastUploadSummary.value =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_OFFLINE_QUEUED),
                        "Offline — pending bug reports queued until connectivity returns.",
                    )
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            ensureLoadedFromDisk()
            val currentVersion = currentAppVersionLabel()
            val pending =
                _reports.value.filter { r ->
                    r.status == BugReportStatus.PENDING ||
                        (r.status == BugReportStatus.FAILED && r.uploadRejectedAppVersion != currentVersion)
                }
            if (pending.isEmpty()) {
                clearPreUiCrashMarker()
                _lastUploadSummary.value =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_ALL_SENT),
                        "All captured reports have already been sent.",
                    )
                return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
            }
            _uploadingReports.value = true
            var sent = 0
            var failed = 0
            var haltedOnAuth = false
            try {
                for (index in pending.indices) {
                    val report = pending[index]
                    when (uploadSingleReport(report, endpoint)) {
                        UploadOutcome.Sent -> {
                            sent++
                            authRejectedDuringSession = false
                        }

                        UploadOutcome.AuthRejected -> {
                            authRejectedDuringSession = true
                            haltedOnAuth = true
                            failed += (pending.size - index)
                            break
                        }

                        UploadOutcome.DroppedTooLarge,
                        UploadOutcome.SecretRejected,
                        is UploadOutcome.TransientFailure,
                        -> {
                            failed++
                        }
                    }
                }
                if (failed == 0) {
                    clearPreUiCrashMarker()
                }
                val summary =
                    when {
                        haltedOnAuth ->
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_AUTH_REJECTED_MANY),
                                "Bug reporting key rejected (HTTP 401); reports remain queued.",
                            )

                        failed == 0 ->
                            uploadQuantityMessage(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_MANY),
                                sent,
                                "Sent $sent bug report(s) to reporting endpoint.",
                                sent,
                            )

                        sent == 0 ->
                            uploadQuantityMessage(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_FAILED_MANY),
                                failed,
                                "Failed to send $failed bug report(s); queued to retry.",
                                failed,
                            )

                        else ->
                            uploadQuantityMessage(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_SOME_QUEUED),
                                sent,
                                "Sent $sent report(s); $failed remain queued.",
                                sent,
                                failed,
                            )
                    }
                _lastUploadSummary.value = summary
                Log.i(TAG, summary)
                return@withLock UploadBatchResult(attempted = pending.size, sent = sent, failed = failed)
            } finally {
                _uploadingReports.value = false
            }
        }
    }

    /**
     * Explicitly sends a single captured bug report (of any severity or status, including reports
     * already opened on GitHub) to the configured reporting endpoint on [Dispatchers.IO].
     */
    suspend fun uploadReportByIdNow(reportId: String): SingleUploadResult = withContext(ioDispatcher) {
        uploadMutex.withLock {
            val endpoint = uploadEndpoint.value.trim()
            if (!isValidEndpoint(endpoint, endpointPolicy)) {
                val msg =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_CONFIGURE_ENDPOINT),
                        "Configure a valid HTTPS reporting endpoint first.",
                    )
                _lastUploadSummary.value = msg
                return@withLock SingleUploadResult(uploaded = false, message = msg)
            }
            if (appKey.isBlank()) {
                val msg =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_INGEST_KEY_MISSING_ONE),
                        "Endpoint ingest key not configured; report remains queued on device.",
                    )
                _lastUploadSummary.value = msg
                return@withLock SingleUploadResult(uploaded = false, message = msg)
            }
            if (isRemoteUploadBlocked(endpoint)) {
                val msg =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                        TEST_UPLOAD_BLOCKED_MESSAGE,
                    )
                _lastUploadSummary.value = msg
                return@withLock SingleUploadResult(uploaded = false, message = msg)
            }
            ensureLoadedFromDisk()
            val report = _reports.value.firstOrNull { it.id == reportId }
            if (report == null) {
                val msg =
                    uploadMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_REPORT_UNAVAILABLE),
                        "Bug report is no longer available on device.",
                    )
                _lastUploadSummary.value = msg
                return@withLock SingleUploadResult(uploaded = false, message = msg)
            }
            _uploadingReports.value = true
            try {
                when (val outcome = uploadSingleReport(report, endpoint)) {
                    UploadOutcome.Sent -> {
                        authRejectedDuringSession = false
                        val msg =
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_SENT_ONE),
                                "Sent report ${report.fingerprint} to reporting endpoint.",
                                report.fingerprint,
                            )
                        _lastUploadSummary.value = msg
                        SingleUploadResult(uploaded = true, message = msg)
                    }

                    UploadOutcome.AuthRejected -> {
                        authRejectedDuringSession = true
                        val msg =
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_AUTH_REJECTED_ONE),
                                "Bug reporting key rejected (HTTP 401); report remains queued.",
                            )
                        _lastUploadSummary.value = msg
                        SingleUploadResult(uploaded = false, message = msg)
                    }

                    UploadOutcome.SecretRejected -> {
                        val msg =
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_SECRET_REJECTED),
                                "Server rejected report ${report.fingerprint} (HTTP 422 secret check); " +
                                    "will not retry as-is.",
                                report.fingerprint,
                            )
                        _lastUploadSummary.value = msg
                        SingleUploadResult(uploaded = false, message = msg)
                    }

                    UploadOutcome.DroppedTooLarge -> {
                        val msg =
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_DROPPED_OVERSIZED),
                                "Dropped oversized report ${report.fingerprint} (HTTP 413 after truncation).",
                                report.fingerprint,
                            )
                        _lastUploadSummary.value = msg
                        SingleUploadResult(uploaded = false, message = msg)
                    }

                    is UploadOutcome.TransientFailure -> {
                        val msg =
                            uploadMessage(
                                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_FAILED_ONE),
                                "Upload failed for report ${report.fingerprint} (${outcome.error}).",
                                report.fingerprint,
                                outcome.error,
                            )
                        _lastUploadSummary.value = msg
                        SingleUploadResult(uploaded = false, message = msg)
                    }
                }
            } finally {
                _uploadingReports.value = false
            }
        }
    }

    fun uploadReportNow(reportId: String) {
        scope.launch {
            uploadReportByIdNow(reportId)
        }
    }

    private suspend fun uploadSingleReport(
        report: BugReport,
        endpoint: String,
    ): UploadOutcome {
        if (!isValidEndpoint(endpoint, endpointPolicy)) {
            val err = "Blocked disallowed reporting endpoint under active endpoint policy"
            updateReportStatus(report.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
            return UploadOutcome.TransientFailure(err)
        }
        if (isRemoteUploadBlocked(endpoint)) {
            return UploadOutcome.TransientFailure(
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                    TEST_UPLOAD_BLOCKED_MESSAGE,
                ),
            )
        }
        val clean = BugReportSanitizer.sanitizeReport(report)
        var maxPayloadBytes = BugReportFormatter.MAX_ENDPOINT_PAYLOAD_BYTES
        var payload =
            BugReportFormatter
                .toEndpointV1Json(
                    report = clean,
                    maxBytes = maxPayloadBytes,
                ).toByteArray(Charsets.UTF_8)
        val headers =
            buildMap {
                put("Content-Type", "application/json; charset=utf-8")
                if (isDefaultEndpoint(endpoint) && appKey.isNotBlank()) {
                    put("Authorization", "Bearer $appKey")
                }
                put("User-Agent", "Linkpoint-Android/${appVersion.versionName}")
                put("X-Linkpoint-Fingerprint", clean.fingerprint)
                put("X-Linkpoint-Severity", clean.severity.name)
            }
        var lastError: String? = null
        var retried413 = false
        var attempt = 0
        while (attempt < 2) {
            attempt++
            try {
                val code =
                    if (reportUploader != null) {
                        reportUploader.invoke(endpoint, payload, headers)
                    } else {
                        val requestBuilder =
                            Request.Builder()
                                .url(endpoint)
                                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                        for ((headerName, headerValue) in headers) {
                            val _ = requestBuilder.header(headerName, headerValue)
                        }
                        uploadHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                            response.code
                        }
                    }
                if (code in 200..299) {
                    Log.i(TAG, "Uploaded bug report ${clean.fingerprint} (${clean.severity.name}) -> HTTP $code")
                    updateReportStatus(clean.id, BugReportStatus.SENT, null, rejectedAppVersion = null)
                    return UploadOutcome.Sent
                }
                lastError = "HTTP $code"
                Log.w(TAG, "Bug report upload ${clean.fingerprint} attempt $attempt returned $lastError")
                when {
                    code == 401 -> {
                        // Config/key error: keep queued in PENDING/current status and stop retrying in a loop.
                        val keepStatus =
                            if (clean.status ==
                                BugReportStatus.SENT
                            ) {
                                BugReportStatus.PENDING
                            } else {
                                clean.status
                            }
                        updateReportStatus(
                            clean.id,
                            keepStatus,
                            "HTTP 401 (bad/missing app key)",
                            rejectedAppVersion = null,
                        )
                        return UploadOutcome.AuthRejected
                    }

                    code == 413 -> {
                        if (!retried413) {
                            retried413 = true
                            maxPayloadBytes = BugReportFormatter.RETRY_413_PAYLOAD_BYTES
                            payload =
                                BugReportFormatter
                                    .toEndpointV1Json(
                                        report = clean,
                                        maxBytes = maxPayloadBytes,
                                        maxLogTailLines = 15,
                                    ).toByteArray(Charsets.UTF_8)
                            attempt = 0 // allow the truncated retry attempt
                            delay(150L)
                            continue
                        }
                        Log.w(TAG, "Dropping report ${clean.fingerprint} after second HTTP 413")
                        updateReportStatus(
                            clean.id,
                            BugReportStatus.DISMISSED,
                            "HTTP 413 (exceeded 256 KB after truncation)",
                            rejectedAppVersion = null,
                        )
                        return UploadOutcome.DroppedTooLarge
                    }

                    code == 422 -> {
                        Log.w(
                            TAG,
                            "Server rejected report ${clean.fingerprint} with HTTP 422 (secret pattern); " +
                                "will not retry as-is",
                        )
                        updateReportStatus(
                            clean.id,
                            BugReportStatus.FAILED,
                            "HTTP 422 (secret pattern detected; fix redactor before resend)",
                            rejectedAppVersion = currentAppVersionLabel(),
                        )
                        return UploadOutcome.SecretRejected
                    }

                    code >= 500 || code == 429 -> {
                        if (attempt >= 2) break
                    }

                    else -> {
                        break
                    }
                }
            } catch (e: EndpointBlockedException) {
                val err = BugReportSanitizer.sanitize(e.message ?: "Blocked non-public reporting endpoint").take(160)
                Log.w(TAG, "Bug report upload ${clean.fingerprint} blocked by endpoint policy: $err")
                updateReportStatus(clean.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
                return UploadOutcome.TransientFailure(err)
            } catch (t: Throwable) {
                lastError = BugReportSanitizer.sanitize(t.message ?: t::class.simpleName ?: "Upload error").take(160)
                Log.w(TAG, "Bug report upload ${clean.fingerprint} attempt $attempt failed: $lastError")
                if (attempt >= 2) break
            }
            delay(300L)
        }
        val err = lastError ?: "Upload failed"
        updateReportStatus(clean.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
        return UploadOutcome.TransientFailure(err)
    }

    private fun updateReportStatus(
        reportId: String,
        status: BugReportStatus,
        error: String?,
        rejectedAppVersion: String? = null,
    ) {
        val toPersist = ArrayList<BugReport>()
        synchronized(storeLock) {
            val updated =
                _reports.value.map { r ->
                    if (r.id == reportId) {
                        r
                            .copy(
                                status = status,
                                lastUploadedAtMs =
                                if (status ==
                                    BugReportStatus.SENT
                                ) {
                                    System.currentTimeMillis()
                                } else {
                                    r.lastUploadedAtMs
                                },
                                lastUploadError = error,
                                uploadRejectedAppVersion = rejectedAppVersion,
                                reviewed =
                                if (status == BugReportStatus.SENT ||
                                    status == BugReportStatus.DISMISSED
                                ) {
                                    true
                                } else {
                                    r.reviewed
                                },
                            ).also { toPersist += it }
                    } else {
                        r
                    }
                }
            _reports.value = updated
            if (_pendingCrashPrompt.value?.id == reportId && status == BugReportStatus.SENT) {
                val nextPending = selectPendingCrash(updated, preferredId = null)
                publishPendingCrashPromptLocked(nextPending)
                prefs.setUnacknowledgedCrashId(nextPending?.id)
            }
        }
        if (toPersist.isNotEmpty()) {
            enqueueDiskWork {
                toPersist.forEach { writeReportFile(it, forceSync = false) }
            }
        }
    }

    /**
     * Saves a sanitized Markdown copy of [report] into the device's `Downloads/Linkpoint` folder
     * via `MediaStore.Downloads` with zero runtime storage permissions.
     */
    fun saveReportToDownloads(
        ctx: Context?,
        report: BugReport,
        additionalNotes: String = "",
        markAsReviewed: Boolean = true,
    ): BugReportSaveResult {
        if (additionalNotes.isNotBlank()) {
            updateUserNotes(report.id, additionalNotes)
        }
        val latest =
            synchronized(storeLock) {
                _reports.value.firstOrNull { it.id == report.id } ?: report
            }
        val clean = BugReportSanitizer.sanitizeReport(latest)
        val fileName = BugReportExporter.buildReportFileName(clean)
        val markdown = BugReportFormatter.toMarkdown(clean)
        val result = exportMarkdown(ctx, fileName, markdown)
        if (result is BugReportSaveResult.Saved) {
            var finalResult: BugReportSaveResult.Saved = result
            val snapshotBytes = readSnapshotBytes(clean)
            if (snapshotBytes != null && snapshotBytes.isNotEmpty()) {
                val snapFileName = BugReportExporter.buildSnapshotFileName(clean)
                val snapRes = exportBinary(ctx, snapFileName, snapshotBytes, clean.snapshotMimeType ?: "image/jpeg")
                if (snapRes is BugReportSaveResult.Saved) {
                    finalResult =
                        BugReportSaveResult.Saved(
                            fileName = finalResult.fileName,
                            locationLabel = "${finalResult.locationLabel} + ${snapRes.fileName}",
                        )
                }
            }
            if (clean.sceneReportJson.isNotBlank()) {
                val jsonFileName = BugReportExporter.buildReportFileName(clean, extension = "json")
                val jsonRes = exportBinary(
                    ctx,
                    jsonFileName,
                    clean.sceneReportJson.toByteArray(Charsets.UTF_8),
                    "application/json",
                )
                if (jsonRes is BugReportSaveResult.Saved) {
                    finalResult =
                        BugReportSaveResult.Saved(
                            fileName = finalResult.fileName,
                            locationLabel = "${finalResult.locationLabel} + ${jsonRes.fileName}",
                        )
                }
            }
            _lastDownloadsExport.value =
                saveMessage(
                    ctx,
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVED_TO),
                    "Saved to ${finalResult.locationLabel}",
                    finalResult.locationLabel,
                )
            Log.i(TAG, "Saved bug report ${clean.fingerprint} to ${finalResult.locationLabel}")
            if (markAsReviewed) {
                markReviewed(clean.id)
            }
            return finalResult
        }
        return result
    }

    /** Exports every captured sanitized bug report into a single Markdown file in Downloads. */
    fun saveAllReportsToDownloads(ctx: Context?): BugReportSaveResult {
        ensureLoadedFromDisk()
        val snapshot = synchronized(storeLock) { _reports.value.toList() }
        if (snapshot.isEmpty()) {
            return BugReportSaveResult.Failed(
                saveMessage(ctx, ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_NO_CAPTURED), "No captured bug reports to save."),
            )
        }
        val fileName = BugReportExporter.buildBundleFileName()
        val markdown = BugReportExporter.formatBundleMarkdown(snapshot)
        val result = exportMarkdown(ctx, fileName, markdown)
        if (result is BugReportSaveResult.Saved) {
            _lastDownloadsExport.value =
                saveQuantityMessage(
                    ctx,
                    ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_SAVE_RESULT_SAVED_REPORTS),
                    snapshot.size,
                    "Saved ${snapshot.size} report(s) to ${result.locationLabel}",
                    snapshot.size,
                    result.locationLabel,
                )
            Log.i(TAG, "Exported ${snapshot.size} bug report(s) to ${result.locationLabel}")
        }
        return result
    }

    /**
     * Exports a sanitized live session & telemetry log snapshot (breadcrumbs, network/error
     * telemetry lines, session context, and mobile shader status) to `Downloads/Linkpoint`.
     */
    fun exportSessionLogToDownloads(
        ctx: Context?,
        extraDiagnosticsLines: List<String> = emptyList(),
    ): BugReportSaveResult {
        val ctxSnapshot = runCatching { contextProvider?.invoke() }.getOrNull() ?: SessionContextSnapshot()
        val recentCrumbs = synchronized(breadcrumbLock) { breadcrumbs.toList() }
        ensureLoadedFromDisk()
        val reportCount = synchronized(storeLock) { _reports.value.size }
        val nowMs = System.currentTimeMillis()
        val fileName = BugReportExporter.sanitizeFileName("linkpoint-session-log-$nowMs.md", "md")
        val markdown =
            buildString {
                appendLine("# Linkpoint Session & Developer Log")
                appendLine()
                appendLine("- **Version:** ${appVersion.versionName} (${appVersion.versionCode})")
                appendLine("- **Grid:** ${ctxSnapshot.gridName}")
                appendLine("- **Region:** ${ctxSnapshot.regionName}")
                appendLine("- **Connection:** ${ctxSnapshot.connectionState}")
                appendLine("- **Layout / Palette:** ${ctxSnapshot.layoutPack} / ${ctxSnapshot.palette}")
                appendLine("- **Captured Bug Reports on Device:** $reportCount")
                appendLine(
                    "- **Auto-Capture / Auto-Export:** " +
                        "${autoCaptureEnabled.value} / ${autoSaveToDownloadsEnabled.value}",
                )
                appendLine()
                if (extraDiagnosticsLines.isNotEmpty()) {
                    appendLine("## Runtime & Render State")
                    for (line in extraDiagnosticsLines) {
                        appendLine("- ${BugReportSanitizer.sanitize(line)}")
                    }
                    appendLine()
                }
                if (ctxSnapshot.telemetryLines.isNotEmpty()) {
                    appendLine("## Error Recovery & Network Telemetry")
                    for (line in ctxSnapshot.telemetryLines) {
                        appendLine("- ${BugReportSanitizer.sanitize(line)}")
                    }
                    appendLine()
                }
                ctxSnapshot.thermalGovernor?.let { thermal ->
                    appendLine("## Thermal Governor")
                    val headroomText = thermal.thermalHeadroom?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "tier=${thermal.budgetTier}, emaMs=${"%.2f".format(java.util.Locale.US, thermal.emaFrameTimeMs)}, " +
                                "targetMs=${"%.2f".format(java.util.Locale.US, thermal.targetFrameTimeMs)}, " +
                                "pressure=${thermal.thermalPressure}, headroom=$headroomText (${thermal.thermalHeadroomTier}), " +
                                "batterySaver=${thermal.effectiveBatterySaver}, gameMode=${thermal.androidGameMode}, " +
                                "preferPowerEfficiency=${thermal.preferPowerEfficiency}, gpuOverloaded=${thermal.gpuOverloaded}",
                        )}",
                    )
                    appendLine()
                }
                ctxSnapshot.simTelemetry?.takeIf { it.hasLiveSample }?.let { sim ->
                    appendLine("## Simulator Telemetry")
                    fun fmtMs(v: Float?): String = v?.let { "%.2fms".format(java.util.Locale.US, it) } ?: "—"
                    val simFpsText = sim.simFps?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—"
                    val tdText = sim.timeDilation?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"
                    val physFpsText = sim.physicsFps?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—"
                    val pingText = sim.pingRttMs?.let { "${it}ms" } ?: "—"
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "simFps=$simFpsText, timeDilation=$tdText, physicsFps=$physFpsText, " +
                                "agents=${sim.activeAgents ?: "—"}, scripts=${sim.activeScripts ?: "—"}, ping=$pingText",
                        )}",
                    )
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "serverTimes: frameTimeMs=${fmtMs(sim.frameTimeMs)}, netTimeMs=${fmtMs(sim.netTimeMs)}, " +
                                "physicsTimeMs=${fmtMs(sim.physicsTimeMs)}, scriptsTimeMs=${fmtMs(sim.scriptsTimeMs)}, " +
                                "agentTimeMs=${fmtMs(sim.agentTimeMs)}, imageTimeMs=${fmtMs(sim.imageTimeMs)}",
                        )}",
                    )
                    appendLine()
                }
                ctxSnapshot.networkTelemetry?.let { net ->
                    appendLine("## Network & EventQueue Telemetry")
                    val eqLast = net.eventQueueLastPollMs?.let { "${it}ms" } ?: "—"
                    val eqAvg = net.eventQueueAvgPollMs?.let { "%.1fms".format(java.util.Locale.US, it) } ?: "—"
                    val eqMax = net.eventQueueMaxPollMs?.let { "${it}ms" } ?: "—"
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "udpInKbps=${"%.1f".format(java.util.Locale.US, net.udpInKbps)}, " +
                                "udpOutKbps=${"%.1f".format(java.util.Locale.US, net.udpOutKbps)}, " +
                                "lossPct=${"%.2f".format(java.util.Locale.US, net.windowPacketLossRatio * 100f)}%, " +
                                "resent=${net.packetsResent}, lost=${net.packetsLost}, pingMs=${net.pingRttMs ?: "—"}",
                        )}",
                    )
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "eventQueue: polls=${net.eventQueuePollCount}, last=$eqLast, avg=$eqAvg, max=$eqMax, " +
                                "idleTimeouts=${net.eventQueueIdleTimeouts}",
                        )}",
                    )
                    appendLine()
                }
                if (ctxSnapshot.assetTelemetry != null ||
                    ctxSnapshot.gpuTextureEvictions > 0L ||
                    ctxSnapshot.gpuTextureEvictedBytes > 0L
                ) {
                    appendLine("## Asset Pipeline & VRAM Evictions")
                    ctxSnapshot.assetTelemetry?.let { assets ->
                        val ramPct = assets.ramHitRate?.let { "%.1f%%".format(java.util.Locale.US, it * 100f) } ?: "—"
                        val diskPct = assets.diskHitRate?.let { "%.1f%%".format(java.util.Locale.US, it * 100f) } ?: "—"
                        fun fmtDecode(count: Long, avgMs: Float): String = if (count > 0L) "$count (${"%.2f".format(java.util.Locale.US, avgMs)}ms)" else "—"
                        appendLine(
                            "- ${BugReportSanitizer.sanitize(
                                "cache: ramHit=$ramPct, diskHit=$diskPct, misses=${assets.totalMisses}, " +
                                    "httpErrors=${assets.totalHttpErrors}, activeHttp=${assets.totalActiveHttp}",
                            )}",
                        )
                        appendLine(
                            "- ${BugReportSanitizer.sanitize(
                                "decodes: textures=${fmtDecode(assets.textures.decodeCount, assets.textures.decodeAvgMs)}, " +
                                    "meshes=${fmtDecode(assets.meshes.decodeCount, assets.meshes.decodeAvgMs)}, " +
                                    "materials=${fmtDecode(assets.materials.decodeCount, assets.materials.decodeAvgMs)}, " +
                                    "sculpts=${fmtDecode(assets.sculpts.decodeCount, assets.sculpts.decodeAvgMs)}",
                            )}",
                        )
                    }
                    val evictedMb = "%.2f".format(
                        java.util.Locale.US,
                        ctxSnapshot.gpuTextureEvictedBytes / (1024.0 * 1024.0),
                    )
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "vramTextureEvictions=${ctxSnapshot.gpuTextureEvictions}, " +
                                "vramTextureEvictedMb=${evictedMb}MB (${ctxSnapshot.gpuTextureEvictedBytes} bytes)",
                        )}",
                    )
                    appendLine()
                }
                appendLine("## Recent Breadcrumbs (${recentCrumbs.size})")
                if (recentCrumbs.isEmpty()) {
                    appendLine("- None recorded in current session.")
                } else {
                    for (crumb in recentCrumbs) {
                        appendLine(
                            "- [${crumb.timestampMs}] (${crumb.category}) " +
                                BugReportSanitizer.sanitize(crumb.message),
                        )
                    }
                }
            }
        val result = exportMarkdown(ctx, fileName, markdown)
        if (result is BugReportSaveResult.Saved) {
            _lastDownloadsExport.value =
                saveMessage(
                    ctx,
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_SAVED_SESSION_LOG),
                    "Saved session log to ${result.locationLabel}",
                    result.locationLabel,
                )
            Log.i(TAG, "Exported session log to ${result.locationLabel}")
        }
        return result
    }

    /** Creates a manual sanitized bug report and immediately saves it to Downloads. */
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
    ): Pair<BugReport, BugReportSaveResult> {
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
        val result = saveReportToDownloads(ctx = ctx, report = created, additionalNotes = cleanNotes)
        return created to result
    }

    private fun exportMarkdown(
        ctx: Context?,
        fileName: String,
        markdown: String,
    ): BugReportSaveResult {
        downloadsExporter?.let { exporter ->
            return exporter.invoke(ctx, fileName, markdown)
        }
        if (ctx == null) {
            return BugReportSaveResult.Failed(
                saveMessage(
                    ctx,
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_CONTEXT_UNAVAILABLE),
                    "Android context unavailable for Downloads export.",
                ),
            )
        }
        return BugReportExporter.saveMarkdownToDownloads(ctx, fileName, markdown)
    }

    private fun exportBinary(
        ctx: Context?,
        fileName: String,
        bytes: ByteArray,
        mimeType: String,
    ): BugReportSaveResult {
        binaryDownloadsExporter?.let { exporter ->
            return exporter.invoke(ctx, fileName, bytes, mimeType)
        }
        if (ctx == null) {
            return BugReportSaveResult.Failed(
                saveMessage(
                    ctx,
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_CONTEXT_UNAVAILABLE_BINARY),
                    "Android context unavailable for binary Downloads export.",
                ),
            )
        }
        return BugReportExporter.saveBytesToDownloads(ctx, fileName, bytes, mimeType)
    }

    private fun autoSaveReportToDownloadsAsync(report: BugReport) {
        if (!autoSaveToDownloadsEnabled.value) return
        val shouldExport =
            synchronized(storeLock) {
                autoExportedReportIds.add(report.id)
            }
        if (!shouldExport) return
        scope.launch {
            val result =
                saveReportToDownloads(
                    ctx = context,
                    report = report,
                    markAsReviewed = false,
                )
            if (result is BugReportSaveResult.Failed) {
                Log.w(TAG, "Auto-save to Downloads skipped/failed for ${report.fingerprint}: ${result.reason}")
            }
        }
    }

    /**
     * Export a sanitized Markdown bug report (plus companion snapshot JPEG if attached)
     * via FileProvider share sheet.
     */
    fun shareReport(
        ctx: Context,
        report: BugReport,
    ) {
        val clean = BugReportSanitizer.sanitizeReport(report)
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        val _ = sweepExpiredSharedExports(dir)
        val mdFile = File(dir, "linkpoint-bug-${clean.fingerprint}.md")
        val markdown = BugReportFormatter.toMarkdown(clean)
        mdFile.writeText(markdown)
        val mdUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", mdFile)

        val snapSrc = snapshotFileFor(clean)
        val snapUri: Uri? =
            if (snapSrc != null) {
                val snapCopy = File(dir, "linkpoint-bug-${clean.fingerprint}-snapshot.jpg")
                runCatching {
                    snapSrc.copyTo(snapCopy, overwrite = true)
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", snapCopy)
                }.getOrNull()
            } else {
                null
            }
        val sceneJsonUri: Uri? =
            if (clean.sceneReportJson.isNotBlank()) {
                val jsonFile = File(dir, "linkpoint-bug-${clean.fingerprint}-scene.json")
                runCatching {
                    jsonFile.writeText(clean.sceneReportJson)
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", jsonFile)
                }.getOrNull()
            } else {
                null
            }

        val activity = ctx.findActivity()
        val launchCtx = activity ?: ctx
        val chooser =
            buildShareReportChooserIntent(
                ctx = launchCtx,
                title = clean.title,
                markdownPreview = markdown.take(2000),
                mdUri = mdUri,
                snapUri = snapUri,
                addNewTaskFlag = activity == null,
                sceneJsonUri = sceneJsonUri,
            )
        val _ =
            runCatching {
                launchCtx.startActivity(chooser)
            }.onFailure { err ->
                Log.w(TAG, "Failed to launch bug report share chooser", err)
            }
        markReviewed(clean.id)
    }

    fun copyReportToClipboard(
        ctx: Context,
        report: BugReport,
    ) {
        copyTextToClipboard(ctx, "Linkpoint Bug Report", BugReportFormatter.toMarkdown(report))
    }

    /** Copies sanitized diagnostic Markdown to the clipboard without creating or uploading a [BugReport]. */
    fun copyDiagnosticMarkdownToClipboard(
        ctx: Context,
        label: String,
        markdown: String,
    ) {
        copyTextToClipboard(ctx, label, markdown)
    }

    private fun copyTextToClipboard(
        ctx: Context,
        label: String,
        text: String,
    ) {
        try {
            val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
            val clip =
                SensitiveClipboard.newPlainText(
                    label = label,
                    text = BugReportSanitizer.sanitize(text),
                    isSensitive = true,
                )
            cm.setPrimaryClip(clip)
        } catch (_: Throwable) {
            // Clipboard access may fail on headless/restricted contexts.
        }
    }

    private fun launchBrowserUrl(
        ctx: Context,
        url: String,
    ): Boolean = runCatching {
        val activity = ctx.findActivity()
        val launchCtx = activity ?: ctx
        val intent = buildBrowserViewIntent(url = url, addNewTaskFlag = activity == null)
        launchCtx.startActivity(intent)
        true
    }.getOrDefault(false)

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
    private fun inspectPreviousProcessExitReasons() {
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
                reviewed = severity == BugReportSeverity.USER_FEEDBACK,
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

    private fun currentAppVersionLabel(): String = "${appVersion.versionName} (${appVersion.versionCode})"

    private fun persistAndPublish(
        incoming: BugReport,
        syncToDisk: Boolean,
    ): BugReport {
        val saved: BugReport
        val evicted = ArrayList<BugReport>()
        synchronized(storeLock) {
            val existingList = _reports.value.toMutableList()
            val matchIdx =
                existingList.indexOfFirst {
                    it.fingerprint == incoming.fingerprint && it.status != BugReportStatus.DISMISSED
                }
            saved =
                if (matchIdx >= 0 && incoming.severity != BugReportSeverity.USER_FEEDBACK) {
                    val prev = existingList[matchIdx]
                    val hasIncomingSnap = incoming.snapshotFileName != null || incoming.snapshotThumbnailDataUri != null
                    // Per-incident dedupe: a repeat of an already-uploaded fingerprint
                    // inside the window stays SENT (count rides the next upload)
                    // instead of re-uploading per occurrence — one caps incident
                    // filed 9 reports / 5 issues. Crashes always re-queue.
                    val withinDedupeWindow =
                        prev.status == BugReportStatus.SENT &&
                            prev.lastUploadedAtMs > 0L &&
                            incoming.timestampMs - prev.lastUploadedAtMs < REPEAT_UPLOAD_WINDOW_MS &&
                            !isCrashSeverity(incoming.severity)
                    prev
                        .copy(
                            timestampMs = incoming.timestampMs,
                            occurrenceCount = prev.occurrenceCount + 1,
                            message =
                            if (incoming.message.length > prev.message.length &&
                                incoming.threadName == "native/system"
                            ) {
                                incoming.message
                            } else {
                                prev.message
                            },
                            stackTrace =
                            if (prev.stackTrace.isBlank() && incoming.stackTrace.isNotBlank()) {
                                incoming.stackTrace
                            } else {
                                prev.stackTrace
                            },
                            breadcrumbs = incoming.breadcrumbs,
                            materialStatuses = incoming.materialStatuses,
                            telemetryLines = incoming.telemetryLines,
                            status = if (withinDedupeWindow) BugReportStatus.SENT else BugReportStatus.PENDING,
                            uploadRejectedAppVersion = null,
                            reviewed = if (isCrashSeverity(incoming.severity)) false else prev.reviewed,
                            sceneReportMarkdown = incoming.sceneReportMarkdown.ifBlank { prev.sceneReportMarkdown },
                            sceneReportJson = incoming.sceneReportJson.ifBlank { prev.sceneReportJson },
                            sceneObjectCount =
                            if (incoming.sceneReportMarkdown.isNotBlank()) {
                                incoming.sceneObjectCount
                            } else {
                                prev.sceneObjectCount
                            },
                            sceneDrawnCount =
                            if (incoming.sceneReportMarkdown.isNotBlank()) {
                                incoming.sceneDrawnCount
                            } else {
                                prev.sceneDrawnCount
                            },
                            snapshotFileName =
                            if (hasIncomingSnap) incoming.snapshotFileName else prev.snapshotFileName,
                            snapshotWidthPx = if (hasIncomingSnap) incoming.snapshotWidthPx else prev.snapshotWidthPx,
                            snapshotHeightPx =
                            if (hasIncomingSnap) incoming.snapshotHeightPx else prev.snapshotHeightPx,
                            snapshotMimeType =
                            if (hasIncomingSnap) incoming.snapshotMimeType else prev.snapshotMimeType,
                            snapshotThumbnailDataUri =
                            if (hasIncomingSnap) {
                                incoming.snapshotThumbnailDataUri
                            } else {
                                prev.snapshotThumbnailDataUri
                            },
                        ).also { existingList[matchIdx] = it }
                } else {
                    existingList.add(0, incoming)
                    incoming
                }

            existingList.sortByDescending { it.timestampMs }
            while (existingList.size > MAX_STORED_REPORTS) {
                val removed = existingList.removeAt(existingList.lastIndex)
                if (syncToDisk) {
                    deleteReportFilesLocked(removed)
                } else {
                    evicted += removed
                }
            }
            _reports.value = existingList
            val unacknowledgedCrash = isUnacknowledgedCrash(saved)
            if (unacknowledgedCrash) {
                publishPendingCrashPromptLocked(saved)
            }
            if (syncToDisk) {
                writeReportFile(saved, forceSync = true)
                enforceReportsDirByteCapLocked(forceSync = true)
                if (unacknowledgedCrash) {
                    prefs.setUnacknowledgedCrashIdSync(saved.id)
                }
            } else if (unacknowledgedCrash) {
                prefs.setUnacknowledgedCrashId(saved.id)
            }
        }

        if (syncToDisk) {
            persistSessionContextSync()
        } else {
            enqueueDiskWork {
                evicted.forEach { deleteReportFilesLocked(it) }
                writeReportFile(saved, forceSync = false)
                synchronized(storeLock) {
                    enforceReportsDirByteCapLocked(forceSync = false)
                }
                if (autoSaveToDownloadsEnabled.value) {
                    autoSaveReportToDownloadsAsync(saved)
                }
                if (shouldAutoUpload()) {
                    uploadPendingReportsAsync("capture")
                }
            }
        }
        // NOTE: When syncToDisk == true (fatal UncaughtExceptionHandler on the dying thread),
        // NEVER flush over the network here.
        return saved
    }

    private fun writeReportFile(
        report: BugReport,
        forceSync: Boolean = false,
    ) {
        try {
            reportsDir.mkdirs()
            val clean = BugReportSanitizer.sanitizeReport(report)
            val bytes = BugReportFormatter.toJson(clean).toByteArray(Charsets.UTF_8)
            val target = File(reportsDir, "${clean.id}.json")
            val tmp = File(reportsDir, "${clean.id}.json.tmp")
            writeBytesDurably(tmp, bytes, forceSync)
            if (!tmp.renameTo(target)) {
                writeBytesDurably(target, bytes, forceSync)
                tmp.delete()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed writing bug report ${report.id}", t)
        }
    }

    private fun writeBytesDurably(
        file: File,
        bytes: ByteArray,
        forceSync: Boolean,
    ) {
        FileOutputStream(file).use { fos ->
            fos.write(bytes)
            fos.flush()
            if (forceSync) {
                val _ = runCatching { fos.fd.sync() }
            }
        }
    }

    /** Updates the bug reports directory byte cap in place and enforces it if lowered. */
    fun updateMaxReportsDirBytes(newMaxBytes: Long) {
        val clamped = newMaxBytes.coerceAtLeast(0L)
        val shouldEnforce = synchronized(storeLock) {
            val previous = effectiveMaxReportsDirBytes
            effectiveMaxReportsDirBytes = clamped
            clamped < previous
        }
        if (shouldEnforce) {
            ensureLoadedFromDisk()
            synchronized(storeLock) {
                enforceReportsDirByteCapLocked(forceSync = false)
            }
        }
    }

    /** Total bytes currently stored on disk under [reportsDir] (including staged undo files). */
    fun totalReportsDirBytes(): Long {
        if (!reportsDir.isDirectory) return 0L
        val directBytes =
            reportsDir.listFiles()?.sumOf { if (it.isFile) it.length().coerceAtLeast(0L) else 0L } ?: 0L
        val stagedBytes =
            if (undoStagingRootDir.isDirectory) {
                undoStagingRootDir.walkTopDown().sumOf { if (it.isFile) it.length().coerceAtLeast(0L) else 0L }
            } else {
                0L
            }
        return directBytes + stagedBytes
    }

    private fun purgeUndoStagingFilesCounting(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L || !undoStagingRootDir.isDirectory) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L
        for (entry in undoStagingRootDir.listFiles().orEmpty()) {
            if (bytesFreed >= bytesToFree) break
            synchronized(activeUndoTokensLock) {
                val _ = activeUndoTokens.remove(entry.name)
            }
            if (entry.isFile) {
                val len = entry.length().coerceAtLeast(0L)
                if (runCatching { entry.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += len
                }
            } else if (entry.isDirectory) {
                for (child in entry.walkBottomUp()) {
                    if (child == entry) continue
                    if (child.isFile) {
                        val len = child.length().coerceAtLeast(0L)
                        if (runCatching { child.delete() }.getOrDefault(false)) {
                            filesRemoved++
                            bytesFreed += len
                        }
                    } else if (child.isDirectory) {
                        val _ = runCatching { child.delete() }
                    }
                }
                val _ = runCatching { entry.delete() }
            }
        }
        pruneEmptyUndoStagingRoot()
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Reclaims up to [bytesToFree] bytes from [reportsDir] during low-disk sweeps.
     * Purges staged undo directories first, then deletes orphaned `.snapshot.jpg` files,
     * reviewed/sent/dismissed non-crash reports, and `.snapshot.jpg` attachments while preserving
     * unacknowledged crash reports, `.pre_ui_crash`, and at least one latest report.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L || !reportsDir.isDirectory) return PurgeResult()
        ensureLoadedFromDisk()
        return synchronized(storeLock) {
            val current = _reports.value.toMutableList()
            current.sortByDescending { it.timestampMs }

            var filesRemoved = 0
            var bytesFreed = 0L
            var changed = false

            // 0. Reclaim staged undo files first before evicting any active reports.
            val stagedPurge = purgeUndoStagingFilesCounting(bytesToFree)
            filesRemoved += stagedPurge.filesRemoved
            bytesFreed += stagedPurge.bytesFreed

            // 1. Reclaim orphaned .snapshot.jpg files not referenced by any tracked report.
            val referencedNames = HashSet<String>(current.size * 2)
            for (report in current) {
                referencedNames += "${report.id}.json"
                referencedNames += "${report.id}.snapshot.jpg"
                report.snapshotFileName?.let { referencedNames += it }
            }
            for (file in reportsDir.listFiles().orEmpty()) {
                if (bytesFreed >= bytesToFree) break
                if (!file.isFile || file.name == PRE_UI_CRASH_MARKER_NAME) continue
                if (file.name.endsWith(".snapshot.jpg") && file.name !in referencedNames) {
                    val len = file.length().coerceAtLeast(0L)
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        filesRemoved++
                        bytesFreed += len
                    }
                }
            }

            // 2. Evict oldest reviewed, sent, or dismissed non-crash reports while preserving at least
            //    the latest report (index 0) and all unacknowledged crash reports.
            while (bytesFreed < bytesToFree && current.size > 1) {
                var victimIdx = -1
                for (i in current.lastIndex downTo 1) {
                    val candidate = current[i]
                    if (isReclaimableNonCrashReport(candidate)) {
                        victimIdx = i
                        break
                    }
                }
                if (victimIdx < 0) break
                val removed = current.removeAt(victimIdx)
                val deleted = deleteReportFilesCountingLocked(removed)
                filesRemoved += deleted.filesRemoved
                bytesFreed += deleted.bytesFreed
                changed = true
            }

            // 3. Drop oldest .snapshot.jpg attachments while keeping report JSON metadata intact.
            while (bytesFreed < bytesToFree) {
                val snapIdx = current.indexOfLast { r ->
                    r.snapshotFileName != null || File(reportsDir, "${r.id}.snapshot.jpg").isFile
                }
                if (snapIdx < 0) break
                val target = current[snapIdx]
                val snapDeleted = deleteSnapshotFilesCountingLocked(target)
                val updated = target.copy(
                    snapshotFileName = null,
                    snapshotWidthPx = 0,
                    snapshotHeightPx = 0,
                    snapshotMimeType = null,
                )
                current[snapIdx] = updated
                writeReportFile(updated, forceSync = false)
                filesRemoved += snapDeleted.filesRemoved
                bytesFreed += snapDeleted.bytesFreed
                changed = true
            }

            if (changed) {
                _reports.value = current
                val pending = selectPendingCrash(current, preferredId = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId)
                publishPendingCrashPromptLocked(pending)
                prefs.setUnacknowledgedCrashId(pending?.id)
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }

    private fun isReclaimableNonCrashReport(report: BugReport): Boolean = !isCrashSeverity(report.severity) &&
        (report.reviewed || report.status == BugReportStatus.SENT || report.status == BugReportStatus.DISMISSED)

    private fun deleteSnapshotFilesCountingLocked(report: BugReport): PurgeResult {
        var filesRemoved = 0
        var bytesFreed = 0L
        val seenPaths = HashSet<String>(2)
        val candidates = buildList {
            add(File(reportsDir, "${report.id}.snapshot.jpg"))
            report.snapshotFileName?.let { safeName ->
                val snapFile = File(reportsDir, safeName)
                if (snapFile.parentFile?.absolutePath == reportsDir.absolutePath) {
                    add(snapFile)
                }
            }
        }
        for (file in candidates) {
            if (!seenPaths.add(file.absolutePath)) continue
            if (!file.isFile || file.name == PRE_UI_CRASH_MARKER_NAME) continue
            val len = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += len
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun deleteReportFilesCountingLocked(report: BugReport): PurgeResult {
        var filesRemoved = 0
        var bytesFreed = 0L
        val jsonFile = File(reportsDir, "${report.id}.json")
        if (jsonFile.isFile) {
            val len = jsonFile.length().coerceAtLeast(0L)
            if (runCatching { jsonFile.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += len
            }
        }
        val snapDeleted = deleteSnapshotFilesCountingLocked(report)
        return PurgeResult(
            filesRemoved = filesRemoved + snapDeleted.filesRemoved,
            bytesFreed = bytesFreed + snapDeleted.bytesFreed,
        )
    }

    private fun enforceReportsDirByteCapLocked(forceSync: Boolean) {
        val capBytes = effectiveMaxReportsDirBytes
        if (capBytes <= 0L || !reportsDir.isDirectory) return
        val current = _reports.value.toMutableList()
        current.sortByDescending { it.timestampMs }

        val referencedNames = HashSet<String>(current.size * 2)
        for (report in current) {
            referencedNames += "${report.id}.json"
            referencedNames += "${report.id}.snapshot.jpg"
            report.snapshotFileName?.let { referencedNames += it }
        }
        for (file in reportsDir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            if (file.name.endsWith(".snapshot.jpg") && file.name !in referencedNames) {
                val _ = runCatching { file.delete() }
            }
        }

        fun totalDirBytes(): Long = reportsDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

        var totalBytes = totalDirBytes()
        if (totalBytes <= capBytes) return

        var changed = false

        // 1. Evict oldest non-unacknowledged-crash reports first.
        while (totalBytes > capBytes) {
            val victimIdx = current.indexOfLast { !isUnacknowledgedCrash(it) }
            if (victimIdx < 0) break
            val removed = current.removeAt(victimIdx)
            deleteReportFilesLocked(removed)
            changed = true
            totalBytes = totalDirBytes()
        }

        // 2. Drop oldest .snapshot.jpg attachments before deleting unacknowledged crash metadata.
        while (totalBytes > capBytes) {
            val snapIdx = current.indexOfLast { r ->
                r.snapshotFileName != null || File(reportsDir, "${r.id}.snapshot.jpg").isFile
            }
            if (snapIdx < 0) break
            val target = current[snapIdx]
            val _ = File(reportsDir, "${target.id}.snapshot.jpg").delete()
            target.snapshotFileName?.let { safeName ->
                val snapFile = File(reportsDir, safeName)
                if (snapFile.parentFile?.absolutePath == reportsDir.absolutePath) {
                    val _ = snapFile.delete()
                }
            }
            val updated = target.copy(
                snapshotFileName = null,
                snapshotWidthPx = 0,
                snapshotHeightPx = 0,
                snapshotMimeType = null,
            )
            current[snapIdx] = updated
            writeReportFile(updated, forceSync = forceSync)
            changed = true
            totalBytes = totalDirBytes()
        }

        // 3. Last resort: if still over cap after all snapshots are gone, evict oldest crash reports.
        while (totalBytes > capBytes && current.size > 1) {
            val removed = current.removeAt(current.lastIndex)
            deleteReportFilesLocked(removed)
            changed = true
            totalBytes = totalDirBytes()
        }

        if (changed) {
            _reports.value = current
            val pending = selectPendingCrash(current, preferredId = _pendingCrashPrompt.value?.id ?: prefs.unacknowledgedCrashId)
            publishPendingCrashPromptLocked(pending)
            if (forceSync) {
                prefs.setUnacknowledgedCrashIdSync(pending?.id)
            } else {
                prefs.setUnacknowledgedCrashId(pending?.id)
            }
        }
    }

    private fun ensureLoadedFromDisk() {
        if (diskLoaded.get()) return
        synchronized(diskLoadLock) {
            if (diskLoaded.get()) return
            val _ = reportsDir.mkdirs()
            loadFromDisk()
            diskLoaded.set(true)
        }
    }

    private fun loadFromDisk() {
        diskLoadCount.incrementAndGet()
        cleanupOrphanedUndoStagingDirs()
        val loaded =
            reportsDir
                .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.mapNotNull { f -> runCatching { BugReportFormatter.fromJson(f.readText()) }.getOrNull() }
                ?.sortedByDescending { it.timestampMs }
                .orEmpty()
        synchronized(storeLock) {
            val merged =
                (_reports.value + loaded)
                    .distinctBy { it.id }
                    .sortedByDescending { it.timestampMs }
            _reports.value = merged
            val pending = selectPendingCrash(merged, preferredId = prefs.unacknowledgedCrashId)
            publishPendingCrashPromptLocked(pending)
            prefs.setUnacknowledgedCrashId(pending?.id)
            enforceReportsDirByteCapLocked(forceSync = false)
        }
    }

    private fun selectPendingCrash(
        reports: List<BugReport>,
        preferredId: String?,
    ): BugReport? {
        if (!preferredId.isNullOrBlank()) {
            reports.firstOrNull { it.id == preferredId && isUnacknowledgedCrash(it) }?.let { return it }
        }
        return reports.firstOrNull { isUnacknowledgedCrash(it) }
    }

    private fun isUnacknowledgedCrash(report: BugReport): Boolean = isCrashSeverity(report.severity) &&
        !report.reviewed &&
        report.status != BugReportStatus.DISMISSED &&
        report.status != BugReportStatus.SENT

    private fun isCrashSeverity(s: BugReportSeverity): Boolean = s == BugReportSeverity.FATAL_CRASH || s == BugReportSeverity.NATIVE_OR_ANR

    companion object {
        private const val TAG = "AutoBugReporter"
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
        private const val MAX_STORED_REPORTS = 50
        const val DEFAULT_MAX_REPORTS_DIR_BYTES = 20L * 1024L * 1024L

        /** Keep FileProvider share exports alive for 24 hours before sweeping. */
        const val SHARED_EXPORT_TTL_MS = 24L * 60L * 60L * 1000L

        /** Protect freshly created FileProvider exports from automatic eviction during active sharing. */
        const val SHARED_EXPORT_ACTIVE_GRACE_MS = 10L * 60L * 1000L

        /** Returns the total bytes currently occupied by regular files in `cacheDir/shared`. */
        fun sharedExportsBytesUsed(sharedDir: File): Long {
            if (!sharedDir.isDirectory) return 0L
            var total = 0L
            for (file in sharedDir.listFiles().orEmpty()) {
                if (file.isFile) {
                    total += file.length().coerceAtLeast(0L)
                }
            }
            return total
        }

        /**
         * Deletes files in `cacheDir/shared` older than [maxAgeMs] so FileProvider exports do not
         * accumulate indefinitely while still giving external share targets time to read active URIs.
         */
        fun sweepExpiredSharedExports(
            sharedDir: File,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = SHARED_EXPORT_TTL_MS,
        ): Int {
            if (!sharedDir.isDirectory) return 0
            var deleted = 0
            for (file in sharedDir.listFiles().orEmpty()) {
                if (!file.isFile) continue
                val ageMs = nowMs - file.lastModified()
                if (ageMs > maxAgeMs && runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }

        /**
         * Reclaims up to [bytesToFree] bytes from `cacheDir/shared`: deletes expired exports
         * (`age > [maxAgeMs]`) oldest-first, then deletes remaining exports outside
         * [activeGraceMs] unless [bypassGraceWindow] is true (manual cache clear).
         */
        fun reclaimSharedExports(
            sharedDir: File,
            bytesToFree: Long,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = SHARED_EXPORT_TTL_MS,
            activeGraceMs: Long = SHARED_EXPORT_ACTIVE_GRACE_MS,
            bypassGraceWindow: Boolean = false,
        ): PurgeResult {
            if (bytesToFree <= 0L || !sharedDir.isDirectory) return PurgeResult()
            val files = sharedDir.listFiles()
                .orEmpty()
                .filter { it.isFile }
                .sortedBy { it.lastModified() }
            var filesRemoved = 0
            var bytesFreed = 0L
            val remaining = ArrayList<File>()
            for (file in files) {
                val ageMs = nowMs - file.lastModified()
                if (ageMs > maxAgeMs) {
                    if (bytesFreed < bytesToFree) {
                        val size = file.length().coerceAtLeast(0L)
                        if (runCatching { file.delete() }.getOrDefault(false)) {
                            filesRemoved++
                            bytesFreed += size
                        }
                    }
                } else {
                    val _ = remaining.add(file)
                }
            }
            if (bytesFreed < bytesToFree) {
                for (file in remaining) {
                    if (bytesFreed >= bytesToFree) break
                    val ageMs = nowMs - file.lastModified()
                    if (!bypassGraceWindow && ageMs <= activeGraceMs) continue
                    val size = file.length().coerceAtLeast(0L)
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        filesRemoved++
                        bytesFreed += size
                    }
                }
            }
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        /** Lightweight marker file indicating a previous launch died pre-UI with a synced report. */
        const val PRE_UI_CRASH_MARKER_NAME = ".pre_ui_crash"
        private const val SESSION_CONTEXT_NAME = ".session_context"
        internal const val UNDO_STAGING_DIR_NAME = ".undo_staging"

        /** Bounded wait for the marker-gated pre-init startup flush. */
        const val STARTUP_FLUSH_TIMEOUT_MS = 500L

        /** Repeats of an uploaded fingerprint inside this window do not re-upload. */
        private const val REPEAT_UPLOAD_WINDOW_MS = 6L * 60L * 60L * 1000L
        private const val TEST_UPLOAD_BLOCKED_MESSAGE =
            "Remote bug report upload disabled in test environment."
        const val MAX_EXIT_TRACE_READ_BYTES = 64 * 1024
        const val MAX_EXIT_TRACE_LINES = 120
        const val MAX_EXIT_TRACE_CHARS = 6_000
        const val DEFAULT_ENDPOINT = BugReportFormatter.DEFAULT_ENDPOINT

        /**
         * Reads a bounded, redacted slice of [ApplicationExitInfo.getTraceInputStream].
         *
         * Handles both plain-text traces (ANRs, Java crashes, plain-text tombstones) and Android 12+
         * binary protobuf tombstones (`REASON_CRASH_NATIVE`) without allocating unbounded memory or
         * emitting raw binary garbage.
         */
        fun extractBoundedExitTrace(
            inputStream: InputStream?,
            maxReadBytes: Int = MAX_EXIT_TRACE_READ_BYTES,
            maxLines: Int = MAX_EXIT_TRACE_LINES,
            maxChars: Int = MAX_EXIT_TRACE_CHARS,
        ): ExtractedExitTrace {
            if (inputStream == null) {
                return ExtractedExitTrace(text = "", source = "unavailable")
            }
            val safeMaxReadBytes = maxReadBytes.coerceAtLeast(256)
            val safeMaxLines = maxLines.coerceAtLeast(1)
            val safeMaxChars = maxChars.coerceAtLeast(128)
            var truncatedByBytes = false
            val rawBytes =
                inputStream.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var remaining = safeMaxReadBytes
                    while (remaining > 0) {
                        val read = stream.read(buf, 0, minOf(buf.size, remaining))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        remaining -= read
                    }
                    if (remaining == 0 && stream.read() != -1) {
                        truncatedByBytes = true
                    }
                    out.toByteArray()
                }
            if (rawBytes.isEmpty()) {
                return ExtractedExitTrace(text = "", source = "empty")
            }
            if (isLikelyBinaryTrace(rawBytes)) {
                val extractedStrings = extractPrintableTombstoneStrings(rawBytes, maxLines = safeMaxLines)
                if (extractedStrings.isEmpty()) {
                    return ExtractedExitTrace(
                        text = "[Binary tombstone trace (${rawBytes.size} bytes read; no printable diagnostic strings extracted)]",
                        source = "binary_tombstone",
                    )
                }
                val combined =
                    buildString {
                        appendLine("[Extracted printable strings from binary tombstone trace]")
                        for (line in extractedStrings) {
                            appendLine(line)
                        }
                        if (truncatedByBytes) {
                            append("... (trace truncated)")
                        }
                    }.trim()
                val sanitized = BugReportSanitizer.sanitize(combined)
                val bounded =
                    if (sanitized.length > safeMaxChars) {
                        sanitized.take(safeMaxChars - 22).trimEnd() + "\n... (trace truncated)"
                    } else {
                        sanitized
                    }
                return ExtractedExitTrace(text = bounded, source = "binary_tombstone")
            }
            val decoded =
                rawBytes
                    .toString(Charsets.UTF_8)
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
            val allLines =
                decoded
                    .lineSequence()
                    .map { line ->
                        line.filter { ch -> ch == '\t' || ch.code >= 0x20 }.trimEnd()
                    }.filter { it.isNotBlank() }
                    .toList()
            val truncatedByLines = allLines.size > safeMaxLines
            val selected = allLines.take(safeMaxLines)
            val joined =
                buildString {
                    for (line in selected) {
                        appendLine(line)
                    }
                    if (truncatedByBytes || truncatedByLines) {
                        append("... (trace truncated)")
                    }
                }.trim()
            val sanitized = BugReportSanitizer.sanitize(joined)
            val bounded =
                if (sanitized.length > safeMaxChars) {
                    sanitized.take(safeMaxChars - 22).trimEnd() + "\n... (trace truncated)"
                } else {
                    sanitized
                }
            return ExtractedExitTrace(text = bounded, source = "text")
        }

        private fun isLikelyBinaryTrace(bytes: ByteArray): Boolean {
            val sampleLen = minOf(bytes.size, 4096)
            var controlCount = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) return true
                if ((b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D) || b == 0x7F) {
                    controlCount++
                }
            }
            return controlCount * 10 > sampleLen
        }

        private fun extractPrintableTombstoneStrings(
            bytes: ByteArray,
            maxLines: Int,
        ): List<String> {
            val results = ArrayList<String>(minOf(maxLines, 64))
            val seen = HashSet<String>()
            val current = StringBuilder()
            fun flush() {
                if (current.length >= 4) {
                    val token = current.toString().trim()
                    if (token.length >= 4 && token.any { it.isLetterOrDigit() } && seen.add(token)) {
                        results.add(token.take(240))
                    }
                }
                current.setLength(0)
            }
            for (raw in bytes) {
                val b = raw.toInt() and 0xFF
                if (b in 0x20..0x7E) {
                    current.append(b.toChar())
                } else {
                    flush()
                    if (results.size >= maxLines) break
                }
            }
            if (results.size < maxLines) {
                flush()
            }
            return results
        }

        @SuppressLint("InlinedApi")
        fun exitReasonName(reason: Int): String = when (reason) {
            ApplicationExitInfo.REASON_CRASH -> "REASON_CRASH"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
            ApplicationExitInfo.REASON_ANR -> "REASON_ANR"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
            else -> "REASON_$reason"
        }

        fun posixSignalName(status: Int): String? = when (status) {
            4 -> "SIGILL"
            5 -> "SIGTRAP"
            6 -> "SIGABRT"
            7 -> "SIGBUS"
            8 -> "SIGFPE"
            9 -> "SIGKILL"
            11 -> "SIGSEGV"
            15 -> "SIGTERM"
            31 -> "SIGSYS"
            else -> null
        }

        fun processImportanceName(importance: Int): String = when (importance) {
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "IMPORTANCE_FOREGROUND"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "IMPORTANCE_FOREGROUND_SERVICE"
            130 -> "IMPORTANCE_PERCEPTIBLE_PRE_26"
            150 -> "IMPORTANCE_TOP_SLEEPING_PRE_28"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "IMPORTANCE_VISIBLE"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "IMPORTANCE_PERCEPTIBLE"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "IMPORTANCE_SERVICE"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING -> "IMPORTANCE_TOP_SLEEPING"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_CANT_SAVE_STATE -> "IMPORTANCE_CANT_SAVE_STATE"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "IMPORTANCE_CACHED"
            ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "IMPORTANCE_GONE"
            0 -> "UNKNOWN"
            else -> "IMPORTANCE_$importance"
        }

        @SuppressLint("InlinedApi")
        fun formatHistoricalExitMessage(
            info: HistoricalExitRecord,
            reasonLabel: String,
        ): String {
            val cleanDesc =
                info.description
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { BugReportSanitizer.sanitize(it) }
            val statusPart =
                if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    val sigName = posixSignalName(info.status)
                    if (sigName != null) "${info.status} ($sigName)" else "${info.status}"
                } else {
                    "${info.status}"
                }
            val tracePart =
                when {
                    info.traceSource.isNotBlank() -> info.traceSource
                    info.traceText.isNotBlank() -> "present"
                    else -> "unavailable"
                }
            val metaParts =
                buildList {
                    add("reason=${exitReasonName(info.reason)}(${info.reason})")
                    add("status=$statusPart")
                    if (info.importance > 0) {
                        add("importance=${processImportanceName(info.importance)}(${info.importance})")
                    }
                    if (info.pid > 0) add("pid=${info.pid}")
                    if (info.pssKb > 0L) add("pss=${info.pssKb}KB")
                    if (info.rssKb > 0L) add("rss=${info.rssKb}KB")
                    if (info.timestampMs > 0L) {
                        add("exitTime=${Instant.ofEpochMilli(info.timestampMs)}")
                    }
                    add("trace=$tracePart")
                }.joinToString(", ")
            val lead = cleanDesc ?: "Process terminated by Android ($reasonLabel)"
            return "$lead | ApplicationExitInfo: $metaParts"
        }

        @SuppressLint("InlinedApi")
        fun formatHistoricalExitStackTrace(info: HistoricalExitRecord): String {
            val cleanTrace = BugReportSanitizer.sanitize(info.traceText).trim()
            if (cleanTrace.isNotEmpty()) {
                return cleanTrace.take(MAX_EXIT_TRACE_CHARS)
            }
            val statusPart =
                if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    val sigName = posixSignalName(info.status)
                    if (sigName != null) "${info.status} ($sigName)" else "${info.status}"
                } else {
                    "${info.status}"
                }
            val traceState = info.traceSource.ifBlank { "unavailable" }
            return buildString {
                appendLine("ApplicationExitInfo (traceInputStream: $traceState):")
                appendLine("  reason: ${exitReasonName(info.reason)} (${info.reason})")
                appendLine("  status: $statusPart")
                if (info.importance > 0) {
                    appendLine("  importance: ${processImportanceName(info.importance)} (${info.importance})")
                }
                appendLine("  process: ${BugReportSanitizer.sanitize(info.processName)}")
                if (info.pid > 0) appendLine("  pid: ${info.pid}")
                if (info.pssKb > 0L) appendLine("  pss: ${info.pssKb} KB")
                if (info.rssKb > 0L) appendLine("  rss: ${info.rssKb} KB")
                val desc = info.description?.trim()?.takeIf { it.isNotEmpty() }
                if (desc != null) {
                    appendLine("  description: ${BugReportSanitizer.sanitize(desc)}")
                }
                if (info.timestampMs > 0L) {
                    appendLine("  exitTime: ${Instant.ofEpochMilli(info.timestampMs)}")
                }
            }.trim()
        }

        fun isRunningInTestEnvironment(): Boolean {
            if (Build.VERSION.SDK_INT == 0) return true
            if (Build.FINGERPRINT?.equals("robolectric", ignoreCase = true) == true) return true
            if (System.getProperty("org.gradle.test.worker") != null) return true
            if (isClassPresent("org.junit.Test") || isClassPresent("org.junit.jupiter.api.Test")) return true
            return false
        }

        private fun isClassPresent(className: String): Boolean = runCatching { Class.forName(className, false, AutoBugReporter::class.java.classLoader) }.isSuccess

        private const val UPLOAD_TIMEOUT_SECONDS: Long = 10L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun isValidEndpoint(
            raw: String,
            endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        ): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
            val uri = runCatching { EndpointPolicy.parseHttpUri(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
            val schemeAllowed = when (scheme) {
                "https" -> host.contains('.') || host.startsWith("[") || (endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host))
                "http" -> endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host)
                else -> false
            }
            if (!schemeAllowed) return false
            return runCatching { endpointPolicy.validateHostLiteral(host) }.isSuccess
        }

        private data class NormalizedEndpoint(
            val scheme: String,
            val host: String,
            val port: Int,
            val path: String,
            val query: String?,
        )

        private fun normalizeEndpointUri(raw: String): NormalizedEndpoint? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val uri = runCatching { URI(trimmed).normalize() }.getOrNull() ?: return null
            if (uri.userInfo != null) return null
            val scheme = uri.scheme?.lowercase() ?: return null
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            val port =
                when {
                    uri.port != -1 -> uri.port
                    scheme == "https" -> 443
                    scheme == "http" -> 80
                    else -> return null
                }
            val path =
                (uri.rawPath ?: "").ifEmpty { "/" }.let {
                    if (it.length > 1) it.trimEnd('/') else it
                }
            return NormalizedEndpoint(
                scheme = scheme,
                host = host,
                port = port,
                path = path,
                query = uri.rawQuery,
            )
        }

        fun isDefaultEndpoint(raw: String): Boolean {
            val target = normalizeEndpointUri(raw) ?: return false
            val defaultTarget = normalizeEndpointUri(DEFAULT_ENDPOINT) ?: return false
            return target == defaultTarget
        }

        private fun isLoopbackEndpoint(raw: String): Boolean {
            val host = runCatching { URI(raw.trim()).host?.lowercase() }.getOrNull() ?: return false
            return EndpointPolicy.isLoopbackHost(host)
        }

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
