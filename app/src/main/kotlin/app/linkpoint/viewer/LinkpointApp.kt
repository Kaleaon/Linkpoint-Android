package app.linkpoint.viewer

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.tracing.Trace
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.classifyDeviceTier
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.CoreTrace
import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.diagnostics.TraceBridge
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.world.DeviceCapabilityProbe
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.NativeJ2kDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Three-tier Android memory pressure model mapped from `ComponentCallbacks2.onTrimMemory`
 * and `onLowMemory`. Defined in `core` so [app.linkpoint.core.ViewerSession] and app caches
 * share a single trim signal.
 */
typealias MemoryTrimTier = app.linkpoint.core.MemoryTrimTier

/**
 * Pure-Kotlin mapping from Android's `ComponentCallbacks2.onTrimMemory` level to [MemoryTrimTier].
 * Numeric literals 5/10/15 cover foreground `TRIM_MEMORY_RUNNING_MODERATE/LOW/CRITICAL` on API < 34
 * without referencing deprecated constants; `TRIM_MEMORY_UI_HIDDEN` / `TRIM_MEMORY_BACKGROUND` handle API 34+.
 * On [DeviceTier.CONSTRAINED] devices, `TRIM_MEMORY_UI_HIDDEN` escalates to [MemoryTrimTier.AGGRESSIVE]
 * while preserving [MemoryTrimTier.NORMAL] on [DeviceTier.STANDARD] and [DeviceTier.HIGH_END] tiers.
 */
open class LinkpointApp : Application() {
    lateinit var bugReporter: AutoBugReporter
        private set

    private val hostLock = Any()

    @Volatile
    private var _host: ViewerHost? = null

    private lateinit var appPrefs: Prefs

    private val appIoScope = CoroutineScope(SupervisorJob())

    @Volatile
    internal var localeRefreshDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val localeRefreshLock = Any()
    private var pendingLocaleRefreshContext: Context? = null
    private var localeRefreshJob: Job? = null

    /**
     * Non-initializing accessor for opportunistic background callers (widgets, Quick Settings tiles,
     * broadcast receivers, locale refresh) so they never force heavy 3D viewer initialization.
     */
    val hostOrNull: ViewerHost?
        get() = _host

    /**
     * Thread-safe lazily initialized [ViewerHost]. First access loads [NativeJ2kDecoder],
     * constructs [ViewerHost], and installs the Coil image loader exactly once.
     */
    val host: ViewerHost
        get() = _host ?: ensureHostInitialized()

    @Volatile
    internal var lastObservedLocaleTag: String? = null
        private set

    @Volatile
    var deviceHardwareProfile: DeviceHardwareProfile = DeviceHardwareProfile()
        private set

    @Volatile
    var deviceTier: DeviceTier = DeviceTier.STANDARD
        private set

    @Volatile
    var deviceTierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD
        private set

    @Volatile
    var isFilamentInitialized: Boolean = false
        private set

    @Volatile
    var filamentInitError: Throwable? = null
        private set

