package app.linkpoint.macrobenchmark

import android.util.Log
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures Compose login UI and 3D viewport camera-pan frame pacing
 * (P50, P90, P95, P99 frame durations and overruns) using [ResilientFrameTimingMetric]
 * across `RenderEngineBackend.FILAMENT` (OpenGL ES & Vulkan) and `RenderEngineBackend.OPENGL_ES`
 * and across multi-tier deterministic workloads (`local`, `sparse-baseline`,
 * `dense-pbr`, `crowded-avatars`, `teleport-churn`).
 *
 * Primary cases run with [CompilationMode.Partial] backed by `app/src/main/baseline-prof.txt`,
 * with a [CompilationMode.None] login-screen smoke case for uncompiled comparison.
 *
 * Filter execution with instrumentation arguments:
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.backend=opengl_es
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.backend=filament_vulkan
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.filamentApi=vulkan
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.workload=dense-pbr
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.benchmark.suiteTier=pr
 *   -Pandroid.testInstrumentationRunnerArguments.linkpoint.requireHardwareVulkan=true
 */
@RunWith(AndroidJUnit4::class)
class FrameTimingBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun loginScreenFrameTiming() {
        assumeTrue(
            "Skipping loginScreenFrameTiming due to benchmark filter",
            BenchmarkConfig.shouldRunCase(tier = BenchmarkSuiteTier.PR),
        )
        measureLoginScreen(CompilationMode.Partial())
    }

    @Test
    fun loginScreenFrameTimingUncompiled() {
        assumeTrue(
            "Skipping loginScreenFrameTimingUncompiled on PR tier or benchmark filter",
            BenchmarkConfig.shouldRunCase(tier = BenchmarkSuiteTier.FULL),
        )
        measureLoginScreen(CompilationMode.None())
    }

    @Test
    fun viewportFilamentLocalFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.LOCAL,
            tier = BenchmarkSuiteTier.PR,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanLocalFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.LOCAL,
            tier = BenchmarkSuiteTier.PR,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesLocalFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.LOCAL,
            tier = BenchmarkSuiteTier.PR,
        )
    }

    @Test
    fun viewportFilamentDensePbrFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.PR,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanDensePbrFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.PR,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesDensePbrFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.DENSE_PBR,
            tier = BenchmarkSuiteTier.PR,
        )
    }

    @Test
    fun viewportFilamentSparseBaselineFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.SPARSE_BASELINE,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanSparseBaselineFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.SPARSE_BASELINE,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesSparseBaselineFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.SPARSE_BASELINE,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun viewportFilamentCrowdedAvatarsFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.CROWDED_AVATARS,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanCrowdedAvatarsFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.CROWDED_AVATARS,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesCrowdedAvatarsFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.CROWDED_AVATARS,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun viewportFilamentTeleportChurnFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.TELEPORT_CHURN,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanTeleportChurnFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.TELEPORT_CHURN,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesTeleportChurnFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.TELEPORT_CHURN,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun viewportFilamentHeavyCombinedFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanHeavyCombinedFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesHeavyCombinedFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.HEAVY_COMBINED,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    @Test
    fun viewportFilamentRegionCrossingFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.REGION_CROSSING,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.OPENGL_ES,
        )
    }

    @Test
    fun viewportFilamentVulkanRegionCrossingFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.FILAMENT,
            workload = BenchmarkWorkload.REGION_CROSSING,
            tier = BenchmarkSuiteTier.FULL,
            filamentApi = BenchmarkFilamentApi.VULKAN,
        )
    }

    @Test
    fun viewportGlesRegionCrossingFrameTiming() {
        measureViewportWorkload(
            backend = BenchmarkBackend.OPENGL_ES,
            workload = BenchmarkWorkload.REGION_CROSSING,
            tier = BenchmarkSuiteTier.FULL,
        )
    }

    private fun measureLoginScreen(compilationMode: CompilationMode) {
        val iterations = BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
        var iterationIndex = 0
        var processResetForTest = false
        try {
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(ResilientFrameTimingMetric()),
                compilationMode = compilationMode,
                iterations = iterations,
                startupMode = null,
                setupBlock = {
                    BenchmarkConfig.grantNotificationPermission(device)
                    if (!processResetForTest || !BenchmarkConfig.isLoginScreenReadyInForeground(device)) {
                        if (!processResetForTest) {
                            killProcess()
                            processResetForTest = true
                        }
                        pressHome()
                        startActivityAndWait { intent ->
                            BenchmarkConfig.applyBenchmarkModeExtras(intent)
                        }
                        val loginReady = BenchmarkConfig.waitForLoginScreen(device)
                        if (!loginReady) {
                            val diagnostics = BenchmarkConfig.captureDiagnosticSummary(device)
                            assertTrue(
                                "Expected Linkpoint login screen to appear before measuring frame timing ($diagnostics)",
                                false,
                            )
                        }
                    }
                    BenchmarkConfig.dismissUpdateDialogIfPresent(device)
                    BenchmarkConfig.dismissCrashDialogIfPresent(device)
                    BenchmarkConfig.closeLoginGridMenuIfOpen(device)
                    BenchmarkConfig.dismissImeIfOpen(device)
                    BenchmarkConfig.ensureLoginTopVisible(device)
                },
            ) {
                iterationIndex += 1
                BenchmarkConfig.assertTargetAppInForeground(device, "loginScreenFrameTiming iter=$iterationIndex")
                val targetPresetTag = if (iterationIndex % 2 == 1) {
                    BenchmarkConfig.TAG_LOGIN_PRESET_GRID_LOCAL
                } else {
                    BenchmarkConfig.TAG_LOGIN_PRESET_GRID_AGNI
                }
                val presetGridChip =
                    device.findObject(By.res(targetPresetTag))
                        ?: device.wait(Until.findObject(By.res(targetPresetTag)), 2_000L)
                        ?: throw AssertionError(
                            "Expected $targetPresetTag during loginScreenFrameTiming " +
                                "(${BenchmarkConfig.captureDiagnosticSummary(device)})",
                        )
                presetGridChip.click()
                device.waitForIdle()
                val baseName = BenchmarkConfig.resolveAvatarName()
                val typedName = if (iterationIndex % 2 == 1) baseName else "$baseName $iterationIndex"
                BenchmarkConfig.setTextSafely(
                    device = device,
                    resourceTag = BenchmarkConfig.TAG_LOGIN_NAME_INPUT,
                    value = typedName,
                )
                BenchmarkConfig.dismissImeIfOpen(device)
                val scrollDownContainer =
                    BenchmarkConfig.findLoginScrollContainer(device)
                        ?: throw AssertionError(
                            "Expected ${BenchmarkConfig.TAG_LOGIN_SCROLL_CONTAINER} during loginScreenFrameTiming " +
                                "(${BenchmarkConfig.captureDiagnosticSummary(device)})",
                        )
                val _ = scrollDownContainer.scroll(Direction.DOWN, 0.8f)
                device.waitForIdle()
                BenchmarkConfig.findLoginScrollContainer(device)?.let { scrollable ->
                    val _ = scrollable.fling(Direction.DOWN)
                    device.waitForIdle()
                }
                BenchmarkConfig.findLoginScrollContainer(device)?.let { scrollable ->
                    val _ = scrollable.scroll(Direction.UP, 0.8f)
                    device.waitForIdle()
                }
                BenchmarkConfig.findLoginScrollContainer(device)?.let { scrollable ->
                    val _ = scrollable.fling(Direction.UP)
                    device.waitForIdle()
                }
            }
        } finally {
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun measureViewportWorkload(
        backend: BenchmarkBackend,
        workload: BenchmarkWorkload,
        tier: BenchmarkSuiteTier,
        compilationMode: CompilationMode = CompilationMode.Partial(),
        filamentApi: BenchmarkFilamentApi? = null,
    ) {
        val backendLabel = if (backend == BenchmarkBackend.FILAMENT && filamentApi != null) {
            "${backend.argValue}-${filamentApi.argValue}"
        } else {
            backend.argValue
        }
        assumeTrue(
            "Skipping $backendLabel/${workload.argValue} due to suiteTier/backend/filamentApi/workload filter",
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
            val emulatorMessage = "Filament Vulkan benchmark ($backendLabel/${workload.argValue}) " +
                "is running on a software emulator / swiftshader_indirect"
            val hardwareVulkanMessage = "Filament Vulkan benchmark ($backendLabel/${workload.argValue}) " +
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
        // Enforce at least 5 iterations across all backends (OpenGL ES, Filament, and Filament
        // Vulkan) so emulator and physical runs always meet report_benchmarks.py's minSamples=5
        // floor even when instrumentation arguments request fewer iterations.
        val minIterations = resolveMinIterations(
            backend = backend,
            requireHardwareVulkan = BenchmarkConfig.resolveRequireHardwareVulkan(),
        )
        val iterations =
            BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
                .coerceAtLeast(minIterations)
        val server = if (workload == BenchmarkWorkload.LOCAL) {
            null
        } else {
            BenchmarkWorkloadServer(workload = workload).start()
        }
        try {
            val frameTimingMetric = ResilientFrameTimingMetric()
            var teleportStep = 0
            var processResetForTest = false
            benchmarkRule.measureRepeated(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                metrics = listOf(frameTimingMetric),
                compilationMode = compilationMode,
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
                                loginUrl = server?.loginUrl,
                                filamentApi = filamentApi ?: BenchmarkFilamentApi.AUTO,
                            )
                        }
                        val ready = if (workload == BenchmarkWorkload.LOCAL) {
                            BenchmarkConfig.loginToMockGridAndWaitForViewport(device)
                        } else {
                            BenchmarkConfig.waitForViewport(device)
                        }
                        if (!ready) {
                            val diagnostics = BenchmarkConfig.captureDiagnosticSummary(
                                device = device,
                                extraContext = buildString {
                                    append("backend=$backendLabel, workload=${workload.argValue}")
                                    if (server != null) {
                                        append(", ${server.diagnosticSummary()}")
                                    }
                                },
                            )
                            assertTrue(
                                "Expected Linkpoint to connect ($backendLabel/${workload.argValue}) " +
                                    "and render world_surface_view ($diagnostics)",
                                false,
                            )
                        }
                    } else {
                        BenchmarkConfig.dismissUpdateDialogIfPresent(device)
                        BenchmarkConfig.dismissCrashDialogIfPresent(device)
                    }
                },
            ) {
                BenchmarkConfig.assertTargetAppInForeground(
                    device = device,
                    context = "$backendLabel/${workload.argValue} measureBlock",
                )
                if (workload == BenchmarkWorkload.TELEPORT_CHURN && server != null) {
                    teleportStep += 1
                    val nextRegion = server.regions[teleportStep % server.regions.size]
                    val prevSeedCount = server.seedRequestCount
                    val prevCompletedTeleports = server.completedTeleportCount
                    BenchmarkConfig.triggerBenchmarkTeleport(
                        device = device,
                        regionName = nextRegion.name,
                        transitionFailureDetails = {
                            "region=${server.activeRegion.index}/${nextRegion.index}, " +
                                "seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                                "completedTeleports=${server.completedTeleportCount}/${prevCompletedTeleports + 1}, " +
                                "targetTextures=${server.textureFetchCountForRegion(nextRegion.index)}/1, " +
                                "targetMeshes=${server.meshFetchCountForRegion(nextRegion.index)}/1, " +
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
                }
                if (workload == BenchmarkWorkload.REGION_CROSSING && server != null) {
                    teleportStep += 1
                    val sourceRegionIndex = server.activeRegion.index
                    val candidateIndex = teleportStep % server.regions.size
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
                            "during $backendLabel/${workload.argValue} (${server.diagnosticSummary()})",
                        server.waitForChildCircuitPrewarm(targetRegionIndex),
                    )
                    val prevSeedCount = server.seedRequestCount
                    val prevCompletedCrossings = server.completedRegionCrossingCount
                    server.triggerRegionCrossing(
                        targetRegionIndex = targetRegionIndex,
                        sourceRegionIndex = sourceRegionIndex,
                    )
                    assertTrue(
                        "Expected CrossedRegion handoff to region $targetRegionIndex during $backendLabel/${workload.argValue} " +
                            "(active=${server.activeRegion.index}, seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                            "crossings=${server.completedRegionCrossingCount}/${prevCompletedCrossings + 1}, " +
                            "targetTextures=${server.textureFetchCountForRegion(targetRegionIndex)}/1, " +
                            "targetMeshes=${server.meshFetchCountForRegion(targetRegionIndex)}/1, " +
                            "${server.diagnosticSummary()})",
                        server.waitForRegionCrossingTransition(
                            expectedRegionIndex = targetRegionIndex,
                            minSeedCount = prevSeedCount + 1,
                            minCompletedCrossings = prevCompletedCrossings + 1,
                        ),
                    )
                }
                BenchmarkConfig.performViewportCameraPan(device)
            }
            val rendererFrameCount = frameTimingMetric.totalRendererFrameCount
            assertTrue(
                "Expected non-zero rendererFrameCount (Linkpoint.Frame slices) during " +
                    "$backendLabel/${workload.argValue} " +
                    "(rendererFrameCount=$rendererFrameCount, last=${frameTimingMetric.lastRendererFrameCount}, " +
                    "${server?.diagnosticSummary() ?: "local"})",
                rendererFrameCount > 0,
            )
            if (server != null) {
                Log.i(
                    "FrameTimingBenchmark",
                    "Completed $backendLabel/${workload.argValue}: " +
                        "manifestVersion=${server.manifestVersion}, tier=${server.tierSpec.id}, " +
                        "executionMode=${server.executionMode}, " +
                        "rendererFrameCount=$rendererFrameCount, ${server.diagnosticSummary()}",
                )
                assertTrue(
                    "Expected zero HTTP 404 responses for $backendLabel/${workload.argValue} " +
                        "(${server.diagnosticSummary()})",
                    server.notFoundResponseCount == 0,
                )
                assertTrue(
                    "Expected zero PBR material 404 responses for $backendLabel/${workload.argValue} " +
                        "(${server.diagnosticSummary()})",
                    server.pbrMaterialNotFoundCount == 0,
                )
                assertTrue(
                    "Expected non-zero textureHits during $backendLabel/${workload.argValue} " +
                        "(${server.diagnosticSummary()})",
                    server.textureHits > 0,
                )
                verifyMeshHits(
                    meshCount = server.tierSpec.meshCount,
                    meshHits = server.meshHits,
                    context = "$backendLabel/${workload.argValue}",
                    summary = server.diagnosticSummary(),
                )
                if (server.tierSpec.usesPbrMaterials) {
                    assertTrue(
                        "Expected non-zero ViewerAsset PBR material fetches during " +
                            "$backendLabel/${workload.argValue} (${server.diagnosticSummary()})",
                        server.pbrMaterialFetchCount > 0,
                    )
                }
                assertTrue(
                    "Expected non-zero RenderMaterials legacy material fetches during " +
                        "$backendLabel/${workload.argValue} (${server.diagnosticSummary()})",
                    server.legacyMaterialFetchCount > 0,
                )
                if (workload == BenchmarkWorkload.TELEPORT_CHURN) {
                    verifyTeleportChurnTelemetry(
                        server = server,
                        minExpectedRegions = minOf(server.regions.size, 2),
                        context = "${backend.argValue}/${workload.argValue}",
                    )
                }
                if (workload == BenchmarkWorkload.REGION_CROSSING) {
                    verifyRegionCrossingTelemetry(
                        server = server,
                        minExpectedRegions = minOf(server.regions.size, 2),
                        context = "$backendLabel/${workload.argValue}",
                    )
                }
                if (workload == BenchmarkWorkload.HEAVY_COMBINED) {
                    assertTrue(
                        "Expected heavy-combined remoteAvatarCount >= 10 (was ${server.tierSpec.remoteAvatarCount})",
                        server.tierSpec.remoteAvatarCount >= 10,
                    )
                    assertTrue(
                        "Expected 1024px texture fetches during $backendLabel/${workload.argValue} " +
                            "(observedDims=${server.fetchedTextureDimensionsForRegion(0)}, ${server.diagnosticSummary()})",
                        server.hasFetchedTextureDimension(1024),
                    )
                }
            }
        } finally {
            server?.close()
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    companion object {
        private const val MIN_FRAME_ITERATIONS = 5
        private const val MIN_GLES_FRAME_ITERATIONS = MIN_FRAME_ITERATIONS
        private const val MIN_HARDWARE_FRAME_ITERATIONS = MIN_FRAME_ITERATIONS

        internal fun resolveMinIterations(
            backend: BenchmarkBackend,
            requireHardwareVulkan: Boolean,
        ): Int = when {
            backend == BenchmarkBackend.OPENGL_ES -> MIN_GLES_FRAME_ITERATIONS

            requireHardwareVulkan &&
                (backend == BenchmarkBackend.FILAMENT || backend == BenchmarkBackend.FILAMENT_VULKAN) ->
                MIN_HARDWARE_FRAME_ITERATIONS

            else -> MIN_FRAME_ITERATIONS
        }

        internal fun verifyMeshHits(
            meshCount: Int,
            meshHits: Int,
            context: String,
            summary: String,
        ) {
            if (meshCount > 0) {
                assertTrue(
                    "Expected non-zero meshHits during $context ($summary)",
                    meshHits > 0,
                )
            } else {
                assertTrue(
                    "Expected zero meshHits for zero-mesh workload during $context ($summary)",
                    meshHits == 0,
                )
            }
        }

        internal fun verifyTeleportChurnTelemetry(
            server: BenchmarkWorkloadServer,
            minExpectedRegions: Int = 2,
            context: String = "teleport-churn",
        ) {
            val requiredRegions = minExpectedRegions.coerceAtLeast(2)
            val summary = server.diagnosticSummary()
            assertTrue(
                "Expected seedRequestCount > 1 during $context to prove multi-region capability turnover " +
                    "(seedRequestCount=${server.seedRequestCount}, completedTeleports=${server.completedTeleportCount}, $summary)",
                server.seedRequestCount > 1,
            )
            assertTrue(
                "Expected at least one completed teleport transition during $context " +
                    "(completedTeleports=${server.completedTeleportCount}, $summary)",
                server.completedTeleportCount >= 1,
            )
            assertTrue(
                "Expected texture fetches from >= $requiredRegions distinct regions during $context " +
                    "(distinctTextureRegions=${server.distinctRegionsWithTextureFetches}, $summary)",
                server.distinctTextureRegionsCount >= requiredRegions,
            )
            assertTrue(
                "Expected mesh fetches from >= $requiredRegions distinct regions during $context " +
                    "(distinctMeshRegions=${server.distinctRegionsWithMeshFetches}, $summary)",
                server.distinctMeshRegionsCount >= requiredRegions,
            )
        }

        internal fun verifyRegionCrossingTelemetry(
            server: BenchmarkWorkloadServer,
            minExpectedRegions: Int = 2,
            context: String = "region-crossing",
        ) {
            val requiredRegions = minExpectedRegions.coerceAtLeast(2)
            val summary = server.diagnosticSummary()
            assertTrue(
                "Expected at least one pre-warmed child circuit via EnableSimulator during $context " +
                    "(childPrewarmCount=${server.childPrewarmCount}, $summary)",
                server.childPrewarmCount >= 1,
            )
            assertTrue(
                "Expected at least one completed CrossedRegion handoff during $context " +
                    "(completedCrossings=${server.completedRegionCrossingCount}, $summary)",
                server.completedRegionCrossingCount >= 1,
            )
            assertTrue(
                "Expected zero TeleportFinish fallbacks during $context " +
                    "(completedTeleports=${server.completedTeleportCount}, $summary)",
                server.completedTeleportCount == 0,
            )
            assertTrue(
                "Expected seedRequestCount > 1 during $context to prove multi-region capability turnover " +
                    "(seedRequestCount=${server.seedRequestCount}, $summary)",
                server.seedRequestCount > 1,
            )
            assertTrue(
                "Expected texture fetches from >= $requiredRegions distinct regions during $context " +
                    "(distinctTextureRegions=${server.distinctRegionsWithTextureFetches}, $summary)",
                server.distinctTextureRegionsCount >= requiredRegions,
            )
            assertTrue(
                "Expected mesh fetches from >= $requiredRegions distinct regions during $context " +
                    "(distinctMeshRegions=${server.distinctRegionsWithMeshFetches}, $summary)",
                server.distinctMeshRegionsCount >= requiredRegions,
            )
        }
    }
}
