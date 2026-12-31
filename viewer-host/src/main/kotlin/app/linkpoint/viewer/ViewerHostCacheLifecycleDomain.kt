package app.linkpoint.viewer

import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheLocationChangeResult
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.ProxyReachabilityTester
import app.linkpoint.core.net.ProxyTestResult
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface ViewerHostCacheLifecycleDomain {
    val cellularDataBudgetMb: MutableStateFlow<Int>
    val cellularBudgetWarningActive: StateFlow<Boolean>
    val cellularHourlyDataBudgetMb: MutableStateFlow<Int>
    val cellularHourlyBudgetWarningActive: StateFlow<Boolean>
    val cellularThermalCoordinationEnabled: MutableStateFlow<Boolean>
    val proxyConfig: StateFlow<ProxyConfig>
    fun updateProxyConfig(config: ProxyConfig): ProxyConfig
    suspend fun applyProxyConfig(config: ProxyConfig): ProxyApplyResult
    suspend fun testProxyConfig(config: ProxyConfig): ProxyTestResult
    fun publishCacheOverview(overview: CacheOverview)
    val cacheAutoPurgeEnabled: MutableStateFlow<Boolean>
    val cacheMinFreeDiskMb: MutableStateFlow<Int>
    val assetCacheClearGeneration: StateFlow<Long>
    val cachedFavoritesRevision: MutableStateFlow<Long>
    val batterySaverEnabled: MutableStateFlow<Boolean>
    val maxBandwidthKbps: MutableStateFlow<Int>
    val powerAndWifiLocks: PowerAndWifiLockManager
    var lastCacheOverviewRefreshJob: kotlinx.coroutines.Job?
    fun setCacheOverviewForTest(overview: CacheOverview)
    fun refreshCacheOverview()
    fun setCacheLocationExternal(external: Boolean)
    suspend fun applyCacheLocationLocked(
        requestedExternal: Boolean,
        updateOverview: Boolean = true,
    ): CacheLocationChangeResult
    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean)
    fun clearCacheBucket(bucket: CacheBucket)
    fun clearAllCaches()
    fun clearCachesAndRelog(clearAllGrids: Boolean, targetGridKey: String? = null)
    fun setCacheAutoPurgeEnabled(enabled: Boolean)
    fun setCacheMinFreeDiskMb(minFreeMb: Int)
    fun setBatterySaverEnabled(on: Boolean)
    fun setMaxBandwidthKbps(kbps: Int)
    fun setCellularDataSaverMode(mode: CellularDataSaverMode)
    fun setCellularDataBudgetMb(budgetMb: Int)
    fun setCellularHourlyDataBudgetMb(budgetMb: Int)
    fun setCellularThermalCoordinationEnabled(enabled: Boolean)
    fun refreshMeteredTrafficSample()
}

internal class ViewerHostCacheLifecycleDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostCacheLifecycleDomain {
    private val host: ViewerHost get() = runtime.host
    private val app get() = runtime.app
    private val bugReporter get() = runtime.bugReporter
    private val cacheOverview get() = runtime.cacheOverview
    private val cacheOverviewLock get() = runtime.cacheOverviewLock
    private val cacheTopologyEpoch get() = runtime.cacheTopologyEpoch
    private val caches get() = runtime.caches
    private val cellularDataSaverMode get() = runtime.cellularDataSaverMode
    private val displayPowerMonitor get() = runtime.displayPowerMonitor
    private val gridCacheMutex get() = runtime.gridCacheMutex
    private val hapticsController get() = runtime.hapticsController
    private val meteredSessionBytes get() = runtime.meteredSessionBytes
    private val meteredTrafficTracker get() = runtime.meteredTrafficTracker
    private val networkMonitor get() = runtime.networkMonitor
    private val prefs get() = runtime.prefs
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    private val webViewStorage get() = runtime.webViewStorage