    override fun onCreate() {
        super.onCreate()
        app.linkpoint.viewer.world.AppWorldHostBridge.installIfNeeded()
        app.linkpoint.viewer.data.AppViewerDataHostBridge.installIfNeeded()
        app.linkpoint.viewer.mediaaudio.AppMediaAudioHostBridge.install()
        app.linkpoint.viewer.host.AppViewerHostBridge.installIfNeeded()
        CoreTrace.bridge = object : TraceBridge {
            override fun isEnabled(): Boolean = Trace.isEnabled()

            @SuppressLint("UnclosedTrace")
            override fun beginSection(label: String) = Trace.beginSection(label)

            override fun endSection() = Trace.endSection()
        }
        DiagnosticsTrace.isEnabled = { Trace.isEnabled() }
        DiagnosticsTrace.beginSection = { label -> Trace.beginSection(label) }
        DiagnosticsTrace.endSection = { Trace.endSection() }
        val hardwareProfile = probeDeviceHardwareProfile()
        val resolvedTier = classifyDeviceTier(hardwareProfile)
        val tierDefaults = DeviceTierDefaults.forTier(resolvedTier)
        deviceHardwareProfile = hardwareProfile
        deviceTier = resolvedTier
        deviceTierDefaults = tierDefaults
        val prefs = createPrefs(tierDefaults)
        appPrefs = prefs
        val _ = appIoScope.launch(Dispatchers.IO) {
            val _ = runCatching { prefs.migrateLegacyBlobsToFiles() }
        }
        var shouldEnqueueStartupLocaleRefresh = false
        val initialLocaleTag = AppLocaleController.readInitialTag(
            context = this,
            prefs = prefs,
            onImmediateRefreshRequired = { shouldEnqueueStartupLocaleRefresh = true },
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && initialLocaleTag.isNotEmpty()) {
            Locale.setDefault(AppLanguages.toLocale(initialLocaleTag))
        }
        // Install automatic crash/ANR/error capture before native graphics initialization.
        bugReporter = AutoBugReporter(this, prefs)
        // Only run the bounded blocking flush if a previous launch recorded a pre-UI
        // startup crash marker (issue #577); normal cold starts perform zero synchronous
        // disk scans or thread joins on the main thread.
        if (File(filesDir, "bug_reports/${AutoBugReporter.PRE_UI_CRASH_MARKER_NAME}").exists()) {
            bugReporter.flushPendingReportsBlocking()
        }
        NativeGraphicsLoader.registerAppInitializer { initNativeGraphics() }
        lastObservedLocaleTag = LocalizedContextProvider.activeLocaleTag(this)
        if (shouldEnqueueStartupLocaleRefresh) {
            enqueueLocaleRefresh(AppLocaleController.createTargetLocaleContext(this, initialLocaleTag))
        }
    }

    private fun ensureHostInitialized(): ViewerHost = synchronized(hostLock) {
        _host?.let { return it }
        val prefs = if (::appPrefs.isInitialized) appPrefs else createPrefs(deviceTierDefaults)
        val _ = installNativeJ2kDecoder()
        val created = try {
            ViewerHost(
                app = this,
                prefs = prefs,
                bugReporter = bugReporter,
                freeSpaceProviderOverride = freeSpaceProviderOverride(),
            )
        } catch (t: Throwable) {
            // The app cannot run without the host, but persist the failure
            // synchronously first so the next launch's blocking flush can send
            // it even if construction throws on every start (issue #577).
            val _ = bugReporter.captureException(
                throwable = t,
                severity = BugReportSeverity.FATAL_CRASH,
                title = "ViewerHost init failed",
                syncToDisk = true,
            )
            bugReporter.markPreUiCrash()
            throw t
        }
        bugReporter.activateInteractiveSession()
        try {
            created.streamingCache.installCoilImageLoader()
        } catch (t: Throwable) {
            val _ = bugReporter.captureException(
                throwable = t,
                title = "Coil image loader init failed",
            )
        }
        onHostCreated(created)
        _host = created
        app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator.registerActiveHost(created)
        created
    }

    protected open fun createPrefs(tierDefaults: DeviceTierDefaults): Prefs = Prefs(this, tierDefaults)

    /**
     * Hook invoked immediately after [ViewerHost] is created in [ensureHostInitialized].
     * Overridable in tests to configure test-specific dispatchers without changing production defaults.
     */
    protected open fun onHostCreated(host: ViewerHost) {}

    /**
     * Installs native JPEG 2000 decoding (`liblinkpoint_j2k.so`) on first [ViewerHost] creation.
     * Overridable in tests to verify lazy initialization without loading native libraries.
     */
    protected open fun installNativeJ2kDecoder(): Boolean = NativeJ2kDecoder.installIfAvailable()

    /**
     * Probes hardware RAM, heap class, and performance class once during startup.
     * Overridable in tests to verify tier-dependent initialization without mutating host JVM heap.
     */
    protected open fun probeDeviceHardwareProfile(): DeviceHardwareProfile = DeviceCapabilityProbe.probeHardwareProfile(this)

    /**
     * Optional override for free-disk-space probing passed into [ViewerHost].
     * Production returns `null` (using Android `StorageManager`/`StatFs`); Robolectric tests may
     * return a deterministic value so host `/tmp` capacity never spuriously triggers `LOW_DISK_SPACE`.
     */
    protected open fun freeSpaceProviderOverride(): ((File) -> Long)? = null

