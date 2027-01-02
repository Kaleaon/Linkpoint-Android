package app.linkpoint.viewer

import android.util.Log
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.updateDecodeConcurrency
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.util.concurrent.TimeUnit

/**
 * Shared Android instrumentation runner for canonical `region-crossing` execution, handoff budget
 * enforcement, `RegionSettlePolicy`-backed destination settling, and post-crossing invariants.
 *
 * Used by both [MultiTeleportPssSoakInstrumentationTest] and [ThermalStabilityInstrumentationTest]
 * so border-crossing prewarm, protocol handoff timing (`workloadTier.crossingBudgetMs`),
 * SwiftShader-aware destination settling, flight preservation, and no-teleport fallback checks stay
 * identical across suites.
 */
internal object AndroidRegionCrossingRunner {
    private const val DEFAULT_PREWARM_TIMEOUT_MS: Long = 15_000L
    private const val HANDOFF_POLL_INTERVAL_MS: Long = 25L
    private const val HANDOFF_TIMEOUT_GRACE_MS: Long = 3_000L

    data class CrossingResult(
        val targetRegion: AndroidLoopbackMultiRegionGrid.SoakRegion,
        val handoffElapsedMs: Long,
        val crossingBudgetMs: Long,
        val completedCrossingCount: Int,
    )

    // The fixture contains more unique texture-bearing objects than fit in the
    // default avatar-centered view. Frame its actual positions via the renderer's
    // camera so every requested asset represents real scene traversal, not a prefetch.
    fun frameFixture(rig: CameraRig, positions: List<Vec3>) {
        check(positions.isNotEmpty())
        val center = Vec3(
            (positions.minOf { it.x } + positions.maxOf { it.x }) * 0.5f,
            (positions.minOf { it.y } + positions.maxOf { it.y }) * 0.5f,
            (positions.minOf { it.z } + positions.maxOf { it.z }) * 0.5f,
        )
        rig.focusOn(center, focusDistance = 40f)
        rig.yaw = (Math.PI / 2.0).toFloat()
        rig.pitch = 1.1f
        rig.fovDegrees = 60f
        rig.rollDegrees = 0f
    }