    /** Optional per-session metered MB budget warning threshold (`0` disables budget warnings). */
    override val cellularDataBudgetMb = MutableStateFlow(prefs.cellularDataBudgetMb)

    internal val _cellularBudgetWarningActive = MutableStateFlow(false)

    /** True when [meteredSessionBytes] meets or exceeds the configured [cellularDataBudgetMb] limit. */
    override val cellularBudgetWarningActive: StateFlow<Boolean> = _cellularBudgetWarningActive.asStateFlow()

    /** Optional hourly metered burn-rate target in MB/hr (`0` disables hourly target warnings). */
    override val cellularHourlyDataBudgetMb = MutableStateFlow(prefs.cellularHourlyDataBudgetMb)

    internal val _cellularHourlyBudgetWarningActive = MutableStateFlow(false)

    /** True when the rolling hourly burn rate meets or exceeds [cellularHourlyDataBudgetMb]. */
    override val cellularHourlyBudgetWarningActive: StateFlow<Boolean> =
        _cellularHourlyBudgetWarningActive.asStateFlow()

    /** Opt-in thermal-linked preset step-down under sustained thermal pressure or GPU overload. */
    override val cellularThermalCoordinationEnabled = MutableStateFlow(prefs.cellularThermalCoordinationEnabled)

    internal val _proxyConfig = MutableStateFlow(prefs.loadProxyConfig())

    override val proxyConfig: StateFlow<ProxyConfig> = _proxyConfig.asStateFlow()

    private val proxyTransportRebindCoordinator by lazy { with(host) { createProxyTransportRebindCoordinator(this) } }

    internal fun commitProxyConfig(config: ProxyConfig): Pair<ProxyConfig, ProxyConfig> {
        with(host) {
            val previous = _proxyConfig.value
            val saved = prefs.saveProxyConfig(config)
            _proxyConfig.value = saved
            evictAllHttpIdleConnections()
            return previous to saved
        }
    }

    override fun updateProxyConfig(config: ProxyConfig): ProxyConfig = with(host) {
        proxyTransportRebindCoordinator.updateProxyConfig(config)
    }

    override suspend fun applyProxyConfig(config: ProxyConfig): ProxyApplyResult = with(host) {
        proxyTransportRebindCoordinator.applyProxyConfig(config)
    }

    override suspend fun testProxyConfig(config: ProxyConfig): ProxyTestResult = with(host) {
        withContext(Dispatchers.IO) {
            ProxyReachabilityTester.testProxy(config)
        }
    }

    internal fun advanceCacheTopologyEpoch(): Long = with(host) {
        synchronized(cacheOverviewLock) {
            cacheTopologyEpoch.incrementAndGet()
        }
    }

    override fun publishCacheOverview(overview: CacheOverview) {
        with(host) {
            synchronized(cacheOverviewLock) {
                cacheOverview.value = overview
            }
        }
    }

