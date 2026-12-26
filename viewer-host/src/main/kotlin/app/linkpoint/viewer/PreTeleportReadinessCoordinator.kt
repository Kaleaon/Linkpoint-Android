package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Crowd readiness classification for a destination region relative to the active [DeviceTier].
 */
enum class CrowdReadinessLevel {
    NORMAL,
    BUSY,
    CROWDED,
}

/**
 * Agent-count thresholds derived from [DeviceTier] and [RenderTierPolicy] non-impostor caps.
 */
data class CrowdReadinessThresholds(
    val busyAtAgents: Int,
    val crowdedAtAgents: Int,
)

/**
 * Entry point that originated a pre-teleport readiness check.
 */
enum class PreTeleportOrigin {
    TELEPORT_SCREEN,
    LANDMARK_INSPECTOR,
    EXTERNAL_CONFIRM,
    HOP_ITINERARY,
    EVENT_READY_KIT,
}

/**
 * Pure destination descriptor passed into [PreTeleportReadinessCoordinator.requestTeleport].
 */
data class PreTeleportRequest(
    val displayTitle: String,
    val regionName: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val z: Int? = null,
    val gridX: Int? = null,
    val gridY: Int? = null,
    val origin: PreTeleportOrigin,
    val hopStopId: String? = null,
    val resolveTargetMetadata: (suspend () -> PreTeleportResolvedTarget?)? = null,
    val executeTeleport: suspend () -> Unit,
)

/**
 * Optional lazily resolved destination metadata (for landmarks not yet cached locally).
 */
data class PreTeleportResolvedTarget(
    val regionName: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val z: Int? = null,
    val gridX: Int? = null,
    val gridY: Int? = null,
)

/**
 * Active pre-teleport crowd readiness prompt rendered by [app.linkpoint.viewer.ui.PreTeleportReadinessSheet].
 */
data class PreTeleportReadinessPrompt(
    val request: PreTeleportRequest,
    val regionName: String,
    val displayTitle: String,
    val x: Int?,
    val y: Int?,
    val z: Int?,
    val agentCount: Int,
    val rating: RegionRatingKind?,
    val crowdLevel: CrowdReadinessLevel,
    val deviceTier: DeviceTier,
    val thresholds: CrowdReadinessThresholds,
) {
    val isHopItinerary: Boolean
        get() = request.origin == PreTeleportOrigin.HOP_ITINERARY

    val formattedLocation: String
        get() = if (x != null && y != null && z != null) {
            "$regionName <$x, $y, $z>"
        } else {
            regionName
        }
}

/**
 * Pure threshold and classification helpers for pre-teleport crowd readiness.
 */
object PreTeleportCrowdAdvisor {
    /** Bounded probe timeout so offline simulators or slow map replies never stall teleports. */
    const val PROBE_TIMEOUT_MS: Long = 1_500L

    /**
     * Derives crowd thresholds for [tier] from [RenderTierPolicy] non-impostor avatar caps.
     *
     * - [DeviceTier.CONSTRAINED]: busy >= 8, crowded >= 16
     * - [DeviceTier.STANDARD]: busy >= 24, crowded >= 36
     * - [DeviceTier.HIGH_END]: busy >= 36, crowded >= 48
     */
    fun thresholdsFor(tier: DeviceTier): CrowdReadinessThresholds = when (tier) {
        DeviceTier.CONSTRAINED -> CrowdReadinessThresholds(
            busyAtAgents = RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS,
            crowdedAtAgents = RenderTierPolicy.CONSTRAINED_MAX_NON_IMPOSTOR_AVATARS * 2,
        )

        DeviceTier.STANDARD -> CrowdReadinessThresholds(
            busyAtAgents = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS * 2,
            crowdedAtAgents = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS * 3,
        )

        DeviceTier.HIGH_END -> CrowdReadinessThresholds(
            busyAtAgents = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS * 3,
            crowdedAtAgents = RenderTierPolicy.CONSERVE_MAX_NON_IMPOSTOR_AVATARS * 4,
        )
    }

    /**
     * Classifies [agents] against the active [tier]'s [CrowdReadinessThresholds].
     */
    fun classify(agents: Int, tier: DeviceTier): CrowdReadinessLevel {
        if (agents < 0) return CrowdReadinessLevel.NORMAL
        val thresholds = thresholdsFor(tier)
        return when {
            agents >= thresholds.crowdedAtAgents -> CrowdReadinessLevel.CROWDED
            agents >= thresholds.busyAtAgents -> CrowdReadinessLevel.BUSY
            else -> CrowdReadinessLevel.NORMAL
        }
    }

