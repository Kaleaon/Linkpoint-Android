package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.ParcelBudgetScope
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.scene.ParcelBudgetAggregator
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetSnapshot
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared immutable parcel budget snapshot state published by [ParcelBudgetSnapshotCoordinator]
 * for both the 3D Budget X-Ray overlay and [app.linkpoint.viewer.ui.ParcelBudgetInspectorSheet].
 */
data class ParcelBudgetSnapshotState(
    val scope: ParcelBudgetScope? = null,
    val snapshot: ParcelBudgetSnapshot = ParcelBudgetSnapshot.EMPTY,
    val revision: Long = 0L,
    val initialized: Boolean = false,
) {
    companion object {
        val EMPTY = ParcelBudgetSnapshotState()
    }
}

internal typealias ParcelBudgetSnapshotBuilder = (
    scene: SceneStore,
    referencePos: Vec3?,
    landResourcesReport: LandResourcesReport?,
    residentTextureBytesLookup: (UUID) -> Long?,
    sortMetric: ParcelBudgetMetric,
    includeRoot: (SimObject) -> Boolean,
) -> ParcelBudgetSnapshot

/**
 * Active-subscriber background coordinator that computes [ParcelBudgetSnapshot] instances off the
 * main thread on [computeDispatcher] (defaulting to [Dispatchers.Default]) and shares them across
 * both the 3D Budget X-Ray overlay and the Parcel Budget Inspector sheet.
 *
 * - Runs zero background work when no consumer is subscribed (`SharingStarted.WhileSubscribed(0L, 0L)`).
 * - Deduplicates parcel membership via `distinctUntilChanged` over [currentScopeProvider] so avatar
 *   movement inside the same parcel triggers zero scope changes and zero snapshot rebuilds.
 * - Drives rebuilds from [SceneStore.structuralRevision] (excluding motion-only packet updates),
 *   parcel scope changes, [landResourcesReportFlow] updates, explicit [requestRefresh] calls, and
 *   a low-frequency fallback refresh so newly resident textures and objects crossing parcel
 *   boundaries still appear.
 * - Conflates and cancels superseded builds via [mapLatest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ParcelBudgetSnapshotCoordinator internal constructor(
    scope: CoroutineScope,
    private val sceneProvider: () -> SceneStore,
    connectionStateFlow: StateFlow<ConnectionState>,
    regionFlow: StateFlow<RegionInfo?>,
    parcelFlow: StateFlow<ParcelInfo?>,
    agentPositionFlow: StateFlow<Vec3?>,
    parcelPropertiesRevisionFlow: StateFlow<Long>,
    landResourcesReportFlow: StateFlow<Pair<ParcelBudgetScope, LandResourcesReport>?>,
    private val currentScopeProvider: () -> ParcelBudgetScope?,
    private val referencePosProvider: () -> Vec3?,
    private val residentTextureBytesLookup: (UUID) -> Long?,
    gridCapabilityProfileFlow: StateFlow<GridCapabilityProfile> = MutableStateFlow(GridCapabilityProfile()),
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val fallbackRefreshIntervalMs: Long = DEFAULT_FALLBACK_REFRESH_INTERVAL_MS,
    private val snapshotBuilder: ParcelBudgetSnapshotBuilder = { scene, refPos, report, texLookup, metric, includeRoot ->
        ParcelBudgetAggregator.buildSnapshot(
            scene = scene,
            referencePos = refPos,
            landResourcesReport = report,
            residentTextureBytesLookup = texLookup,
            sortMetric = metric,
            includeRoot = includeRoot,
        )
    },
) {
    private data class BuildTrigger(
        val scope: ParcelBudgetScope?,
        val landResourcesReport: LandResourcesReport?,
        val structuralRevision: Long,
        val refreshNonce: Long,
        val fallbackTick: Long,
    )

    private val _refreshNonce = MutableStateFlow(0L)
    private val emissionCounter = AtomicLong(0L)

    private val parcelScopeFlow: Flow<ParcelBudgetScope?> = combine(
        connectionStateFlow,
        regionFlow,
        parcelFlow,
        agentPositionFlow,
        parcelPropertiesRevisionFlow,
        gridCapabilityProfileFlow,
    ) { _ ->
        currentScopeProvider()
    }.distinctUntilChanged()

    private val fallbackTickerFlow: Flow<Long> = flow {
        emit(0L)
        if (fallbackRefreshIntervalMs <= 0L) return@flow
        var tick = 0L
        while (true) {
            delay(fallbackRefreshIntervalMs)
            tick += 1L
            emit(tick)
        }
    }

    private val upstreamSnapshotFlow: Flow<ParcelBudgetSnapshotState> = flow {
        var lastBuiltTrigger: BuildTrigger? = null
        combine(
            parcelScopeFlow,
            landResourcesReportFlow,
            sceneProvider().structuralRevision,
            _refreshNonce,
            fallbackTickerFlow,
        ) { activeScope, scopedReport, structuralRev, refreshNonce, fallbackTick ->
            val matchingReport = scopedReport?.takeIf { it.first == activeScope }?.second
            BuildTrigger(
                scope = activeScope,
                landResourcesReport = matchingReport,
                structuralRevision = structuralRev,
                refreshNonce = refreshNonce,
                fallbackTick = fallbackTick,
            )
        }
            .distinctUntilChanged()
            .mapLatest { trigger ->
                val activeScope = trigger.scope
                if (activeScope == null) {
                    lastBuiltTrigger = trigger
                    return@mapLatest ParcelBudgetSnapshotState(
                        scope = null,
                        snapshot = ParcelBudgetSnapshot.EMPTY,
                        revision = emissionCounter.incrementAndGet(),
                        initialized = true,
                    )
                }
                val previous = lastBuiltTrigger
                val isStructuralOnlyChange = previous != null &&
                    previous.scope == activeScope &&
                    previous.landResourcesReport == trigger.landResourcesReport &&
                    previous.refreshNonce == trigger.refreshNonce &&
                    previous.fallbackTick == trigger.fallbackTick &&
                    previous.structuralRevision != trigger.structuralRevision
                if (isStructuralOnlyChange && debounceMs > 0L) {
                    delay(debounceMs)
                }
                val snapshot = snapshotBuilder(
                    sceneProvider(),
                    referencePosProvider(),
                    trigger.landResourcesReport,
                    residentTextureBytesLookup,
                    ParcelBudgetMetric.LAND_IMPACT,
                    activeScope::containsRoot,
                )
                lastBuiltTrigger = trigger
                ParcelBudgetSnapshotState(
                    scope = activeScope,
                    snapshot = snapshot,
                    revision = emissionCounter.incrementAndGet(),
                    initialized = true,
                )
            }
            .collect { state ->
                emit(state)
            }
    }.flowOn(computeDispatcher)

    /**
     * Shared active-subscriber parcel budget snapshot stream. Consumers receive the latest
     * snapshot immediately when another consumer is already active; all background work stops
     * immediately when the last consumer unsubscribes.
     */
    val snapshotState: StateFlow<ParcelBudgetSnapshotState> = upstreamSnapshotFlow.stateIn(
        scope = scope,
        started = SharingStarted.WhileSubscribed(
            stopTimeoutMillis = 0L,
            replayExpirationMillis = 0L,
        ),
        initialValue = ParcelBudgetSnapshotState.EMPTY,
    )

    /** Requests an immediate background snapshot rebuild for active subscribers. */
    fun requestRefresh() {
        _refreshNonce.update { it + 1L }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 120L
        const val DEFAULT_FALLBACK_REFRESH_INTERVAL_MS: Long = 4_000L
    }
}
