package app.linkpoint.macrobenchmark

import android.util.Log
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import kotlin.math.floor

/**
 * Perfetto macrobenchmark measuring end-to-end 3D scene rez latency (`timeToFirst3DFrameMs`,
 * `sceneRez90Ms`, and `sceneRez100Ms`) across login-to-viewport, teleport-to-region, and
 * region-crossing flows.
 *
 * - [BenchmarkSuiteTier.PR] executes a single `dense-pbr` login-to-viewport smoke check on
 *   Filament OpenGL ES to keep PR CI bounded.
 * - [BenchmarkSuiteTier.FULL] runs the full multi-backend / multi-workload matrix including
 *   `dense-pbr`, `heavy-combined` (256/512/1024px textures + 10 remote avatars),
 *   `teleport-churn` uncached region transitions, and `region-crossing` neighbor handoffs.
 */
@RunWith(AndroidJUnit4::class)
class SceneRezBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun sceneRezFilamentDensePbrLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.PR,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanDensePbrLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesDensePbrLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun sceneRezFilamentHeavyCombinedLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanHeavyCombinedLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesHeavyCombinedLogin() {
        measureLoginToViewportRez(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun sceneRezFilamentTeleportChurn() {
        measureTeleportToRegionRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanTeleportChurn() {
        measureTeleportToRegionRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesTeleportChurn() {
        measureTeleportToRegionRez(
            backend = BenchmarkBackend.OPENGL_ES,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun sceneRezFilamentRegionCrossing() {
        measureRegionCrossingRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanRegionCrossing() {
        measureRegionCrossingRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesRegionCrossing() {
        measureRegionCrossingRez(
            backend = BenchmarkBackend.OPENGL_ES,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun sceneRezFilamentDensePbrWarmLogin() {
        measureWarmLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanDensePbrWarmLogin() {
        measureWarmLoginToViewportRez(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesDensePbrWarmLogin() {
        measureWarmLoginToViewportRez(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun sceneRezFilamentWarmReturnTeleport() {
        measureWarmReturnTeleportRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun sceneRezFilamentVulkanWarmReturnTeleport() {
        measureWarmReturnTeleportRez(
            backend = BenchmarkBackend.FILAMENT,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun sceneRezGlesWarmReturnTeleport() {
        measureWarmReturnTeleportRez(
            backend = BenchmarkBackend.OPENGL_ES,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    private fun measureLoginToViewportRez(
        backend: BenchmarkBackend,
        workload: BenchmarkWorkload,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val backendLabel = formatBackendLabel(backend, filamentApi)
        assumeCaseAndVulkan(backend, workload, tier, filamentApi, backendLabel)

        val iterations = BenchmarkConfig
            .resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
            .coerceAtLeast(MIN_REZ_ITERATIONS)

        var activeServer: BenchmarkWorkloadServer? = null
        var lastSnapshot: RegionRezConvergenceSnapshot? = null
        val rezMetric = SceneRezMetric { lastSnapshot }

        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(rezMetric),
                compilationMode = CompilationMode.Partial(),
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    killProcess()
                    pressHome()
                    activeServer?.close()
                    // Fresh server per iteration allocates a unique assetNamespace UUID so on-disk
                    // caches never mask scene-rez asset fetches across iterations.
                    activeServer = BenchmarkWorkloadServer(workload = workload).start()
                    lastSnapshot = null
                },
            ) {
                val server = checkNotNull(activeServer) {
                    "Expected BenchmarkWorkloadServer to be started in setupBlock"
                }
                server.beginRegionRezWindow(regionIndex = 0)
                startActivityAndWait { intent ->
                    BenchmarkConfig.applyBenchmarkExtras(
                        intent = intent,
                        backend = backend,
                        workload = workload,
                        loginUrl = server.loginUrl,
                        filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                    )
                }
                val ready = BenchmarkConfig.waitForViewport(device)
                if (!ready) {
                    val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                        device = device,
                        extraContext = "backend=$backendLabel, workload=${workload.argValue}, ${server.diagnosticSummary()}",
                    )
                    assertTrue(
                        "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                            "and render world_surface_view during scene-rez ($diagnostics)",
                        false,
                    )
                }
                val converged = server.waitForRegionConvergence(
                    regionIndex = 0,
                    minFraction = 1.0,
                    timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                )
                val snapshot = server.regionRezSnapshot(0)
                lastSnapshot = snapshot
                Log.i(
                    TAG,
                    "Login rez $backendLabel/${workload.argValue}: converged=$converged, " +
                        "fraction=${snapshot.convergenceFraction}, " +
                        "fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "rez90Ms=${snapshot.rez90DurationMs}, rez100Ms=${snapshot.rez100DurationMs}, " +
                        server.diagnosticSummary(),
                )
                assertTrue(
                    "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} scene-rez " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} scene-rez " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                assertTrue(
                    "Expected 100% region asset convergence during $backendLabel/${workload.argValue} scene-rez " +
                        "(fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "fraction=${snapshot.convergenceFraction}, rez90Ms=${snapshot.rez90DurationMs}, " +
                        "rez100Ms=${snapshot.rez100DurationMs}, ${server.diagnosticSummary()})",
                    converged && snapshot.convergenceFraction >= 1.0 &&
                        (snapshot.expectedTotalAssets == 0 || snapshot.rez100DurationMs != null),
                )
                if (workload == BenchmarkWorkload.HEAVY_COMBINED) {
                    assertTrue(
                        "Expected heavy-combined remoteAvatarCount >= 10 (was ${server.tierSpec.remoteAvatarCount})",
                        server.tierSpec.remoteAvatarCount >= 10,
                    )
                    assertTrue(
                        "Expected 1024px texture fetches during $backendLabel/${workload.argValue} scene-rez " +
                            "(observedDims=${server.fetchedTextureDimensionsForRegion(0)}, ${server.diagnosticSummary()})",
                        server.hasFetchedTextureDimension(1024),
                    )
                }
                // Allow in-flight HTTP asset payloads to finish client decode and GPU upload
                // before Perfetto stops tracing this iteration.
                Thread.sleep(COLD_REZ_DECODE_SETTLE_MS)
            }
        } finally {
            activeServer?.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun measureTeleportToRegionRez(
        backend: BenchmarkBackend,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val workload = BenchmarkWorkload.TELEPORT_CHURN
        val backendLabel = formatBackendLabel(backend, filamentApi)
        assumeCaseAndVulkan(backend, workload, tier, filamentApi, backendLabel)

        val iterations = BenchmarkConfig
            .resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
            .coerceAtLeast(MIN_REZ_ITERATIONS)

        // Provision iterations + 1 distinct regions so every teleport iteration enters a fresh,
        // uncached region with unique texture/mesh/material UUIDs.
        val server = BenchmarkWorkloadServer(
            workload = workload,
            regionCountOverride = iterations + 1,
        ).start()
        var lastSnapshot: RegionRezConvergenceSnapshot? = null
        val rezMetric = SceneRezMetric { lastSnapshot }
        var teleportStep = 0
        var processResetForTest = false

        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(rezMetric),
                compilationMode = CompilationMode.Partial(),
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    if (!processResetForTest || !BenchmarkConfig.isViewportReadyInForeground(device)) {
                        if (!processResetForTest) {
                            killProcess()
                            processResetForTest = true
                        }
                        pressHome()
                        startActivityAndWait { intent ->
                            BenchmarkConfig.applyBenchmarkExtras(
                                intent = intent,
                                backend = backend,
                                workload = workload,
                                loginUrl = server.loginUrl,
                                filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                            )
                        }
                        val ready = BenchmarkConfig.waitForViewport(device)
                        if (!ready) {
                            val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                                device = device,
                                extraContext = "backend=$backendLabel, workload=${workload.argValue}, ${server.diagnosticSummary()}",
                            )
                            assertTrue(
                                "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                                    "before teleport scene-rez ($diagnostics)",
                                false,
                            )
                        }
                    } else {
                        BenchmarkConfig.dismissUpdateDialogIfPresent(device)
                        BenchmarkConfig.dismissCrashDialogIfPresent(device)
                    }
                    lastSnapshot = null
                },
            ) {
                BenchmarkConfig.assertTargetAppInForeground(
                    device = device,
                    context = "$backendLabel/${workload.argValue} teleport scene-rez",
                )
                teleportStep += 1
                val nextRegion = server.regions[teleportStep % server.regions.size]
                val prevSeedCount = server.seedRequestCount
                val prevCompletedTeleports = server.completedTeleportCount
                server.beginRegionRezWindow(nextRegion.index)
                BenchmarkConfig.triggerBenchmarkTeleport(
                    device = device,
                    regionName = nextRegion.name,
                    transitionFailureDetails = {
                        "region=${server.activeRegion.index}/${nextRegion.index}, " +
                            "seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                            "completedTeleports=${server.completedTeleportCount}/${prevCompletedTeleports + 1}, " +
                            "routes=${server.teleportRouteDiagnostics()}"
                    },
                    waitForTransition = {
                        server.waitForRegionTransition(
                            expectedRegionIndex = nextRegion.index,
                            minSeedCount = prevSeedCount + 1,
                            minCompletedTeleports = prevCompletedTeleports + 1,
                        )
                    },
                )
                val converged = server.waitForRegionConvergence(
                    regionIndex = nextRegion.index,
                    minFraction = 1.0,
                    timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                )
                val snapshot = server.regionRezSnapshot(nextRegion.index)
                lastSnapshot = snapshot
                Log.i(
                    TAG,
                    "Teleport rez $backendLabel/${workload.argValue} -> region=${nextRegion.index}: " +
                        "converged=$converged, fraction=${snapshot.convergenceFraction}, " +
                        "fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "rez90Ms=${snapshot.rez90DurationMs}, rez100Ms=${snapshot.rez100DurationMs}",
                )
                assertTrue(
                    "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} teleport rez " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} teleport rez " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                assertTrue(
                    "Expected 100% asset convergence for teleport target region=${nextRegion.index} " +
                        "(fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "fraction=${snapshot.convergenceFraction}, rez90Ms=${snapshot.rez90DurationMs}, " +
                        "rez100Ms=${snapshot.rez100DurationMs}, ${server.diagnosticSummary()})",
                    converged && snapshot.convergenceFraction >= 1.0 &&
                        (snapshot.expectedTotalAssets == 0 || snapshot.rez100DurationMs != null),
                )
                // Allow in-flight HTTP asset payloads to finish client decode and GPU upload
                // before Perfetto stops tracing this iteration.
                Thread.sleep(COLD_REZ_DECODE_SETTLE_MS)
            }
        } finally {
            server.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun measureRegionCrossingRez(
        backend: BenchmarkBackend,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val workload = BenchmarkWorkload.REGION_CROSSING
        val backendLabel = formatBackendLabel(backend, filamentApi)
        assumeCaseAndVulkan(backend, workload, tier, filamentApi, backendLabel)

        val iterations = BenchmarkConfig
            .resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
            .coerceAtLeast(MIN_REZ_ITERATIONS)

        val server = BenchmarkWorkloadServer(
            workload = workload,
            regionCountOverride = iterations + 1,
        ).start()
        var lastSnapshot: RegionRezConvergenceSnapshot? = null
        val rezMetric = SceneRezMetric { lastSnapshot }
        var crossingStep = 0
        var processResetForTest = false

        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(rezMetric),
                compilationMode = CompilationMode.Partial(),
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    if (!processResetForTest || !BenchmarkConfig.isViewportReadyInForeground(device)) {
                        if (!processResetForTest) {
                            killProcess()
                            processResetForTest = true
                        }
                        pressHome()
                        startActivityAndWait { intent ->
                            BenchmarkConfig.applyBenchmarkExtras(
                                intent = intent,
                                backend = backend,
                                workload = workload,
                                loginUrl = server.loginUrl,
                                filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                            )
                        }
                        val ready = BenchmarkConfig.waitForViewport(device)
                        if (!ready) {
                            val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                                device = device,
                                extraContext = "backend=$backendLabel, workload=${workload.argValue}, ${server.diagnosticSummary()}",
                            )
                            assertTrue(
                                "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                                    "before region-crossing scene-rez ($diagnostics)",
                                false,
                            )
                        }
                    } else {
                        BenchmarkConfig.dismissUpdateDialogIfPresent(device)
                        BenchmarkConfig.dismissCrashDialogIfPresent(device)
                    }
                    lastSnapshot = null
                },
            ) {
                BenchmarkConfig.assertTargetAppInForeground(
                    device = device,
                    context = "$backendLabel/${workload.argValue} region-crossing scene-rez",
                )
                crossingStep += 1
                val sourceRegionIndex = server.activeRegion.index
                val candidateIndex = crossingStep % server.regions.size
                val targetRegionIndex = if (candidateIndex == sourceRegionIndex) {
                    (sourceRegionIndex + 1) % server.regions.size
                } else {
                    candidateIndex
                }
                server.enableNeighbourSimulator(
                    targetRegionIndex = targetRegionIndex,
                    sourceRegionIndex = sourceRegionIndex,
                )
                assertTrue(
                    "Expected child circuit pre-warm via EnableSimulator for region $targetRegionIndex " +
                        "during $backendLabel/${workload.argValue} scene-rez (${server.diagnosticSummary()})",
                    server.waitForChildCircuitPrewarm(targetRegionIndex),
                )
                val prevSeedCount = server.seedRequestCount
                val prevCompletedCrossings = server.completedRegionCrossingCount
                server.beginRegionRezWindow(targetRegionIndex)
                server.triggerRegionCrossing(
                    targetRegionIndex = targetRegionIndex,
                    sourceRegionIndex = sourceRegionIndex,
                )
                assertTrue(
                    "Expected CrossedRegion handoff to region $targetRegionIndex during $backendLabel/${workload.argValue} scene-rez " +
                        "(active=${server.activeRegion.index}, seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                        "crossings=${server.completedRegionCrossingCount}/${prevCompletedCrossings + 1}, " +
                        "${server.diagnosticSummary()})",
                    server.waitForRegionCrossingTransition(
                        expectedRegionIndex = targetRegionIndex,
                        minSeedCount = prevSeedCount + 1,
                        minCompletedCrossings = prevCompletedCrossings + 1,
                    ),
                )
                val converged = server.waitForRegionConvergence(
                    regionIndex = targetRegionIndex,
                    minFraction = 1.0,
                    timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                )
                val snapshot = server.regionRezSnapshot(targetRegionIndex)
                lastSnapshot = snapshot
                Log.i(
                    TAG,
                    "Region-crossing rez $backendLabel/${workload.argValue} -> region=$targetRegionIndex: " +
                        "converged=$converged, fraction=${snapshot.convergenceFraction}, " +
                        "fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "rez90Ms=${snapshot.rez90DurationMs}, rez100Ms=${snapshot.rez100DurationMs}",
                )
                assertTrue(
                    "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} region-crossing rez " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} region-crossing rez " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                assertTrue(
                    "Expected 100% asset convergence for region-crossing target region=$targetRegionIndex " +
                        "(fetched=${snapshot.fetchedTotalUniqueAssets}/${snapshot.expectedTotalAssets}, " +
                        "fraction=${snapshot.convergenceFraction}, rez90Ms=${snapshot.rez90DurationMs}, " +
                        "rez100Ms=${snapshot.rez100DurationMs}, ${server.diagnosticSummary()})",
                    converged && snapshot.convergenceFraction >= 1.0 &&
                        (snapshot.expectedTotalAssets == 0 || snapshot.rez100DurationMs != null),
                )
                // Allow in-flight HTTP asset payloads to finish client decode and GPU upload
                // before Perfetto stops tracing this iteration.
                Thread.sleep(COLD_REZ_DECODE_SETTLE_MS)
            }
        } finally {
            server.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun measureWarmLoginToViewportRez(
        backend: BenchmarkBackend,
        workload: BenchmarkWorkload,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val backendLabel = formatBackendLabel(backend, filamentApi)
        assumeCaseAndVulkan(backend, workload, tier, filamentApi, backendLabel)

        val iterations = BenchmarkConfig
            .resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
            .coerceAtLeast(MIN_REZ_ITERATIONS)

        val sharedAssetNamespace = UUID.randomUUID()
        var cachePrewarmed = false
        var coldAssetFetchCount = 0
        var activeServer: BenchmarkWorkloadServer? = null
        var lastSnapshot: RegionRezConvergenceSnapshot? = null
        val rezMetric = SceneRezMetric(
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
            allowZeroClientAssetSlicesForVramResidency = false,
        ) { lastSnapshot }

        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(rezMetric),
                compilationMode = CompilationMode.Partial(),
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    if (!cachePrewarmed) {
                        killProcess()
                        pressHome()
                        val coldServer = BenchmarkWorkloadServer(
                            workload = workload,
                            assetNamespace = sharedAssetNamespace,
                        ).start()
                        try {
                            coldServer.beginRegionRezWindow(regionIndex = 0)
                            startActivityAndWait { intent ->
                                BenchmarkConfig.applyBenchmarkExtras(
                                    intent = intent,
                                    backend = backend,
                                    workload = workload,
                                    loginUrl = coldServer.loginUrl,
                                    filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                                )
                            }
                            val ready = BenchmarkConfig.waitForViewport(device)
                            if (!ready) {
                                val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                                    device = device,
                                    extraContext = "warm-prewarm backend=$backendLabel, workload=${workload.argValue}, " +
                                        coldServer.diagnosticSummary(),
                                )
                                assertTrue(
                                    "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                                        "during cold cache pre-warm ($diagnostics)",
                                    false,
                                )
                            }
                            val converged = coldServer.waitForRegionConvergence(
                                regionIndex = 0,
                                minFraction = 1.0,
                                timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                            )
                            val coldSnapshot = coldServer.regionRezSnapshot(0)
                            coldAssetFetchCount = coldServer.totalAssetFetchCount
                            Log.i(
                                TAG,
                                "Warm-login pre-warm $backendLabel/${workload.argValue}: converged=$converged, " +
                                    "fraction=${coldSnapshot.convergenceFraction}, coldAssetFetches=$coldAssetFetchCount, " +
                                    coldServer.diagnosticSummary(),
                            )
                            assertTrue(
                                "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} warm-login pre-warm " +
                                    "(${coldServer.diagnosticSummary()})",
                                coldServer.notFoundResponseCount == 0,
                            )
                            assertTrue(
                                "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} warm-login pre-warm " +
                                    "(${coldServer.diagnosticSummary()})",
                                coldServer.pbrMaterialNotFoundCount == 0,
                            )
                            assertTrue(
                                "Expected >= 90% cold asset convergence during $backendLabel/${workload.argValue} warm-login pre-warm " +
                                    "(fetched=${coldSnapshot.fetchedTotalUniqueAssets}/${coldSnapshot.expectedTotalAssets}, " +
                                    "fraction=${coldSnapshot.convergenceFraction}, ${coldServer.diagnosticSummary()})",
                                converged || coldSnapshot.convergenceFraction >= 0.90,
                            )
                            assertTrue(
                                "Expected positive HTTP asset fetches during cold pre-warm (was $coldAssetFetchCount)",
                                coldAssetFetchCount > 0,
                            )
                        } finally {
                            coldServer.close()
                        }
                        cachePrewarmed = true
                    }
                    killProcess()
                    pressHome()
                    activeServer?.close()
                    // Reuse sharedAssetNamespace across process restarts so on-disk caches serve
                    // textures, meshes, and materials without re-downloading.
                    activeServer = BenchmarkWorkloadServer(
                        workload = workload,
                        assetNamespace = sharedAssetNamespace,
                    ).start()
                    lastSnapshot = null
                },
            ) {
                val server = checkNotNull(activeServer) {
                    "Expected BenchmarkWorkloadServer to be started in setupBlock"
                }
                server.beginRegionRezWindow(regionIndex = 0)
                startActivityAndWait { intent ->
                    BenchmarkConfig.applyBenchmarkExtras(
                        intent = intent,
                        backend = backend,
                        workload = workload,
                        loginUrl = server.loginUrl,
                        filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                    )
                }
                val ready = BenchmarkConfig.waitForViewport(device)
                if (!ready) {
                    val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                        device = device,
                        extraContext = "warm-login backend=$backendLabel, workload=${workload.argValue}, " +
                            server.diagnosticSummary(),
                    )
                    assertTrue(
                        "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                            "and render world_surface_view during warm scene-rez ($diagnostics)",
                        false,
                    )
                }
                val arrived = server.waitForWarmLoginArrival(
                    expectedRegionIndex = 0,
                    minSeedCount = 1,
                    timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                )
                assertTrue(
                    "Expected warm login region arrival via /seed and CompleteAgentMovement " +
                        "($backendLabel/${workload.argValue}, ${server.diagnosticSummary()})",
                    arrived,
                )
                Thread.sleep(WARM_REZ_SETTLE_MS)
                val snapshot = server.regionRezSnapshot(0)
                lastSnapshot = snapshot
                val warmAssetFetchCount = server.totalAssetFetchCount
                Log.i(
                    TAG,
                    "Warm login rez $backendLabel/${workload.argValue}: warmAssetFetches=$warmAssetFetchCount " +
                        "vs coldAssetFetches=$coldAssetFetchCount, " +
                        "rez90Ms=${snapshot.rez90DurationMs}, rez100Ms=${snapshot.rez100DurationMs}, " +
                        server.diagnosticSummary(),
                )
                assertTrue(
                    "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} warm login rez " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} warm login rez " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                val maxWarmFetches = maxWarmRepeatFetchCeiling(coldAssetFetchCount)
                assertTrue(
                    "Expected warm login repeat HTTP asset fetches <= $maxWarmFetches " +
                        "(<= ${(MAX_WARM_REPEAT_FETCH_FRACTION * 100).toInt()}% of cold=$coldAssetFetchCount; " +
                        "observed warm=$warmAssetFetchCount, ${server.diagnosticSummary()})",
                    warmAssetFetchCount <= maxWarmFetches,
                )
            }
        } finally {
            activeServer?.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun measureWarmReturnTeleportRez(
        backend: BenchmarkBackend,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val workload = BenchmarkWorkload.TELEPORT_CHURN
        val backendLabel = formatBackendLabel(backend, filamentApi)
        assumeCaseAndVulkan(backend, workload, tier, filamentApi, backendLabel)

        val iterations = BenchmarkConfig
            .resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
            .coerceAtLeast(MIN_REZ_ITERATIONS)

        // Two regions: Region 0 is the cached home parcel and Region 1 is the away parcel.
        val server = BenchmarkWorkloadServer(
            workload = workload,
            regionCountOverride = 2,
            assetNamespace = UUID.randomUUID(),
        ).start()
        var lastSnapshot: RegionRezConvergenceSnapshot? = null
        val rezMetric = SceneRezMetric(
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
            allowZeroClientAssetSlicesForVramResidency = true,
        ) { lastSnapshot }
        var processResetForTest = false
        var coldHomeAssetFetches = 0
        var awayRegionWarmed = false

        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(rezMetric),
                compilationMode = CompilationMode.Partial(),
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    if (!processResetForTest || !BenchmarkConfig.isViewportReadyInForeground(device)) {
                        if (!processResetForTest) {
                            killProcess()
                            processResetForTest = true
                        }
                        pressHome()
                        server.beginRegionRezWindow(regionIndex = 0)
                        startActivityAndWait { intent ->
                            BenchmarkConfig.applyBenchmarkExtras(
                                intent = intent,
                                backend = backend,
                                workload = workload,
                                loginUrl = server.loginUrl,
                                filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                            )
                        }
                        val ready = BenchmarkConfig.waitForViewport(device)
                        if (!ready) {
                            val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                                device = device,
                                extraContext = "warm-return-setup backend=$backendLabel, workload=${workload.argValue}, " +
                                    server.diagnosticSummary(),
                            )
                            assertTrue(
                                "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                                    "before warm return-teleport rez ($diagnostics)",
                                false,
                            )
                        }
                        if (coldHomeAssetFetches == 0) {
                            val converged = server.waitForRegionConvergence(
                                regionIndex = 0,
                                minFraction = 1.0,
                                timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                            )
                            val homeSnapshot = server.regionRezSnapshot(0)
                            coldHomeAssetFetches = server.assetFetchCountForRegion(0)
                            assertTrue(
                                "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} home pre-warm " +
                                    "(${server.diagnosticSummary()})",
                                server.notFoundResponseCount == 0,
                            )
                            assertTrue(
                                "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} home pre-warm " +
                                    "(${server.diagnosticSummary()})",
                                server.pbrMaterialNotFoundCount == 0,
                            )
                            assertTrue(
                                "Expected >= 90% cold asset convergence on home parcel before warm return-teleport " +
                                    "(fetched=${homeSnapshot.fetchedTotalUniqueAssets}/${homeSnapshot.expectedTotalAssets}, " +
                                    "fraction=${homeSnapshot.convergenceFraction}, ${server.diagnosticSummary()})",
                                converged || homeSnapshot.convergenceFraction >= 0.90,
                            )
                            assertTrue(
                                "Expected positive HTTP asset fetches on cold home visit (was $coldHomeAssetFetches)",
                                coldHomeAssetFetches > 0,
                            )
                        }
                    } else {
                        BenchmarkConfig.dismissUpdateDialogIfPresent(device)
                        BenchmarkConfig.dismissCrashDialogIfPresent(device)
                    }
                    // Teleport out to the away region (Region 1) in setupBlock so measureBlock
                    // exclusively measures the warm return teleport back to cached Region 0.
                    if (server.activeRegion.index != 1) {
                        val awayRegion = server.regions[1]
                        val prevSeedCount = server.seedRequestCount
                        val prevCompletedTeleports = server.completedTeleportCount
                        server.beginRegionRezWindow(awayRegion.index)
                        BenchmarkConfig.triggerBenchmarkTeleport(
                            device = device,
                            regionName = awayRegion.name,
                            transitionFailureDetails = {
                                "away-setup region=${server.activeRegion.index}/${awayRegion.index}, " +
                                    "seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                                    "completedTeleports=${server.completedTeleportCount}/${prevCompletedTeleports + 1}, " +
                                    "routes=${server.teleportRouteDiagnostics()}"
                            },
                            waitForTransition = {
                                if (!awayRegionWarmed) {
                                    server.waitForRegionTransition(
                                        expectedRegionIndex = awayRegion.index,
                                        minSeedCount = prevSeedCount + 1,
                                        minCompletedTeleports = prevCompletedTeleports + 1,
                                    )
                                } else {
                                    server.waitForWarmRegionTransition(
                                        expectedRegionIndex = awayRegion.index,
                                        minSeedCount = prevSeedCount + 1,
                                        minCompletedTeleports = prevCompletedTeleports + 1,
                                    )
                                }
                            },
                        )
                        if (!awayRegionWarmed) {
                            val _ = server.waitForRegionConvergence(
                                regionIndex = awayRegion.index,
                                minFraction = 1.0,
                                timeoutMs = DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS,
                            )
                            awayRegionWarmed = true
                        }
                    }
                    lastSnapshot = null
                },
            ) {
                BenchmarkConfig.assertTargetAppInForeground(
                    device = device,
                    context = "$backendLabel/${workload.argValue} warm return-teleport rez",
                )
                val homeRegion = server.regions[0]
                val prevSeedCount = server.seedRequestCount
                val prevCompletedTeleports = server.completedTeleportCount
                val prevHomeAssetFetches = server.assetFetchCountForRegion(homeRegion.index)
                server.beginRegionRezWindow(homeRegion.index)
                BenchmarkConfig.triggerBenchmarkTeleport(
                    device = device,
                    regionName = homeRegion.name,
                    transitionFailureDetails = {
                        "warm-return region=${server.activeRegion.index}/${homeRegion.index}, " +
                            "seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                            "completedTeleports=${server.completedTeleportCount}/${prevCompletedTeleports + 1}, " +
                            "routes=${server.teleportRouteDiagnostics()}"
                    },
                    waitForTransition = {
                        server.waitForWarmRegionTransition(
                            expectedRegionIndex = homeRegion.index,
                            minSeedCount = prevSeedCount + 1,
                            minCompletedTeleports = prevCompletedTeleports + 1,
                        )
                    },
                )
                Thread.sleep(WARM_REZ_SETTLE_MS)
                val snapshot = server.regionRezSnapshot(homeRegion.index)
                lastSnapshot = snapshot
                val warmReturnAssetFetches = server.assetFetchCountForRegion(homeRegion.index) - prevHomeAssetFetches
                Log.i(
                    TAG,
                    "Warm return-teleport rez $backendLabel/${workload.argValue} -> region=${homeRegion.index}: " +
                        "warmDeltaFetches=$warmReturnAssetFetches vs coldHomeFetches=$coldHomeAssetFetches, " +
                        "rez90Ms=${snapshot.rez90DurationMs}, rez100Ms=${snapshot.rez100DurationMs}",
                )
                assertTrue(
                    "Expected zero HTTP 404 responses during $backendLabel/${workload.argValue} warm return-teleport rez " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses during $backendLabel/${workload.argValue} warm return-teleport rez " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                val maxWarmReturnFetches = maxWarmRepeatFetchCeiling(coldHomeAssetFetches)
                assertTrue(
                    "Expected warm return-teleport repeat HTTP asset fetches <= $maxWarmReturnFetches " +
                        "(<= ${(MAX_WARM_REPEAT_FETCH_FRACTION * 100).toInt()}% of coldHome=$coldHomeAssetFetches; " +
                        "observed warmDelta=$warmReturnAssetFetches, ${server.diagnosticSummary()})",
                    warmReturnAssetFetches <= maxWarmReturnFetches,
                )
            }
        } finally {
            server.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun assumeCaseAndVulkan(
        backend: BenchmarkBackend,
        workload: BenchmarkWorkload,
        tier: BenchmarkSuiteTier,
        filamentApi: BenchmarkFilamentApi?,
        backendLabel: String,
    ) {
        assumeTrue(
            "Skipping $backendLabel/${workload.argValue} scene-rez due to suiteTier/backend/filamentApi/workload filter",
            BenchmarkConfig.shouldRunCase(
                backend = backend,
                workload = workload,
                tier = tier,
                filamentApi = filamentApi,
            ),
        )
        val isFilamentVulkan = backend == BenchmarkBackend.FILAMENT_VULKAN ||
            (backend == BenchmarkBackend.FILAMENT && filamentApi == BenchmarkFilamentApi.VULKAN)
        if (isFilamentVulkan) {
            val probe = BenchmarkConfig.probeHardwareVulkan11Support(
                InstrumentationRegistry.getInstrumentation().targetContext,
            )
            val emulatorMessage = "Filament Vulkan scene-rez benchmark ($backendLabel/${workload.argValue}) " +
                "is running on a software emulator / swiftshader_indirect"
            val hardwareVulkanMessage = "Filament Vulkan scene-rez benchmark ($backendLabel/${workload.argValue}) " +
                "hardware Vulkan 1.1+ unavailable or denylisted " +
                "(vulkan11=${probe.isVulkan11OrHigher}, hwLevel=${probe.hardwareLevel}, " +
                "denylisted=${probe.isDenylisted}, model=${probe.deviceModel}, board=${probe.board})"
            if (BenchmarkConfig.resolveRequireHardwareVulkan()) {
                assertTrue(
                    "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), but $emulatorMessage",
                    !probe.isSoftwareEmulator,
                )
                assertTrue(
                    "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), but $hardwareVulkanMessage",
                    probe.isHardwareVulkan11Supported,
                )
            } else {
                assumeTrue("Skipping $emulatorMessage", !probe.isSoftwareEmulator)
                assumeTrue("Skipping $hardwareVulkanMessage", probe.isHardwareVulkan11Supported)
            }
        }
    }

    companion object {
        private const val TAG = "SceneRezBenchmark"
        private const val MIN_REZ_ITERATIONS = 5
        private const val DEFAULT_REZ_CONVERGENCE_TIMEOUT_MS = 20_000L
        internal const val COLD_REZ_DECODE_SETTLE_MS = 1_500L
        private const val WARM_REZ_SETTLE_MS = 3_000L
        internal const val MAX_WARM_REPEAT_FETCH_FRACTION = 0.20

        internal fun maxWarmRepeatFetchCeiling(coldFetchCount: Int): Int {
            if (coldFetchCount <= 1) return 0
            return floor(coldFetchCount * MAX_WARM_REPEAT_FETCH_FRACTION)
                .toInt()
                .coerceIn(0, coldFetchCount - 1)
        }

        private fun formatBackendLabel(
            backend: BenchmarkBackend,
            filamentApi: BenchmarkFilamentApi?,
        ): String = if (backend == BenchmarkBackend.FILAMENT && filamentApi != null) {
            "${backend.argValue}-${filamentApi.argValue}"
        } else {
            backend.argValue
        }
    }
}