    /** Localized cache-bucket name for cache-operation messages. */
    internal fun cacheBucketLabel(bucket: CacheBucket): String = with(host) {
        cacheOperationMessage(
            when (bucket) {
                CacheBucket.SOUNDS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_SOUNDS)
                CacheBucket.TEXTURES -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_TEXTURES)
                CacheBucket.MESHES_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_MESHES_ASSETS)
                CacheBucket.GLTF_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_GLTF_ASSETS)
                CacheBucket.DOWNLOADS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_DOWNLOADS)
                CacheBucket.STREAMING -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_STREAMING)
            },
        )
    }

    override val cacheAutoPurgeEnabled = MutableStateFlow(prefs.cacheAutoPurgeEnabled)

    override val cacheMinFreeDiskMb = MutableStateFlow(prefs.cacheMinFreeDiskMb)

    internal val _assetCacheClearGeneration = MutableStateFlow(0L)

    /** Monotonic counter incremented on active-grid asset cache clears and texture/mesh/glTF bucket clears. */
    override val assetCacheClearGeneration: StateFlow<Long> = _assetCacheClearGeneration.asStateFlow()

    /** Monotonic revision bumped whenever per-account cached favorites are updated or cleared. */
    override val cachedFavoritesRevision = MutableStateFlow(0L)

    /** Battery Saver mode: reduces 3D render resolution and caps framerate to 30 FPS. */
    override val batterySaverEnabled = MutableStateFlow(prefs.batterySaverEnabled)

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`, default `1500`). */
    override val maxBandwidthKbps = MutableStateFlow(prefs.maxBandwidthKbps)

    /** Manages scoped Wi-Fi and bounded-timeout partial wake locks for session resilience. */
    override val powerAndWifiLocks: PowerAndWifiLockManager = PowerAndWifiLockManager.create(app)

    internal fun syncPowerWifiLock(
        state: ConnectionState,
        keepWifi: Boolean,
        primaryAgentPaused: Boolean,
        voiceContinuityActive: Boolean,
        loginInProgress: Boolean,
        autoReconnectActive: Boolean,
        companionState: ConnectionState,
        companionsAllPaused: Boolean,
    ) {
        with(host) {
            val sessionActive = isEffectiveSessionActive(
                connectionState = state,
                loginInProgress = loginInProgress,
                autoReconnectActive = autoReconnectActive,
                companionState = companionState,
            )
            val effectiveAgentPaused = isEffectiveAgentPaused(
                primaryState = state,
                primaryAgentPaused = primaryAgentPaused,
                companionState = companionState,
                companionsAllPaused = companionsAllPaused,
            )
            val reconnectActive = state == ConnectionState.CONNECTING ||
                state == ConnectionState.RECONNECTING ||
                loginInProgress ||
                autoReconnectActive ||
                companionState == ConnectionState.CONNECTING ||
                companionState == ConnectionState.RECONNECTING
            powerAndWifiLocks.syncWifiLock(
                keepWifiOn = keepWifi,
                sessionActive = sessionActive,
                agentPaused = effectiveAgentPaused,
                voiceContinuityActive = voiceContinuityActive,
                reconnectActive = reconnectActive,
            )
        }
    }

    private val cacheOverviewRefreshGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    override var lastCacheOverviewRefreshJob: kotlinx.coroutines.Job? = null

    override fun setCacheOverviewForTest(overview: CacheOverview) {
        with(host) {
            cacheOverviewRefreshGeneration.incrementAndGet()
            lastCacheOverviewRefreshJob?.cancel()
            cacheOverview.value = overview
        }
    }

    override fun refreshCacheOverview() {
        with(host) {
            val generation = cacheOverviewRefreshGeneration.incrementAndGet()
            lastCacheOverviewRefreshJob?.cancel()
            val job = scope.launch(Dispatchers.IO) {
                gridCacheMutex.withLock {
                    val _ = webViewStorage.refreshStorageSnapshot()
                    val _ = chatTranslationController.refreshStorageSnapshot()
                    val snapshot = caches.overview()
                    if (cacheOverviewRefreshGeneration.get() == generation) {
                        cacheOverview.value = snapshot
                    }
                }
            }
            lastCacheOverviewRefreshJob = job
            trackGridCacheJob(job)
        }
    }

    override fun setCacheLocationExternal(external: Boolean) = with(host) {
        setCacheLocationExternalImpl(external)
    }

    override suspend fun applyCacheLocationLocked(
        requestedExternal: Boolean,
        updateOverview: Boolean,
    ): CacheLocationChangeResult = with(host) {
        applyCacheLocationLockedImpl(requestedExternal, updateOverview)
    }

    override fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) = with(host) {
        setCacheBucketEnabledImpl(bucket, enabled)
    }

    override fun clearCacheBucket(bucket: CacheBucket) = with(host) {
        clearCacheBucketImpl(bucket)
    }

    /** Clear all cache buckets and ephemeral session caches for the currently active grid only, leaving other grids intact. */
    override fun clearAllCaches() = with(host) {
        clearAllCachesImpl()
    }

    override fun clearCachesAndRelog(clearAllGrids: Boolean, targetGridKey: String?) = with(host) {
        clearCachesAndRelogImpl(clearAllGrids = clearAllGrids, targetGridKey = targetGridKey)
    }

    override fun setCacheAutoPurgeEnabled(enabled: Boolean) = with(host) {
        setCacheAutoPurgeEnabledImpl(enabled)
    }

    override fun setCacheMinFreeDiskMb(minFreeMb: Int) = with(host) {
        setCacheMinFreeDiskMbImpl(minFreeMb)
    }

    override fun setBatterySaverEnabled(on: Boolean) {
        with(host) {
            prefs.batterySaverEnabled = on
            batterySaverEnabled.value = on
            displayPowerMonitor.updateAppBatterySaver(on)
            hapticsController.onBatterySaverChanged(on)
            session.setBatterySaverEnabled(on)
        }
    }

    override fun setMaxBandwidthKbps(kbps: Int) {
        with(host) {
            prefs.maxBandwidthKbps = kbps
            val applied = prefs.maxBandwidthKbps
            maxBandwidthKbps.value = applied
            session.setMaxBandwidthKbps(applied)
        }
    }

    override fun setCellularDataSaverMode(mode: CellularDataSaverMode) {
        with(host) {
            prefs.cellularDataSaverModeKey = mode.key
            cellularDataSaverMode.value = mode
            syncCellularDataSaverRuntime()
        }
    }

    override fun setCellularDataBudgetMb(budgetMb: Int) {
        with(host) {
            val clamped = CellularDataSaverPolicy.clampBudgetMb(budgetMb)
            prefs.cellularDataBudgetMb = clamped
            cellularDataBudgetMb.value = clamped
            val snapshot = meteredTrafficTracker.recomputeForecast(
                sessionBudgetMb = clamped,
                hourlyBudgetMb = cellularHourlyDataBudgetMb.value,
            )
            _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                meteredSessionBytes = snapshot.sessionBytes,
                budgetMb = clamped,
            )
            _cellularHourlyBudgetWarningActive.value = snapshot.forecast.projectedHourlyExceedsTarget
        }
    }

    override fun setCellularHourlyDataBudgetMb(budgetMb: Int) {
        with(host) {
            val clamped = CellularDataSaverPolicy.clampHourlyBudgetMb(budgetMb)
            prefs.cellularHourlyDataBudgetMb = clamped
            cellularHourlyDataBudgetMb.value = clamped
            val snapshot = meteredTrafficTracker.recomputeForecast(
                sessionBudgetMb = cellularDataBudgetMb.value,
                hourlyBudgetMb = clamped,
            )
            _cellularHourlyBudgetWarningActive.value = snapshot.forecast.projectedHourlyExceedsTarget
        }
    }

    override fun setCellularThermalCoordinationEnabled(enabled: Boolean) {
        with(host) {
            prefs.cellularThermalCoordinationEnabled = enabled
            cellularThermalCoordinationEnabled.value = enabled
            syncCellularDataSaverRuntime()
        }
    }

    /** Samples Android UID [TrafficStats] and subsystem counters on demand (e.g. when Settings opens). */
    override fun refreshMeteredTrafficSample() {
        with(host) {
            voiceEngine.refreshTransportStats()
            val bytes = meteredTrafficTracker.sample(
                isMeteredNow = networkMonitor.isMetered.value,
                sessionBudgetMb = cellularDataBudgetMb.value,
                hourlyBudgetMb = cellularHourlyDataBudgetMb.value,
            )
            _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                meteredSessionBytes = bytes,
                budgetMb = cellularDataBudgetMb.value,
            )
            _cellularHourlyBudgetWarningActive.value =
                meteredTrafficTracker.meteredTrafficSnapshot.value.forecast.projectedHourlyExceedsTarget
        }
    }
}