    /**
     * Returns true when the destination refers to the resident's current region, allowing instant
     * same-region local jumps to bypass map probes and readiness prompts.
     */
    fun isSameRegion(
        currentRegion: RegionInfo?,
        targetRegionName: String?,
        targetGridX: Int?,
        targetGridY: Int?,
    ): Boolean {
        if (currentRegion == null) return false
        if (targetGridX != null && targetGridY != null && currentRegion.handle != 0L) {
            if (currentRegion.gridX == targetGridX && currentRegion.gridY == targetGridY) {
                return true
            }
        }
        val currentName = currentRegion.name?.trim()?.takeIf { it.isNotEmpty() }
        val destName = targetRegionName?.trim()?.takeIf { it.isNotEmpty() }
        return currentName != null && destName != null && currentName.equals(destName, ignoreCase = true)
    }

    /**
     * Looks up a cached [MapBlockInfo] matching either `(gridX, gridY)` or case-insensitive [regionName],
     * strictly honoring [MapTiles.REGION_HEALTH_FRESHNESS_MS].
     */
    fun findFreshCachedBlock(
        mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
        fetchedAtMs: Long,
        regionName: String?,
        gridX: Int?,
        gridY: Int?,
        nowMs: Long,
    ): MapBlockInfo? {
        if (fetchedAtMs <= 0L || nowMs - fetchedAtMs > MapTiles.REGION_HEALTH_FRESHNESS_MS) {
            return null
        }
        val byCoords = if (gridX != null && gridY != null && (gridX > 0 || gridY > 0)) {
            mapBlocks[gridX to gridY]
        } else {
            null
        }
        if (byCoords != null) return byCoords
        val normalizedName = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return mapBlocks.values.firstOrNull { it.name.equals(normalizedName, ignoreCase = true) }
    }
}

/**
 * Shared pre-teleport crowd readiness coordinator owned by [ViewerHost].
 *
 * Intercepts teleports from `TeleportScreen`, `InventoryLandmarkInspectorSheet`,
 * `ExternalTeleportConfirmDialog`, and `HopItineraryController`, checks live region crowd load
 * (using fresh cached map blocks or a bounded 1,500 ms probe), and prompts with Safe Arrival
 * controls whenever a destination is `BUSY` or `CROWDED` for the active [DeviceTier].
 */