    fun executeRegionCrossingAndSettle(
        backendName: String,
        workloadTier: CanonicalWorkloadTier,
        host: ViewerHost,
        localGrid: AndroidLoopbackMultiRegionGrid,
        sourceRegionIndex: Int,
        targetRegionIndex: Int,
        contextLabel: String,
        logTag: String,
        snapshotResidency: () -> RendererMemoryResidency,
        frameFixtureRegion: () -> Unit,
        frameDiagnostics: () -> String = { "" },
        baseDeviceTier: DeviceTier = ApplicationProvider.getApplicationContext<LinkpointApp>().deviceTier,
        prewarmTimeoutMs: Long = DEFAULT_PREWARM_TIMEOUT_MS,
        settleBaseTimeoutMs: Long = RegionSettlePolicy.DEFAULT_TIMEOUT_MS,
    ): CrossingResult {
        val crossingBudgetMs = RegionCrossingPolicy.resolveCrossingBudgetMs(workloadTier)
        val targetRegion = localGrid.regions[targetRegionIndex]
        val expectedCrossings = localGrid.completedRegionCrossingCount + 1

        localGrid.enableNeighbourSimulator(
            targetRegionIndex = targetRegionIndex,
            sourceRegionIndex = sourceRegionIndex,
        )
        assertTrue(
            "[$backendName] Timed out waiting for child simulator pre-warm for ${targetRegion.name} ($contextLabel)",
            localGrid.waitForChildCircuitPrewarm(targetRegionIndex, timeoutMs = prewarmTimeoutMs),
        )

        val handoffStartNs = System.nanoTime()
        localGrid.triggerRegionCrossing(
            sourceRegionIndex = sourceRegionIndex,
            targetRegionIndex = targetRegionIndex,
            preserveFlight = host.session.isFlying.value,
        )
        val handoffPollTimeoutMs = maxOf(crossingBudgetMs + HANDOFF_TIMEOUT_GRACE_MS, prewarmTimeoutMs)
        val handoffCompleted = awaitCondition(
            timeoutMs = handoffPollTimeoutMs,
            pollIntervalMs = HANDOFF_POLL_INTERVAL_MS,
        ) {
            host.session.region.value?.name.equals(targetRegion.name, ignoreCase = true) &&
                localGrid.completedRegionCrossingCount >= expectedCrossings
        }
        val handoffElapsedMs = TimeUnit.NANOSECONDS.toMillis(
            (System.nanoTime() - handoffStartNs).coerceAtLeast(0L),
        )
        assertTrue(
            "[$backendName] Timed out waiting for border crossing handoff to ${targetRegion.name} " +
                "($contextLabel): elapsed=${handoffElapsedMs}ms, budget=${crossingBudgetMs}ms, " +
                "actualRegion=${host.session.region.value?.name ?: "<none>"}, " +
                "completedCrossings=${localGrid.completedRegionCrossingCount}/$expectedCrossings",
            handoffCompleted,
        )

        val handoffEvaluation = RegionCrossingPolicy.evaluateHandoffDuration(
            elapsedMs = handoffElapsedMs,
            tier = workloadTier,
            backendName = backendName,
            targetRegionName = targetRegion.name,
            contextLabel = contextLabel,
        )
        assertTrue(
            handoffEvaluation.failureMessage ?: "",
            handoffEvaluation.withinBudget,
        )

        waitForRegionSettled(
            host = host,
            expectedRegionName = targetRegion.name,
            snapshotResidency = snapshotResidency,
            localGrid = localGrid,
            expectedRegion = targetRegion,
            timeoutMs = settleBaseTimeoutMs,
            frameFixtureRegion = frameFixtureRegion,
            frameDiagnostics = frameDiagnostics,
            logTag = logTag,
            baseDeviceTier = baseDeviceTier,
        )

        assertTrue(
            "[$backendName] Region crossing must preserve flight (clearFlight=false) ($contextLabel)",
            host.session.isFlying.value,
        )
        assertTrue(
            "[$backendName] Expected >= $expectedCrossings completed region crossings ($contextLabel), " +
                "got ${localGrid.completedRegionCrossingCount}",
            localGrid.completedRegionCrossingCount >= expectedCrossings,
        )
        assertTrue(
            "[$backendName] Region crossing must not fall back to TeleportFinish " +
                "($contextLabel, teleportHistory=${localGrid.teleportHistory})",
            localGrid.teleportHistory.isEmpty(),
        )

        Log.i(
            logTag,
            "region-crossing[$backendName] $contextLabel target=${targetRegion.name} " +
                "handoffMs=$handoffElapsedMs/$crossingBudgetMs " +
                "completedCrossings=${localGrid.completedRegionCrossingCount}",
        )

        return CrossingResult(
            targetRegion = targetRegion,
            handoffElapsedMs = handoffElapsedMs,
            crossingBudgetMs = crossingBudgetMs,
            completedCrossingCount = localGrid.completedRegionCrossingCount,
        )
    }