    internal fun updateRuntimeDeviceTier(
        profile: DeviceHardwareProfile,
        tier: DeviceTier,
    ) {
        deviceHardwareProfile = profile
        deviceTier = tier
        deviceTierDefaults = DeviceTierDefaults.forTier(tier)
    }

    /**
     * Loads native Filament library on first 3D entry (invoked lazily via [NativeGraphicsLoader]).
     * `filamat-android` (`MobileMaterialCompiler.ensureInitialized()`) remains separately lazy and
     * runs only when runtime `.mat` compilation occurs.
     * Overridden as a no-op by Robolectric JVM tests where Android `.so` libraries are absent.
     */
    protected open fun initNativeGraphics() {
        val filamentError = NativeGraphicsLoader.initializeFilament(
            onFilamentFailure = { error ->
                val _ = bugReporter.captureException(
                    throwable = error,
                    severity = BugReportSeverity.RENDERER_ERROR,
                    title = "Filament native init failed",
                    syncToDisk = true,
                )
                bugReporter.markPreUiCrash()
            },
        )
        isFilamentInitialized = filamentError == null
        filamentInitError = filamentError
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val prefs = if (::appPrefs.isInitialized) appPrefs else Prefs(this, deviceTierDefaults)
        val syncedTag = AppLocaleController.syncFromPlatform(this, prefs)
        hostOrNull?.syncAppLanguageTagFromPlatform(syncedTag)
        val baseRefreshContext = if (!newConfig.locales.isEmpty && newConfig.locales != resources.configuration.locales) {
            createConfigurationContext(newConfig)
        } else {
            this
        }
        val refreshContext = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            AppLocaleController.createTargetLocaleContext(baseRefreshContext, syncedTag)
        } else {
            baseRefreshContext
        }
        val currentTag = LocalizedContextProvider.activeLocaleTag(refreshContext)
        val pendingRefresh = AppLocaleController.consumePendingConfigRefresh()
        if (pendingRefresh || currentTag != lastObservedLocaleTag) {
            lastObservedLocaleTag = currentTag
            enqueueLocaleRefresh(refreshContext)
        }
    }

    internal fun enqueueLocaleRefresh(refreshContext: Context) {
        val jobToStart: Job? = synchronized(localeRefreshLock) {
            pendingLocaleRefreshContext = refreshContext
            val existing = localeRefreshJob
            if (existing != null && existing.isActive) {
                null
            } else {
                val next = appIoScope.launch(localeRefreshDispatcher, CoroutineStart.LAZY) {
                    while (true) {
                        val targetContext = synchronized(localeRefreshLock) {
                            val ctx = pendingLocaleRefreshContext
                            if (ctx == null) {
                                localeRefreshJob = null
                            } else {
                                pendingLocaleRefreshContext = null
                            }
                            ctx
                        } ?: break
                        try {
                            LocaleRefreshCoordinator.refresh(targetContext)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            if (::bugReporter.isInitialized) {
                                val _ = bugReporter.captureException(
                                    throwable = t,
                                    title = "Locale configuration refresh failed",
                                )
                            }
                        }
                    }
                }
                localeRefreshJob = next
                next
            }
        }
        val _ = jobToStart?.start()
    }

    internal suspend fun awaitPendingLocaleRefreshForTesting() {
        while (true) {
            val current = synchronized(localeRefreshLock) { localeRefreshJob } ?: return
            current.join()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val tier = mapTrimMemoryLevel(level, deviceTier) ?: return
        val initializedHost = hostOrNull
        if (initializedHost != null) {
            initializedHost.trimMemory(tier)
        } else {
            if (::appPrefs.isInitialized) {
                appPrefs.evictBlobMemoryCache()
            }
            if (::bugReporter.isInitialized) {
                bugReporter.trimMemory(tier)
            }
        }
        LocalGridRuntime.trimMemory(tier)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        val initializedHost = hostOrNull
        if (initializedHost != null) {
            initializedHost.trimMemory(MemoryTrimTier.AGGRESSIVE)
        } else {
            if (::appPrefs.isInitialized) {
                appPrefs.evictBlobMemoryCache()
            }
            if (::bugReporter.isInitialized) {
                bugReporter.trimMemory(MemoryTrimTier.AGGRESSIVE)
            }
        }
        LocalGridRuntime.trimMemory(MemoryTrimTier.AGGRESSIVE)
    }
}