class PreTeleportReadinessCoordinator(
    private val scope: CoroutineScope,
    private val currentRegionProvider: () -> RegionInfo?,
    private val deviceTierProvider: () -> DeviceTier,
    private val mapBlocksProvider: () -> Map<Pair<Int, Int>, MapBlockInfo>,
    private val mapBlocksFetchedAtMsProvider: () -> Long,
    private val probeByGridCoords: suspend (gridX: Int, gridY: Int, timeoutMs: Long) -> MapBlockInfo?,
    private val probeByRegionName: suspend (regionName: String, timeoutMs: Long) -> MapBlockInfo?,
    private val onArmSafeArrival: (regionName: String?) -> Unit,
    private val onDeferHopStop: (stopId: String?) -> Unit,
    private val onBeforeSafeArrivalTeleport: suspend (enableCrowdDiet: Boolean) -> Unit = {},
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val probeTimeoutMs: Long = PreTeleportCrowdAdvisor.PROBE_TIMEOUT_MS,
) {
    private val _pendingPrompt = MutableStateFlow<PreTeleportReadinessPrompt?>(null)
    val pendingPrompt: StateFlow<PreTeleportReadinessPrompt?> = _pendingPrompt.asStateFlow()

    private var activeProbeJob: Job? = null

    /**
     * Evaluates destination crowd readiness before launching [request].
     *
     * Bypasses the readiness sheet immediately for same-region jumps, `NORMAL` destinations,
     * offline/unknown blocks, or probes that time out after [probeTimeoutMs].
     */
    fun requestTeleport(request: PreTeleportRequest) {
        activeProbeJob?.cancel()
        _pendingPrompt.value = null
        activeProbeJob = scope.launch {
            evaluateAndDispatch(request)
        }
    }

    /**
     * Arms [SafeArrivalOverrideController] and optionally runs reversible Crowd Diet attachment
     * shedding *before* starting the destination teleport.
     */
    fun confirmSafeArrival(enableCrowdDiet: Boolean = false) {
        val prompt = _pendingPrompt.value ?: return
        _pendingPrompt.value = null
        onArmSafeArrival(prompt.regionName)
        scope.launch {
            if (enableCrowdDiet) {
                val _ = runCatching { onBeforeSafeArrivalTeleport(true) }
            }
            val _ = runCatching { prompt.request.executeTeleport() }
        }
    }

    /**
     * Launches the destination teleport normally without arming Safe Arrival.
     */
    fun confirmNormalTeleport() {
        val prompt = _pendingPrompt.value ?: return
        _pendingPrompt.value = null
        scope.launch {
            val _ = runCatching { prompt.request.executeTeleport() }
        }
    }

    /**
     * Defers the crowded hop itinerary stop and advances to the next open stop.
     */
    fun skipAndRetryLater() {
        val prompt = _pendingPrompt.value ?: return
        _pendingPrompt.value = null
        if (prompt.isHopItinerary) {
            onDeferHopStop(prompt.request.hopStopId)
        }
    }

    /**
     * Dismisses the readiness sheet without starting a teleport.
     */
    fun cancel() {
        activeProbeJob?.cancel()
        activeProbeJob = null
        _pendingPrompt.value = null
    }

    private suspend fun evaluateAndDispatch(request: PreTeleportRequest) {
        var regionName = request.regionName?.trim()?.takeIf { it.isNotEmpty() }
        var x = request.x
        var y = request.y
        var z = request.z
        var gridX = request.gridX
        var gridY = request.gridY

        val currentRegion = currentRegionProvider()
        if (PreTeleportCrowdAdvisor.isSameRegion(currentRegion, regionName, gridX, gridY)) {
            val _ = runCatching { request.executeTeleport() }
            return
        }

        val probeStartMs = clock()
        if (regionName == null && (gridX == null || gridY == null) && request.resolveTargetMetadata != null) {
            val resolved = withTimeoutOrNull(probeTimeoutMs) {
                runCatching { request.resolveTargetMetadata.invoke() }.getOrNull()
            }
            if (resolved != null) {
                regionName = resolved.regionName?.trim()?.takeIf { it.isNotEmpty() } ?: regionName
                x = resolved.x ?: x
                y = resolved.y ?: y
                z = resolved.z ?: z
                gridX = resolved.gridX ?: gridX
                gridY = resolved.gridY ?: gridY
            }
            if (PreTeleportCrowdAdvisor.isSameRegion(currentRegionProvider(), regionName, gridX, gridY)) {
                val _ = runCatching { request.executeTeleport() }
                return
            }
        }

        val nowMs = clock()
        var block = PreTeleportCrowdAdvisor.findFreshCachedBlock(
            mapBlocks = mapBlocksProvider(),
            fetchedAtMs = mapBlocksFetchedAtMsProvider(),
            regionName = regionName,
            gridX = gridX,
            gridY = gridY,
            nowMs = nowMs,
        )

        if (block == null) {
            val elapsedMs = (clock() - probeStartMs).coerceAtLeast(0L)
            val remainingMs = (probeTimeoutMs - elapsedMs).coerceAtLeast(0L)
            if (remainingMs > 0L) {
                block = withTimeoutOrNull(remainingMs) {
                    val hasGridCoords = gridX != null && gridY != null && (gridX > 0 || gridY > 0)
                    val byCoords = if (hasGridCoords) {
                        runCatching { probeByGridCoords(gridX, gridY, remainingMs) }.getOrNull()
                    } else {
                        null
                    }
                    byCoords ?: regionName?.let { name ->
                        runCatching { probeByRegionName(name, remainingMs) }.getOrNull()
                    }
                }
            }
        }

        if (block == null) {
            val _ = runCatching { request.executeTeleport() }
            return
        }

        val resolvedRegionName = block.name.trim().takeIf { it.isNotEmpty() }
            ?: regionName
            ?: request.displayTitle
        if (PreTeleportCrowdAdvisor.isSameRegion(currentRegionProvider(), resolvedRegionName, block.x, block.y)) {
            val _ = runCatching { request.executeTeleport() }
            return
        }

        val health = MapTiles.regionHealth(block, clock(), clock())
        if (health != MapTiles.RegionHealth.ONLINE || block.agents < 0) {
            val _ = runCatching { request.executeTeleport() }
            return
        }

        val tier = deviceTierProvider()
        val level = PreTeleportCrowdAdvisor.classify(block.agents, tier)
        if (level == CrowdReadinessLevel.NORMAL) {
            val _ = runCatching { request.executeTeleport() }
            return
        }

        val rating = MapTiles.ratingKind(block.access).takeIf {
            it == RegionRatingKind.GENERAL ||
                it == RegionRatingKind.MODERATE ||
                it == RegionRatingKind.ADULT
        }
        val thresholds = PreTeleportCrowdAdvisor.thresholdsFor(tier)
        _pendingPrompt.value = PreTeleportReadinessPrompt(
            request = request,
            regionName = resolvedRegionName,
            displayTitle = request.displayTitle.trim().takeIf { it.isNotEmpty() } ?: resolvedRegionName,
            x = x,
            y = y,
            z = z,
            agentCount = block.agents,
            rating = rating,
            crowdLevel = level,
            deviceTier = tier,
            thresholds = thresholds,
        )
    }
}