    fun waitForRegionSettled(
        host: ViewerHost,
        expectedRegionName: String,
        snapshotResidency: () -> RendererMemoryResidency,
        localGrid: AndroidLoopbackMultiRegionGrid? = null,
        expectedRegion: AndroidLoopbackMultiRegionGrid.SoakRegion? = null,
        timeoutMs: Long = RegionSettlePolicy.DEFAULT_TIMEOUT_MS,
        frameFixtureRegion: () -> Unit,
        frameDiagnostics: () -> String = { "" },
        logTag: String = "PssSoakSuite",
        baseDeviceTier: DeviceTier = ApplicationProvider.getApplicationContext<LinkpointApp>().deviceTier,
    ) {
        val minSceneSize = if (localGrid != null && expectedRegion != null) {
            expectedRegion.expectedObjectCount
        } else {
            6
        }
        val expectedMeshIds = expectedRegion?.meshAssetIds?.map { it.toString() }
        val expectedTexIds = expectedRegion?.primTextureIds?.map { it.toString() }
        val isSoftwareEmulator = ThermalStabilityInstrumentationTest.isSoftwareEmulatorBuild()
        val settlePolicy = RegionSettlePolicy.resolve(
            isSoftwareEmulator = isSoftwareEmulator,
            expectedTextureCount = expectedTexIds?.size ?: 0,
            baseTimeoutMs = timeoutMs,
        )
        val pollIntervalMs = if (isSoftwareEmulator) 200L else 100L
        val baseTextureTier = if (isSoftwareEmulator) {
            TextureMemoryTier.fromDeviceTier(baseDeviceTier)
        } else {
            null
        }
        val baseAssetTier = if (isSoftwareEmulator) {
            AssetStreamingTier.fromDeviceTier(baseDeviceTier)
        } else {
            null
        }
        if (isSoftwareEmulator) {
            // Bound concurrent J2K texture and mesh decode allocations during region settle on
            // software emulators so ART heap does not hit 0% free while SwiftShader compiles.
            host.textures.updateDecodeConcurrency(
                maxConcurrent = 1,
                maxAvatarConcurrent = 1,
                maxPreloadConcurrent = 1,
                maxHttpConcurrent = 3,
            )
            host.meshes.updateTierLimits(AssetStreamingTier.CONSTRAINED)
        }
        val progressTracker = RegionSettlePolicy.ProgressTracker(
            config = settlePolicy,
            startTimeMs = System.currentTimeMillis(),
            trackAssetProgress = localGrid != null && expectedRegion != null,
        )
        var lastEvaluation = RegionSettlePolicy.Evaluation(
            status = RegionSettlePolicy.Status.CONTINUE,
            elapsedMs = 0L,
            idleMs = 0L,
        )
        try {
            var fixtureFramed = localGrid == null || expectedRegion == null
            while (true) {
                val currentRegion = host.session.region.value
                val sceneSize = host.session.scene.snapshot().size
                if (!fixtureFramed && expectedRegion != null &&
                    currentRegion?.name.equals(expectedRegionName, ignoreCase = true) &&
                    sceneSize >= minSceneSize
                ) {
                    frameFixtureRegion()
                    fixtureFramed = true
                }
                val capsSettled = host.session.capabilitiesSettled.value
                val residency = snapshotResidency()
                val assetsReady = if (localGrid != null && expectedMeshIds != null && expectedTexIds != null) {
                    localGrid.meshRequests.size >= expectedMeshIds.size &&
                        localGrid.textureRequests.size >= expectedTexIds.size &&
                        run {
                            val requestedMeshes = localGrid.meshRequests.toHashSet()
                            val requestedTextures = localGrid.textureRequests.toHashSet()
                            expectedMeshIds.all { it in requestedMeshes } &&
                                expectedTexIds.all { it in requestedTextures }
                        }
                } else {
                    true
                }
                if (currentRegion != null &&
                    currentRegion.name.equals(expectedRegionName, ignoreCase = true) &&
                    sceneSize >= minSceneSize &&
                    fixtureFramed &&
                    capsSettled &&
                    (residency.gpuTextureBytes > 0L || residency.drawnCount > 0) &&
                    assetsReady
                ) {
                    // Allow a brief settle window for remaining texture/mesh uploads to complete.
                    Thread.sleep(350L)
                    return
                }
                lastEvaluation = progressTracker.evaluate(
                    nowMs = System.currentTimeMillis(),
                    fixtureFramed = fixtureFramed,
                    textureRequestCount = localGrid?.textureRequests?.size ?: 0,
                    meshRequestCount = localGrid?.meshRequests?.size ?: 0,
                )
                if (lastEvaluation.shouldAbort) {
                    break
                }
                Thread.sleep(pollIntervalMs)
            }
        } finally {
            if (baseTextureTier != null) {
                host.textures.updateDecodeConcurrency(
                    maxConcurrent = baseTextureTier.maxConcurrent,
                    maxAvatarConcurrent = baseTextureTier.maxAvatarConcurrent,
                    maxPreloadConcurrent = baseTextureTier.maxPreloadConcurrent,
                    maxHttpConcurrent = baseTextureTier.maxHttpConcurrent,
                )
            }
            if (baseAssetTier != null) {
                host.meshes.updateTierLimits(baseAssetTier)
            }
        }
        val actual = host.session.region.value?.name ?: "<none>"
        val sceneSize = host.session.scene.snapshot().size
        val residency = runCatching { snapshotResidency() }.getOrNull()
        val capsSettled = host.session.capabilitiesSettled.value
        val meshRequestedCount = if (expectedMeshIds != null && localGrid != null) {
            val requestedMeshes = localGrid.meshRequests.toHashSet()
            expectedMeshIds.count { it in requestedMeshes }
        } else {
            -1
        }
        val texRequestedCount = if (expectedTexIds != null && localGrid != null) {
            val requestedTextures = localGrid.textureRequests.toHashSet()
            expectedTexIds.count { it in requestedTextures }
        } else {
            -1
        }
        val missingPrimTextureCount = if (expectedTexIds != null && texRequestedCount >= 0) {
            (expectedTexIds.size - texRequestedCount).coerceAtLeast(0)
        } else {
            -1
        }
        val poolStats = runCatching { host.sharedRenderPool.stats() }.getOrNull()
        val frameInfo = frameDiagnostics()
        val abortReason = if (lastEvaluation.status == RegionSettlePolicy.Status.STALLED) {
            "Stalled waiting to settle"
        } else {
            "Timed out waiting to settle"
        }
        Log.i(
            logTag,
            "settle-timeout reason=${lastEvaluation.status} expected=$expectedRegionName actual=$actual " +
                "effectiveTimeoutMs=${settlePolicy.effectiveTimeoutMs} elapsedMs=${lastEvaluation.elapsedMs} " +
                "idleMs=${lastEvaluation.idleMs} missingPrimTextures=$missingPrimTextureCount " +
                "sceneSize=$sceneSize/$minSceneSize residency=$residency " +
                "capsSettled=$capsSettled regionMeshRequested=$meshRequestedCount/${expectedMeshIds?.size ?: -1} " +
                "regionTexRequested=$texRequestedCount/${expectedTexIds?.size ?: -1} " +
                "totalTex=${localGrid?.textureRequests?.size ?: -1} " +
                "totalMesh=${localGrid?.meshRequests?.size ?: -1} " +
                "sharedRenderPoolStats=$poolStats " +
                frameInfo,
        )
        fail(
            "$abortReason in $expectedRegionName " +
                "(reason=${lastEvaluation.status}, effectiveTimeoutMs=${settlePolicy.effectiveTimeoutMs}, " +
                "elapsedMs=${lastEvaluation.elapsedMs}, idleMs=${lastEvaluation.idleMs}, " +
                "missingPrimTextures=$missingPrimTextureCount, actual=$actual, " +
                "sceneSize=$sceneSize/$minSceneSize, residency=$residency, " +
                "capsSettled=$capsSettled, regionMeshRequested=$meshRequestedCount/${expectedMeshIds?.size ?: -1}, " +
                "regionTexRequested=$texRequestedCount/${expectedTexIds?.size ?: -1}, " +
                "totalTex=${localGrid?.textureRequests?.size ?: -1}, " +
                "totalMesh=${localGrid?.meshRequests?.size ?: -1}, " +
                "sharedRenderPoolStats=$poolStats, $frameInfo)",
        )
    }

    private fun awaitCondition(
        timeoutMs: Long,
        pollIntervalMs: Long,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(pollIntervalMs)
        }
        return predicate()
    }
}
