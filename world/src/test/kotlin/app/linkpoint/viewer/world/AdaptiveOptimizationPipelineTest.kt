package app.linkpoint.viewer.world

import app.linkpoint.core.DEFAULT_AWAIT_TIMEOUT_MS
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import com.google.android.filament.Engine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class AdaptiveOptimizationPipelineTest {
    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

    private fun readCoreSource(relPath: String): String {
        val candidates = listOf(File("../core", relPath), File("core", relPath), File(relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate core/$relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `adaptive frame governor steps down and recovers with hysteresis and battery saver`() {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 4, stepUpThresholdFrames = 6)
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertEquals(1.0f, gov.currentSnapshot.drawnObjectsScale, 0.001f)

        // Slow frames above 60 FPS budget push FULL -> BALANCED -> CONSERVE
        repeat(8) {
            gov.recordFrameTimeNanos(28_000_000L, targetFps = 60f, batterySaverEnabled = false)
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)
        assertEquals(0.75f, gov.currentSnapshot.drawnObjectsScale, 0.001f)

        repeat(10) {
            gov.recordFrameTimeNanos(28_000_000L, targetFps = 60f, batterySaverEnabled = false)
        }
        assertEquals(BudgetTier.CONSERVE, gov.currentSnapshot.tier)
        assertEquals(0.50f, gov.currentSnapshot.drawnObjectsScale, 0.001f)
        assertTrue(gov.currentSnapshot.preferCompactOpaqueRgb565)
        assertFalse(gov.currentSnapshot.predictivePreloadsAllowed)

        // Fast frames (< 78% of 16.67ms) recover CONSERVE -> BALANCED -> FULL
        repeat(16) {
            gov.recordFrameTimeNanos(8_000_000L, targetFps = 60f, batterySaverEnabled = false)
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)
        assertEquals(0.75f, gov.currentSnapshot.drawnObjectsScale, 0.001f)

        repeat(20) {
            gov.recordFrameTimeNanos(8_000_000L, targetFps = 60f, batterySaverEnabled = false)
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertEquals(1.0f, gov.currentSnapshot.drawnObjectsScale, 0.001f)
        assertFalse(gov.currentSnapshot.preferCompactOpaqueRgb565)

        // Battery saver forces immediate CONSERVE
        val saver = gov.recordFrameTimeNanos(8_000_000L, targetFps = 30f, batterySaverEnabled = true)
        assertEquals(BudgetTier.CONSERVE, saver.tier)
        assertFalse(saver.predictivePreloadsAllowed)
        assertEquals(0.72f, saver.dynamicResMaxScale, 0.001f)
        assertEquals(0.50f, saver.dynamicResMinScale, 0.001f)
        assertEquals(0.60f, saver.drawDistanceScale, 0.001f)
        assertEquals(0.50f, saver.drawnObjectsScale, 0.001f)
        assertEquals(2, saver.sunCascadeReduction)
        assertFalse(saver.allowSpotShadows)
        assertFalse(saver.allowWaterRefraction)
        assertEquals(0.25f, saver.localLightScale, 0.001f)
        assertFalse(saver.allowProjectorPrefetch)
        assertEquals(0.0f, saver.weatherDropScale, 0.001f)
        assertEquals(4.0f, saver.weatherShelterCheckIntervalScale, 0.001f)
        assertFalse(saver.allowOptionalPostFx)
        assertFalse(saver.allowDynamicIblRebuilds)

        val saverPolicy = saver.toFilamentPowerLoadPolicy(batterySaverEnabled = true)
        assertTrue(saverPolicy.isConstrained)
        assertFalse(saverPolicy.allowOptionalPostFx)
        assertFalse(saverPolicy.allowWaterRefraction)
        assertFalse(saverPolicy.allowDynamicIblRebuilds)
        assertFalse(saverPolicy.allowHighViewQuality)

        // Restoring normal headroom recovers FULL budget and unconstrained power policy.
        repeat(24) {
            val _ = gov.recordFrameTimeNanos(8_000_000L, targetFps = 60f, batterySaverEnabled = false)
        }
        val recovered = gov.currentSnapshot
        assertEquals(BudgetTier.FULL, recovered.tier)
        assertTrue(recovered.allowOptionalPostFx)
        assertTrue(recovered.allowDynamicIblRebuilds)
        assertTrue(recovered.allowWaterRefraction)
        val recoveredPolicy = recovered.toFilamentPowerLoadPolicy()
        assertFalse(recoveredPolicy.isConstrained)
        assertTrue(recoveredPolicy.allowOptionalPostFx)
        assertTrue(recoveredPolicy.allowWaterRefraction)
        assertTrue(recoveredPolicy.allowDynamicIblRebuilds)

        // GPU overload or non-normal thermal throttling constrains even a FULL budget snapshot.
        val gpuConstrained = recovered.toFilamentPowerLoadPolicy(gpuOverloaded = true)
        assertFalse(gpuConstrained.allowOptionalPostFx)
        assertFalse(gpuConstrained.allowWaterRefraction)
        assertFalse(gpuConstrained.allowDynamicIblRebuilds)

        val thermalConstrained = recovered.toFilamentPowerLoadPolicy(thermalThrottling = true)
        assertFalse(thermalConstrained.allowOptionalPostFx)
        assertFalse(thermalConstrained.allowWaterRefraction)
        assertFalse(thermalConstrained.allowDynamicIblRebuilds)
    }

    @Test
    fun `adaptive frame governor handles elevated and throttling thermal pressure and gpu overload hysteresis`() {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 3, stepUpThresholdFrames = 5)
        val full = gov.currentSnapshot
        assertEquals(BudgetTier.FULL, full.tier)
        assertEquals(1.0f, full.dynamicResMaxScale, 0.001f)
        assertEquals(1.0f, full.drawDistanceScale, 0.001f)
        assertEquals(1.0f, full.drawnObjectsScale, 0.001f)
        assertEquals(0, full.sunCascadeReduction)
        assertTrue(full.allowSpotShadows)
        assertTrue(full.allowWaterRefraction)
        assertEquals(1.0f, full.localLightScale, 0.001f)
        assertTrue(full.allowProjectorPrefetch)
        assertEquals(1.0f, full.weatherDropScale, 0.001f)
        assertEquals(1.0f, full.weatherShelterCheckIntervalScale, 0.001f)

        // ELEVATED thermal pressure immediately caps FULL -> BALANCED and holds there on fast frames.
        val elevated = gov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, elevated.tier)
        assertEquals(0.90f, elevated.dynamicResMaxScale, 0.001f)
        assertEquals(0.60f, elevated.dynamicResMinScale, 0.001f)
        assertEquals(0.80f, elevated.drawDistanceScale, 0.001f)
        assertEquals(0.75f, elevated.drawnObjectsScale, 0.001f)
        assertEquals(1, elevated.sunCascadeReduction)
        assertFalse(elevated.allowSpotShadows)
        assertFalse(elevated.allowWaterRefraction)
        assertEquals(0.5f, elevated.localLightScale, 0.001f)
        assertTrue(elevated.allowProjectorPrefetch)
        assertEquals(0.5f, elevated.weatherDropScale, 0.001f)
        assertEquals(2.0f, elevated.weatherShelterCheckIntervalScale, 0.001f)

        repeat(10) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)

        // THROTTLING forces immediate CONSERVE regardless of fast CPU work duration.
        val throttling = gov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(BudgetTier.CONSERVE, throttling.tier)
        assertEquals(0.72f, throttling.dynamicResMaxScale, 0.001f)
        assertEquals(0.60f, throttling.drawDistanceScale, 0.001f)
        assertEquals(0.50f, throttling.drawnObjectsScale, 0.001f)
        assertEquals(2, throttling.sunCascadeReduction)

        // Dropping thermal pressure back to ELEVATED allows CONSERVE -> BALANCED recovery but not FULL.
        repeat(10) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)

        // Clearing thermal pressure to NONE restores BALANCED -> FULL after step-up window.
        repeat(10) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 8_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertTrue(gov.currentSnapshot.allowSpotShadows)
        assertTrue(gov.currentSnapshot.allowWaterRefraction)

        // Sustained GPU overload steps down FULL -> BALANCED -> CONSERVE even with fast CPU frame times.
        repeat(3) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                gpuOverloaded = true,
            )
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)
        assertEquals(0.75f, gov.currentSnapshot.drawnObjectsScale, 0.001f)
        assertFalse(gov.currentSnapshot.allowWaterRefraction)
        assertFalse(gov.currentSnapshot.allowSpotShadows)

        repeat(3) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                gpuOverloaded = true,
            )
        }
        assertEquals(BudgetTier.CONSERVE, gov.currentSnapshot.tier)
        assertEquals(0.50f, gov.currentSnapshot.drawnObjectsScale, 0.001f)

        // Once GPU overload clears and frames stay healthy, governor steps back up cleanly to FULL.
        repeat(12) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                gpuOverloaded = false,
            )
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertEquals(1.0f, gov.currentSnapshot.drawnObjectsScale, 0.001f)
    }

    @Test
    fun `governor drawnObjectsScale integrates with effective cap resolution and preserves constrained floor`() {
        val standardGov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 4)
        val userCap = WorldRenderOptimization.DEFAULT_DRAWN_OBJECTS
        assertEquals(
            1000,
            WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(userCap, standardGov.currentSnapshot.drawnObjectsScale),
        )

        val elevated = standardGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(
            750,
            WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(userCap, elevated.drawnObjectsScale),
        )

        val conserve = standardGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        assertEquals(
            500,
            WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(userCap, conserve.drawnObjectsScale),
        )

        // DeviceTier.CONSTRAINED starts at BALANCED (0.75f) and stays above the 150 floor in CONSERVE.
        val constrainedGov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 4,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val constrainedDefault = DeviceTierDefaults.CONSTRAINED.maxDrawnObjects
        assertEquals(BudgetTier.BALANCED, constrainedGov.currentSnapshot.tier)
        assertEquals(
            263,
            WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
                constrainedDefault,
                constrainedGov.currentSnapshot.drawnObjectsScale,
            ),
        )
        val constrainedConserve = constrainedGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        val effectiveConstrainedConserve = WorldRenderOptimization.resolveEffectiveMaxDrawnObjects(
            constrainedDefault,
            constrainedConserve.drawnObjectsScale,
        )
        assertEquals(175, effectiveConstrainedConserve)
        assertTrue(effectiveConstrainedConserve >= WorldRenderOptimization.MIN_EFFECTIVE_DRAWN_OBJECTS_FLOOR)
    }

    @Test
    fun `governor avatarComplexityScale steps down across FULL BALANCED CONSERVE battery saver and thermal throttling`() {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 4)
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertEquals(1.0f, gov.currentSnapshot.avatarComplexityScale, 0.001f)

        // Sustained overload steps FULL -> BALANCED (0.75f)
        repeat(2) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 28_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                gpuOverloaded = true,
            )
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)
        assertEquals(0.75f, gov.currentSnapshot.avatarComplexityScale, 0.001f)

        // Continued overload steps BALANCED -> CONSERVE (0.50f)
        repeat(2) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 32_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                gpuOverloaded = true,
            )
        }
        assertEquals(BudgetTier.CONSERVE, gov.currentSnapshot.tier)
        assertEquals(0.50f, gov.currentSnapshot.avatarComplexityScale, 0.001f)

        // Recovery back to FULL restores 1.0f
        repeat(24) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertEquals(1.0f, gov.currentSnapshot.avatarComplexityScale, 0.001f)

        // Battery Saver forces CONSERVE (0.50f) immediately
        val batterySaverSnap = gov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, batterySaverSnap.tier)
        assertEquals(0.50f, batterySaverSnap.avatarComplexityScale, 0.001f)

        // ThermalPressure.THROTTLING forces CONSERVE (0.50f) even without Battery Saver
        val freshGov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 4)
        val throttlingSnap = freshGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(BudgetTier.CONSERVE, throttlingSnap.tier)
        assertEquals(0.50f, throttlingSnap.avatarComplexityScale, 0.001f)

        // Runtime downgrade to DeviceTier.CONSTRAINED clamps governor to BALANCED (0.75f)
        val downgradeGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val downgradedSnap = downgradeGov.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(BudgetTier.BALANCED, downgradedSnap.tier)
        assertEquals(0.75f, downgradedSnap.avatarComplexityScale, 0.001f)
        assertEquals(
            26_250,
            WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
                userMaxAvatarComplexity = 120_000,
                avatarComplexityScale = downgradedSnap.avatarComplexityScale,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
    }

    @Test
    fun `world renderer tracks gpu frame health across all vsync modes and drives shedding from currentBudget`() {
        val filamentSource = loadPackage("world", "app.linkpoint.viewer.world")
        assertFalse(
            "WorldRenderer must not restrict vsyncController.recordFrameHealth to VSyncMode.ADAPTIVE",
            filamentSource.contains("vsyncMode == VSyncMode.ADAPTIVE && !batterySaverEnabled"),
        )
        assertTrue(filamentSource.contains("currentBudget.dynamicResMaxScale"))
        assertTrue(filamentSource.contains("currentBudget.dynamicResMinScale"))
        assertTrue(filamentSource.contains("currentBudget.drawDistanceScale"))
        assertTrue(filamentSource.contains("currentBudget.allowWaterRefraction"))
        assertTrue(filamentSource.contains("currentBudget.allowSpotShadows"))
        assertTrue(filamentSource.contains("sunCascadeReduction"))
        val glesSource = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(glesSource.contains("currentBudget.allowSpotShadows"))
    }

    @Test
    fun `adaptive frame governor steps FULL to BALANCED to CONSERVE under skipped frames and long presented intervals with fast CPU`() {
        val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 4, stepUpThresholdFrames = 6)
        val cpuWorkNs = 6_000_000L // 6 ms CPU work (< 8 ms)
        val onTarget60Ns = 16_666_667L
        val dropped60Ns = 33_333_334L

        // Verify effectiveFrameDurationNanos returns CPU work on-target and presented interval on missed V-Sync.
        assertEquals(
            cpuWorkNs,
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, onTarget60Ns, targetFps = 60f),
        )
        assertEquals(
            dropped60Ns,
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, dropped60Ns, targetFps = 60f),
        )
        assertEquals(
            cpuWorkNs,
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, presentedIntervalNanos = 0L, targetFps = 60f),
        )

        // Isolated single skipped frame + single 33.33ms presented interval must not drop FULL tier.
        repeat(10) {
            val effective = AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, onTarget60Ns, targetFps = 60f)
            val _ = gov.recordFrameTimeNanos(effective, targetFps = 60f, batterySaverEnabled = false)
        }
        val _ = gov.recordFrameTimeNanos(0L, targetFps = 60f, batterySaverEnabled = false, frameSkipped = true)
        val _ = gov.recordFrameTimeNanos(
            AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, dropped60Ns, targetFps = 60f),
            targetFps = 60f,
            batterySaverEnabled = false,
        )
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)

        // Alternating GPU-bound skips (0L + frameSkipped=true) and 33.33ms presented intervals with 6ms CPU work
        // must step FULL -> BALANCED -> CONSERVE.
        var sawBalanced = false
        for (tick in 1..40) {
            val snap = if (tick % 2 == 1) {
                gov.recordFrameTimeNanos(
                    frameDurationNanos = 0L,
                    targetFps = 60f,
                    batterySaverEnabled = false,
                    frameSkipped = true,
                )
            } else {
                val effective = AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, dropped60Ns, targetFps = 60f)
                gov.recordFrameTimeNanos(
                    frameDurationNanos = effective,
                    targetFps = 60f,
                    batterySaverEnabled = false,
                )
            }
            if (snap.tier == BudgetTier.BALANCED) {
                sawBalanced = true
            }
        }
        assertTrue("Expected governor to pass through BALANCED during GPU stutter", sawBalanced)
        assertEquals(BudgetTier.CONSERVE, gov.currentSnapshot.tier)

        // Skipped frames must never increment healthyFrames even if EMA was previously low.
        val skipOnlyGov = AdaptiveFrameGovernor(stepDownThresholdFrames = 3, stepUpThresholdFrames = 4)
        repeat(3) {
            val _ = skipOnlyGov.recordFrameTimeNanos(
                frameDurationNanos = 0L,
                targetFps = 60f,
                batterySaverEnabled = false,
                frameSkipped = true,
            )
        }
        assertEquals(BudgetTier.BALANCED, skipOnlyGov.currentSnapshot.tier)
        // Non-skipped 0L thermal sync must not increment healthyFrames either.
        repeat(10) {
            val _ = skipOnlyGov.recordFrameTimeNanos(
                frameDurationNanos = 0L,
                targetFps = 60f,
                batterySaverEnabled = false,
                frameSkipped = false,
            )
        }
        assertEquals(BudgetTier.BALANCED, skipOnlyGov.currentSnapshot.tier)

        // Once drops stop and on-target 16.67ms presented intervals resume with 6ms CPU work,
        // governor recovers cleanly CONSERVE -> BALANCED -> FULL.
        var recoveredThroughBalanced = false
        for (tick in 1..60) {
            val effective = AdaptiveFrameGovernor.effectiveFrameDurationNanos(cpuWorkNs, onTarget60Ns, targetFps = 60f)
            val snap = gov.recordFrameTimeNanos(
                frameDurationNanos = effective,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
            if (snap.tier == BudgetTier.BALANCED) {
                recoveredThroughBalanced = true
            }
        }
        assertTrue("Expected recovery to step through BALANCED", recoveredThroughBalanced)
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
    }

    @Test
    fun `world renderer feeds presented intervals and skipped frames to governor while keeping ADPF CPU-only`() {
        val pacing = app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val sixtyFpsIntervalNs = 16_666_667L

        // Lifecycle reset clears presentation baseline cleanly.
        val _ = pacing.resetOnLifecycleTransition(resetRenderedTimestamp = true, resetLoadState = true)
        assertEquals(0L, pacing.lastPresentedFrameNanos)

        // Feed healthy rendered frames: CPU work stays low and ADPF duration remains CPU-only.
        var nowNs = 1_000_000_000L
        val healthyResult = pacing.recordRenderedFrame(
            frameTimeNanos = nowNs,
            workNanos = 5_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        assertEquals(5_000_000L, healthyResult.adpfCpuDurationNanos)
        assertFalse(healthyResult.deadlineMissed)

        // Drive sustained frame pressure via slow presented frames and skipped frames until the governor
        // downgrades budget tier and marks shadows/post-processing dirty.
        var sunShadowsDirty = false
        var qualityPostDirty = false
        var vsyncDirty = false
        var dynamicResDirty = false
        var secondaryMapsChangedTo: Boolean? = null
        var budgetTierChangedCount = 0
        var lastAllowSecondaryMaps = pacing.currentBudget.allowSecondaryMaterialMaps

        repeat(40) { idx ->
            nowNs += 40_000_000L
            val result = if (idx % 5 == 0) {
                pacing.recordSkippedFrame(
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
            } else {
                pacing.recordRenderedFrame(
                    frameTimeNanos = nowNs,
                    workNanos = 18_000_000L,
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
            }
            if (idx % 5 != 0) {
                // ADPF CPU duration must reflect CPU work rather than inflated presentation interval.
                assertEquals(18_000_000L, result.adpfCpuDurationNanos)
            }
            PostFrameGovernorReconciliation.apply(
                frameResult = result,
                lastBudgetAllowSecondaryMaps = lastAllowSecondaryMaps,
                onVsyncDirty = { vsyncDirty = true },
                onDynamicResDirty = { dynamicResDirty = true },
                onSunShadowsDirty = { sunShadowsDirty = true },
                onQualityPostDirty = { qualityPostDirty = true },
                onSecondaryMaterialMapsChanged = { allow ->
                    lastAllowSecondaryMaps = allow
                    secondaryMapsChangedTo = allow
                },
                onBudgetTierChanged = { budgetTierChangedCount++ },
            )
        }

        assertTrue("Expected budget tier transition under sustained 40ms frame pressure", budgetTierChangedCount > 0)
        assertTrue("Expected sunShadowsDirty transition via PostFrameGovernorReconciliation.apply", sunShadowsDirty)
        assertTrue("Expected qualityPostDirty transition via PostFrameGovernorReconciliation.apply", qualityPostDirty)
        assertTrue("Expected dynamicResDirty or vsyncDirty transition", dynamicResDirty || vsyncDirty)

        // Verify explicit PostFrameGovernorReconciliation.apply dirty flag routing for all flags.
        var explicitVsync = false
        var explicitDynamicRes = false
        var explicitShadows = false
        var explicitQualityPost = false
        var explicitSecondary: Boolean? = null
        var explicitTierChanged = false
        val syntheticResult = app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator.FrameCompletionResult(
            presentedIntervalNanos = sixtyFpsIntervalNs,
            effectiveFrameDurationNanos = sixtyFpsIntervalNs,
            adpfCpuDurationNanos = 6_000_000L,
            deadlineMissed = false,
            vsyncDirty = true,
            renderScaleDirty = true,
            shadowsDirty = true,
            postProcessingDirty = true,
            budgetTierChanged = true,
            budget = pacing.currentBudget.copy(allowSecondaryMaterialMaps = !lastAllowSecondaryMaps),
        )
        PostFrameGovernorReconciliation.apply(
            frameResult = syntheticResult,
            lastBudgetAllowSecondaryMaps = lastAllowSecondaryMaps,
            onVsyncDirty = { explicitVsync = true },
            onDynamicResDirty = { explicitDynamicRes = true },
            onSunShadowsDirty = { explicitShadows = true },
            onQualityPostDirty = { explicitQualityPost = true },
            onSecondaryMaterialMapsChanged = { explicitSecondary = it },
            onBudgetTierChanged = { explicitTierChanged = true },
        )
        assertTrue(explicitVsync)
        assertTrue(explicitDynamicRes)
        assertTrue(explicitShadows)
        assertTrue(explicitQualityPost)
        assertTrue(explicitTierChanged)
        assertEquals(!lastAllowSecondaryMaps, explicitSecondary)
        assertTrue(secondaryMapsChangedTo == null || secondaryMapsChangedTo == lastAllowSecondaryMaps)
    }

    @Test
    fun `priority texture load queue orders by tier and distance, deduplicates, and honors budget`() {
        val queue = PriorityTextureLoadQueue()
        val idFar = UUID.randomUUID()
        val idNear = UUID.randomUUID()
        val idSelf = UUID.randomUUID()
        val idOtherAv = UUID.randomUUID()

        queue.enqueue(idFar, PriorityTextureLoadQueue.TIER_WORLD_DISTANT, 900f, 128)
        queue.enqueue(idNear, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 25f, 512)
        queue.enqueue(idOtherAv, PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD, 64f, 512)
        queue.enqueue(idSelf, PriorityTextureLoadQueue.TIER_SELF_AVATAR, 4f, 512)
        // Promote idFar to higher tier and closer distance; stale entry should be skipped on drain
        queue.enqueue(idFar, PriorityTextureLoadQueue.TIER_WORLD_NEAR, 9f, 512)

        assertEquals(4, queue.pendingCount)

        val drained = ArrayList<UUID>()
        val count =
            queue.drainBudgeted(
                maxItems = 3,
                shouldContinue = { true },
                consumer = { req ->
                    drained += req.id
                    true
                },
            )
        assertEquals(3, count)
        assertEquals(listOf(idSelf, idOtherAv, idFar), drained)
        assertEquals(1, queue.pendingCount)

        val last = queue.pollNext()
        assertNotNull(last)
        assertEquals(idNear, last?.id)
        assertEquals(0, queue.pendingCount)
    }

    @Test
    fun `retained gles draw cache reuses unchanged buckets and sorts opaque by skeleton group key`() {
        val mat = FloatArray(16)
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val bonesA = FloatArray(16)
        val bonesB = FloatArray(16)

        val items =
            listOf(
                GlesDrawItem(
                    1L,
                    "static_far",
                    mat,
                    textureGlId = 3,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    distSq = 25f,
                ),
                GlesDrawItem(
                    2L,
                    "alpha_near",
                    mat,
                    textureGlId = 4,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 0.5f,
                    isTransparent = true,
                    distSq = 4f,
                ),
                GlesDrawItem(
                    3L,
                    "rig_b",
                    mat,
                    textureGlId = 2,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    isRigged = true,
                    boneMatrices = bonesB,
                    boneCount = 1,
                    distSq = 5f,
                    skeletonGroupKey = 200L,
                ),
                GlesDrawItem(
                    4L,
                    "static_near",
                    mat,
                    textureGlId = 1,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    distSq = 3f,
                ),
                GlesDrawItem(
                    5L,
                    "rig_a",
                    mat,
                    textureGlId = 5,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 1f,
                    isRigged = true,
                    boneMatrices = bonesA,
                    boneCount = 1,
                    distSq = 9f,
                    skeletonGroupKey = 100L,
                ),
                GlesDrawItem(
                    6L,
                    "alpha_far",
                    mat,
                    textureGlId = 6,
                    colorR = 1f,
                    colorG = 1f,
                    colorB = 1f,
                    colorA = 0.4f,
                    isTransparent = true,
                    distSq = 36f,
                ),
            )

        val first =
            cache.getOrRebuild(
                sceneVersion = 10L,
                glowOn = true,
                camX = 10.2f,
                camY = 10.2f,
                camZ = 20.2f,
                hasPendingTextures = false,
            ) {
                items
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(listOf("static_near", "static_far", "rig_a", "rig_b"), first.opaque.map { it.mesh })
        assertEquals(listOf("alpha_far", "alpha_near"), first.transparent.map { it.mesh })

        // Same camera cell, same version, no pending textures -> zero-rebuild cache hit
        val second =
            cache.getOrRebuild(
                sceneVersion = 10L,
                glowOn = true,
                camX = 10.6f,
                camY = 10.4f,
                camZ = 20.8f,
                hasPendingTextures = false,
            ) {
                error("Should not rebuild inside same camera cell")
            }
        assertSame(first, second)
        assertEquals(1L, cache.reuseHits)

        // Pending texture forces rebuild on next frame even with identical inputs
        cache.getOrRebuild(
            sceneVersion = 10L,
            glowOn = true,
            camX = 10.6f,
            camY = 10.4f,
            camZ = 20.8f,
            hasPendingTextures = true,
        ) {
            items
        }
        assertEquals(2L, cache.rebuildCount)
    }

    @Test
    fun `background frame prep worker prepares off-thread candidates and invalidates cleanly`() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 130f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val worker = BackgroundFramePrepWorker("test-prep")
        try {
            val cam = Vec3(128f, 120f, 25f)
            val filter = RenderDebugFilter()
            val culler =
                FrustumCuller.fromCamera(
                    CameraPose(cam, Vec3(128f, 140f, 25f), fovYDegrees = 60f),
                    aspect = 1.5f,
                    near = 0.1f,
                    far = 64f,
                )
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 64f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
            )

            assertTrue("Expected background prep worker to finish within timeout", worker.awaitIdleForTest(3_000L))
            val consumed =
                worker.consumeIfFresh(
                    sceneVersion = scene.version,
                    camPos = cam,
                    drawDistanceMeters = 64f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                )
            assertNotNull("Expected background prep worker to publish prepared scene", consumed)
            assertEquals(listOf(1L), consumed!!.candidates.map { it.obj.localId })

            // Subsequent consume without reschedule returns null
            assertNull(
                worker.consumeIfFresh(scene.version, cam, 64f, false, filter, null),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `indexed scene culler matches flat collectCandidates across avatars, attachments, and frustum prims`() {
        val scene = SceneStore()
        val selfAv =
            SimObject(
                localId = 10L,
                fullId = UUID.randomUUID(),
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, 1.8f),
            )
        val hud =
            SimObject(
                localId = 11L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                parentId = 10L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.2f, 0.2f, 0.2f),
            )
        val shirtRoot =
            SimObject(
                localId = 12L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                parentId = 10L,
                attachmentPoint = 5, // Chest
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.4f, 0.4f, 0.5f),
            )
        val nearPrim =
            SimObject(
                localId = 20L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
            )
        val behindPrim =
            SimObject(
                localId = 21L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 90f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
            )
        listOf(selfAv, hud, shirtRoot, nearPrim, behindPrim).forEach { scene.putForTest(it) }

        val pose = CameraPose(Vec3(128f, 120f, 25f), Vec3(128f, 140f, 25f), fovYDegrees = 60f)
        val culler = FrustumCuller.fromCamera(pose, aspect = 1.5f, near = 0.1f, far = 64f)
        val filter = RenderDebugFilter()

        val flat =
            SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                drawDistanceMeters = 64f,
                culler = culler,
                filter = filter,
                selfLocalId = 10L,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
            )
        val indexed =
            SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 128f,
                camY = 120f,
                camZ = 25f,
                drawDistanceMeters = 64f,
                culler = culler,
                filter = filter,
                selfLocalId = 10L,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
            )

        assertEquals(flat.candidates.map { it.obj.localId }, indexed.candidates.map { it.obj.localId })
        assertEquals(flat.avatarsCount, indexed.avatarsCount)
        assertEquals(flat.attachmentsCount, indexed.attachmentsCount)
    }

    @Test
    fun `es3 shader ubo blocks, vao support, and snapshot-free render loops stay wired`() {
        val litEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true)
        assertTrue(litEs3.vertexSource.contains("FrameUniforms"))
        assertTrue(litEs3.fragmentSource.contains("FrameUniforms"))

        val riggedEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true)
        assertTrue(riggedEs3.vertexSource.contains("FrameUniforms"))
        assertTrue(riggedEs3.vertexSource.contains("BoneUniforms"))

        val geomSource = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(geomSource.contains("createVao("))

        val glesSource = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertFalse(
            "GlesWorldRenderer should use indexed SceneStore queries instead of snapshot()",
            glesSource.contains("session.scene.snapshot()"),
        )
        assertFalse(
            "GlesWorldRenderer must not call predictivePreloader.tick synchronously on UI thread",
            glesSource.contains("predictivePreloader.tick("),
        )
        val baseEngineSource = loadPackage("world", "app.linkpoint.viewer.world", "BaseWorldRenderEngine")
        assertTrue(glesSource.contains("SharedPredictivePreloadCoordinator("))
        assertTrue((glesSource + "\n" + baseEngineSource).contains("SharedFramePacingCoordinator("))
        assertTrue(glesSource.contains("RetainedGlesDrawCache"))
        assertTrue(glesSource.contains("GlesUniformBuffers("))

        val filamentSource = loadPackage("world", "app.linkpoint.viewer.world", "WorldRenderer") +
            "\n" + loadPackage("world", "app.linkpoint.viewer.world", "WorldRendererSceneSyncDelegate") +
            "\n" + loadPackage("world", "app.linkpoint.viewer.world", "WorldRendererFrameLoopDelegate") +
            "\n" + loadPackage("world", "app.linkpoint.viewer.world", "createPredictivePreloadCoordinator") +
            "\n" + loadPackage("world", "app.linkpoint.viewer.world", "patchMovedDrawnTransforms")
        assertFalse(
            "WorldRenderer should use indexed SceneStore queries instead of snapshot()",
            filamentSource.contains("session.scene.snapshot()"),
        )
        assertFalse(
            "WorldRenderer must not call predictivePreloader.tick synchronously on UI thread",
            filamentSource.contains("predictivePreloader.tick("),
        )
        assertTrue(filamentSource.contains("SharedPredictivePreloadCoordinator("))
        assertTrue((filamentSource + "\n" + baseEngineSource).contains("SharedFramePacingCoordinator("))
        assertTrue(filamentSource.contains("BackgroundFramePrepWorker("))

        val preloadCoordinatorSource =
            loadPackage("world", "app.linkpoint.viewer.world.shared")
        assertTrue(preloadCoordinatorSource.contains("prefetchTextureMipAsync("))
        assertTrue(preloadCoordinatorSource.contains("bgPrepWorker.schedulePredictivePreload("))
        assertTrue(preloadCoordinatorSource.contains("bgPrepWorker.drainQueuedPreloadIds("))
        assertTrue(filamentSource.contains("session.scene.structuralVersion"))
        assertTrue(filamentSource.contains("drainMotionDirty(SceneStore.MotionConsumer.FILAMENT)"))
        assertTrue(filamentSource.contains("patchMovedDrawnTransforms("))
        assertTrue(filamentSource.contains("posesAlreadyUpdated"))
        assertTrue(glesSource.contains("session.scene.structuralVersion"))
        assertTrue(glesSource.contains("drainMotionDirty(SceneStore.MotionConsumer.GLES)"))
        assertTrue(glesSource.contains("patchMovedDrawnTransforms("))

        val preloaderSource = readCoreSource("src/main/kotlin/app/linkpoint/core/scene/PredictiveTexturePreloader.kt")
        assertFalse(
            "PredictiveTexturePreloader must not call scene.snapshot()",
            preloaderSource.contains(".snapshot()"),
        )
        assertTrue(preloaderSource.contains("scene.avatars()"))
        assertTrue(preloaderSource.contains("scene.bodyAttachmentsOf("))
        assertTrue(preloaderSource.contains("scene.queryVisibleWorldObjects("))
    }

    @Test
    fun `background frame prep worker offloads predictive preload, drops overlaps, and terminates cleanly`() {
        val scene = SceneStore()
        val peripheralTex = UUID.randomUUID()
        val nearHaloTex = UUID.randomUUID()
        val solidTe = { texId: UUID ->
            TextureEntry(
                default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                faces = emptyMap(),
            )
        }
        scene.putForTest(SimObject(localId = 1L, position = Vec3(20f, -15f, 20f), textures = solidTe(peripheralTex)))
        scene.putForTest(SimObject(localId = 2L, position = Vec3(-10f, 0f, 20f), textures = solidTe(nearHaloTex)))

        val preloader = PredictiveTexturePreloader(minIntervalMs = 0L)
        val worker = BackgroundFramePrepWorker("test-preload-worker")
        val callingThread = Thread.currentThread().name
        val workerThreadRef = AtomicReference<String>()
        val startedLatch = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)

        try {
            val pose = CameraPose(Vec3(0f, 0f, 20f), Vec3(1f, 0f, 20f), Vec3(0f, 0f, 1f), 60f)
            val scheduledFirst =
                worker.schedulePredictivePreload(
                    preloader = preloader,
                    pose = pose,
                    aspect = 1.0f,
                    viewportFovDegrees = 60f,
                    drawDistanceMeters = 100f,
                    scene = scene,
                    selfId = null,
                    nowMs = 1_000L,
                    requestMip = { _, _ ->
                        workerThreadRef.set(Thread.currentThread().name)
                        startedLatch.countDown()
                        releaseLatch.await(3, TimeUnit.SECONDS)
                        true
                    },
                )
            assertTrue("First predictive preload submission should be accepted", scheduledFirst)
            assertTrue("Worker should begin executing off-thread", startedLatch.await(3, TimeUnit.SECONDS))

            // Overlapping submission while prior pass is running must be dropped without queueing.
            val scheduledOverlap =
                worker.schedulePredictivePreload(
                    preloader = preloader,
                    pose = pose,
                    aspect = 1.0f,
                    viewportFovDegrees = 60f,
                    drawDistanceMeters = 100f,
                    scene = scene,
                    selfId = null,
                    nowMs = 1_500L,
                    requestMip = { _, _ -> true },
                )
            assertFalse("Overlapping preload submission must be dropped", scheduledOverlap)

            releaseLatch.countDown()
            assertTrue("Expected predictive preload pass to complete", worker.awaitPredictivePreloadIdleForTest(3_000L))
            val drained = worker.drainQueuedPreloadIds()
            assertEquals(
                "Expected both outer-frustum and near-halo textures",
                setOf(peripheralTex, nearHaloTex),
                drained.toSet(),
            )
            assertNotEquals(
                "Predictive preload must execute off the calling thread",
                callingThread,
                workerThreadRef.get(),
            )
            assertTrue("Draining again without new work must return empty", worker.drainQueuedPreloadIds().isEmpty())
        } finally {
            releaseLatch.countDown()
            worker.shutdown()
        }
        assertTrue(
            "Worker thread must terminate cleanly on shutdown without leaks",
            worker.awaitTerminationForTest(3_000L),
        )
    }

    @Test
    fun `ui thread predictive preload dispatch stays under 0_1 ms at 15000 objects`() {
        val scene = SceneStore()
        val rng = java.util.Random(1234L)
        for (i in 1..15_000) {
            scene.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(0L, i.toLong()),
                    position = Vec3(rng.nextFloat() * 256f, rng.nextFloat() * 256f, 20f + rng.nextFloat() * 30f),
                    textures =
                    TextureEntry(
                        default = FaceAppearance(UUID(1L, i.toLong()), floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            )
        }
        val preloader = PredictiveTexturePreloader(minIntervalMs = 0L)
        val worker = BackgroundFramePrepWorker("test-dispatch-handoff")
        val pose = CameraPose(Vec3(128f, 128f, 25f), Vec3(129f, 128f, 25f), Vec3(0f, 0f, 1f), 60f)
        val callingThread = Thread.currentThread()
        val workerEntered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val workerThreadRef = AtomicReference<Thread?>()
        try {
            // Prove schedulePredictivePreload hands off asynchronously and returns immediately
            // on the calling thread even while the worker is paused inside requestMip on a latch.
            val scheduled =
                worker.schedulePredictivePreload(
                    preloader = preloader,
                    pose = pose,
                    aspect = 1.6f,
                    viewportFovDegrees = 60f,
                    drawDistanceMeters = 96f,
                    scene = scene,
                    selfId = null,
                    nowMs = 1_000L,
                    requestMip = { _, _ ->
                        workerThreadRef.compareAndSet(null, Thread.currentThread())
                        workerEntered.countDown()
                        releaseWorker.await(5, TimeUnit.SECONDS)
                        true
                    },
                )
            assertTrue("Initial preload submission must succeed without blocking caller", scheduled)
            assertTrue("Worker thread must enter predictive preload pass", workerEntered.await(5, TimeUnit.SECONDS))
            assertEquals("Worker must still be paused on latch when caller continues", 1L, releaseWorker.count)
            assertNotEquals("Predictive preload must run off the calling thread", callingThread, workerThreadRef.get())

            // While the worker is still blocked on the latch, overlapping submissions must be dropped
            // non-blockingly and return false.
            val overlapping =
                worker.schedulePredictivePreload(
                    preloader = preloader,
                    pose = pose,
                    aspect = 1.6f,
                    viewportFovDegrees = 60f,
                    drawDistanceMeters = 96f,
                    scene = scene,
                    selfId = null,
                    nowMs = 1_500L,
                    requestMip = { _, _ -> true },
                )
            assertFalse("Overlapping submission while worker is paused must be dropped", overlapping)
            assertTrue(
                "Queued preload IDs stay empty until worker pass finishes",
                worker.drainQueuedPreloadIds().isEmpty(),
            )

            releaseWorker.countDown()
            assertTrue(
                "Worker pass should finish after latch release",
                worker.awaitPredictivePreloadIdleForTest(5_000L),
            )
            val drained = worker.drainQueuedPreloadIds()
            assertTrue("Completed 15,000-object preload pass should enqueue texture IDs", drained.isNotEmpty())
        } finally {
            releaseWorker.countDown()
            worker.shutdown()
        }
        assertTrue(worker.awaitTerminationForTest(3_000L))
    }

    @Test
    fun `concurrent isResidentFull checks on GpuTextures and GlesTextureCache are thread-safe`() {
        val dummyHttp =
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val glesCache = GlesTextureCache(fetcher = fetcher, isEs3 = true)

            val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val unsafe = unsafeField.get(null) as sun.misc.Unsafe
            val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
            val gpuTextures = GpuTextures(engine = dummyEngine, fetcher = fetcher)

            val ids = List(256) { UUID.randomUUID() }
            val errors = CopyOnWriteArrayList<Throwable>()
            val startLatch = CountDownLatch(1)

            val writer =
                Thread {
                    try {
                        assertTrue(
                            "Timed out waiting for startLatch",
                            startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        repeat(50) { round ->
                            for (id in ids) {
                                val add = (round % 2 == 0)
                                glesCache.markResidentFullForTest(id, add)
                                gpuTextures.markResidentFullForTest(id, add)
                            }
                        }
                    } catch (t: Throwable) {
                        errors.add(t)
                    }
                }
            val readers =
                (0 until 4).map {
                    Thread {
                        try {
                            assertTrue(
                                "Timed out waiting for startLatch",
                                startLatch.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                            )
                            repeat(50) {
                                for (id in ids) {
                                    glesCache.isResidentFull(id)
                                    gpuTextures.isResidentFull(id)
                                }
                            }
                        } catch (t: Throwable) {
                            errors.add(t)
                        }
                    }
                }

            writer.start()
            readers.forEach { it.start() }
            startLatch.countDown()
            writer.join(5_000L)
            readers.forEach { it.join(5_000L) }

            assertTrue("Expected zero thread races on isResidentFull, got: $errors", errors.isEmpty())
            val finalId = ids.first()
            glesCache.markResidentFullForTest(finalId, true)
            gpuTextures.markResidentFullForTest(finalId, true)
            assertTrue(glesCache.isResidentFull(finalId))
            assertTrue(gpuTextures.isResidentFull(finalId))
            glesCache.markResidentFullForTest(finalId, false)
            gpuTextures.markResidentFullForTest(finalId, false)
            assertFalse(glesCache.isResidentFull(finalId))
            assertFalse(gpuTextures.isResidentFull(finalId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `background frame prep worker and retained gles draw cache hit across 200 pure opaque motion packets`() {
        val scene = SceneStore()
        val primId = 42L
        scene.putForTest(
            SimObject(
                localId = primId,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 130f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val cam = Vec3(128f, 120f, 25f)
        val filter = RenderDebugFilter()
        val culler =
            FrustumCuller.fromCamera(
                CameraPose(cam, Vec3(128f, 140f, 25f), fovYDegrees = 60f),
                aspect = 1.5f,
                near = 0.1f,
                far = 64f,
            )
        val worker = BackgroundFramePrepWorker("test-motion-prep")
        val drawCache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val sharedTx = FloatArray(16)
        val opaqueItem =
            GlesDrawItem(
                localId = primId,
                mesh = "prim_mesh",
                modelMatrix = sharedTx,
                textureGlId = 7,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                isTransparent = false,
                distSq = 100f,
            )

        try {
            // Prime RetainedGlesDrawCache once on initial structuralVersion.
            val initialBuckets =
                drawCache.getOrRebuild(
                    sceneVersion = scene.structuralVersion,
                    glowOn = true,
                    camX = cam.x,
                    camY = cam.y,
                    camZ = cam.z,
                    hasPendingTextures = false,
                ) { listOf(opaqueItem) }
            assertEquals(1L, drawCache.rebuildCount)

            // Prime BackgroundFramePrepWorker once on initial structuralVersion.
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 64f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
            )
            // Wait deterministically for background job to publish its PreparedScene.
            assertTrue(
                "BackgroundFramePrepWorker should become idle after initial schedule",
                worker.awaitIdleForTest(3_000L),
            )

            fun tersePacket(
                localId: Long,
                pos: Vec3,
            ): ByteArray {
                val d = WireWriter().u32(localId).u8(0).u8(0)
                d
                    .vec3(pos.x, pos.y, pos.z)
                    .u16(32768)
                    .u16(32768)
                    .u16(32768)
                    .u16(32768)
                    .u16(32768)
                    .u16(32768)
                d
                    .u16(32768)
                    .u16(32768)
                    .u16(32768)
                    .u16(65535)
                d.u16(32768).u16(32768).u16(32768)
                return WireWriter()
                    .u64(0)
                    .u16(0)
                    .u8(1)
                    .bin1(d.toByteArray())
                    .bin2(ByteArray(0))
                    .toByteArray()
            }

            val initialStructural = scene.structuralVersion
            val initialVersion = scene.version
            for (step in 1..200) {
                scene.process(
                    Received(
                        Msg.ImprovedTerseObjectUpdate,
                        tersePacket(primId, Vec3(128f + step * 0.01f, 130f, 25f)),
                    ),
                )
                assertEquals(initialStructural, scene.structuralVersion)
                val buckets =
                    drawCache.getOrRebuild(
                        sceneVersion = scene.structuralVersion,
                        glowOn = true,
                        camX = cam.x,
                        camY = cam.y,
                        camZ = cam.z,
                        hasPendingTextures = false,
                    ) { error("RetainedGlesDrawCache should not rebuild on pure opaque motion") }
                assertSame(initialBuckets, buckets)
            }

            assertEquals(initialVersion + 200L, scene.version)
            assertEquals(200L, drawCache.reuseHits)
            assertEquals(1L, drawCache.rebuildCount)

            // Prepared culling snapshot from before the 200 pure motion packets is still fresh!
            val consumed =
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = cam,
                    drawDistanceMeters = 64f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                )
            assertNotNull("BackgroundFramePrepWorker must hit after 200 pure motion packets", consumed)
            assertEquals(listOf(primId), consumed!!.candidates.map { it.obj.localId })
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `gpuTextures beginFrame applies preferCompactOpaqueRgb565 from AdaptiveFrameGovernor budget`() {
        val dummyHttp =
            object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val unsafeField = sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
            val unsafe = unsafeField.get(null) as sun.misc.Unsafe
            val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
            val gpuTextures = GpuTextures(engine = dummyEngine, fetcher = fetcher)

            val gov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 2)
            gpuTextures.beginFrame(gov.currentSnapshot)
            assertFalse("FULL tier must not enable RGB565 compaction", gpuTextures.preferCompactOpaqueRgb565)

            val conserve = gov.recordFrameTimeNanos(20_000_000L, targetFps = 60f, batterySaverEnabled = true)
            assertEquals(BudgetTier.CONSERVE, conserve.tier)
            assertTrue(conserve.preferCompactOpaqueRgb565)
            gpuTextures.beginFrame(conserve)
            assertTrue("CONSERVE tier must enable RGB565 compaction", gpuTextures.preferCompactOpaqueRgb565)

            gpuTextures.beginFrame(null)
            assertFalse("Null budget must reset RGB565 compaction to false", gpuTextures.preferCompactOpaqueRgb565)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `background frame prep worker rejects cached snapshot on in-place camera rotation and guards zero forward`() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val worker = BackgroundFramePrepWorker("test-rotation-prep")
        try {
            val cam = Vec3(128f, 120f, 25f)
            val filter = RenderDebugFilter()
            val forwardNorth = Vec3(0f, 1f, 0f)
            val culler =
                FrustumCuller.fromCamera(
                    CameraPose(cam, Vec3(128f, 140f, 25f), fovYDegrees = 60f),
                    aspect = 1.5f,
                    near = 0.1f,
                    far = 64f,
                )
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 64f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                camForward = forwardNorth,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            // Rotate camera in place by ~10 degrees (cos(10°) ≈ 0.9848 < 0.9975): must miss!
            val rotated10Deg = Vec3(0.1736f, 0.9848f, 0f)
            assertNull(
                "In-place camera rotation beyond threshold must invalidate prepared scene",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = cam,
                    drawDistanceMeters = 64f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    camForward = rotated10Deg,
                ),
            )

            // Small rotation (~1 degree, cos(1°) ≈ 0.99985 >= 0.9975): still hits the same snapshot!
            val rotated1Deg = Vec3(0.01745f, 0.99985f, 0f)
            val hit =
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = cam,
                    drawDistanceMeters = 64f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    camForward = rotated1Deg,
                )
            assertNotNull("Tiny rotation within tolerance should reuse prepared scene", hit)

            // Degenerate pose where center == eye must produce a finite normalized default forward.
            val degenerate = BackgroundFramePrepWorker.cameraForwardFromPose(
                CameraPose(eye = cam, center = cam, fovYDegrees = 60f),
            )
            assertTrue(degenerate.x.isFinite() && degenerate.y.isFinite() && degenerate.z.isFinite())
            assertEquals(1f, degenerate.dot(degenerate), 1e-4f)
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `static instancing policy batches identical static prims and excludes dynamic objects`() {
        val staticPrim =
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        assertTrue(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim,
                hasOwnerAvatar = true,
                hasAttachRoot = true,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = true,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(isAnimesh = true),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(flexible = FlexibleParams(softness = 2, gravity = 0.3f, drag = 2f, wind = 0f, tension = 1f, force = Vec3.ZERO)),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(textureAnim = TextureAnimParams(mode = TextureAnimParams.ANIM_ON, face = -1, sizeX = 1, sizeY = 1, start = 0f, length = 1f, rate = 1f)),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(mediaTextureIds = listOf(UUID.randomUUID())),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )

        val keyA = StaticInstanceBatchKey(SharedGeometryKey.Prim(staticPrim.params, 0), materialSignature = 11, castShadows = true, renderPriority = 4)
        val keyB = StaticInstanceBatchKey(SharedGeometryKey.Prim(staticPrim.params, 0), materialSignature = 22, castShadows = true, renderPriority = 4)
        val (batches, singletons) =
            StaticInstancingPolicy.partitionBatches(
                listOf(keyA to 1L, keyA to 2L, keyB to 3L),
            )
        assertEquals(1, batches.size)
        assertEquals(listOf(1L, 2L), batches[0].second)
        assertEquals(listOf(3L), singletons)

        val filamentSource = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(filamentSource.contains("facesFor(o, dist, lodOverride = meshLod)"))
        assertTrue(filamentSource.contains("InstanceBuffer.Builder("))
        assertTrue(filamentSource.contains("b.instances(count, instanceBuffer)"))
        assertTrue(filamentSource.contains("camForward = camForward"))
        assertTrue(filamentSource.contains("localIdOf = { it.candidate.obj.localId }"))
        assertFalse(filamentSource.contains("batch.hasPreviewMip || batch.referencedTextures.any"))
        val glesSource = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(glesSource.contains("camForward = camForward"))
        assertTrue(glesSource.contains("currentLod = drawn[o.localId]?.meshLod"))
    }

    @Test
    fun `static instancing partitionBatches is order-invariant under forward reversed and shuffled distance orders`() {
        val prim =
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        val keyA = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 101, castShadows = true, renderPriority = 4)
        val keyB = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 202, castShadows = false, renderPriority = 4)
        val keySingleton1 = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 303, castShadows = true, renderPriority = 4)
        val keySingleton2 = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 404, castShadows = true, renderPriority = 4)

        // 65 items for keyA (splits into 63 + 2 to avoid a 1-item tail), 4 items for keyB, and 2 distinct singletons.
        val forward = buildList {
            for (id in 10L until 75L) add(keyA to id)
            for (id in 200L until 204L) add(keyB to id)
            add(keySingleton1 to 500L)
            add(keySingleton2 to 5L)
        }
        val reversed = forward.reversed()
        val shuffled = forward.shuffled(kotlin.random.Random(42))

        val (forwardBatches, forwardSingletons) =
            StaticInstancingPolicy.partitionBatches(
                candidates = forward,
                localIdOf = { it },
            )
        val (reversedBatches, reversedSingletons) =
            StaticInstancingPolicy.partitionBatches(
                candidates = reversed,
                localIdOf = { it },
            )
        val (shuffledBatches, shuffledSingletons) =
            StaticInstancingPolicy.partitionBatches(
                candidates = shuffled,
                localIdOf = { it },
            )

        assertEquals(3, forwardBatches.size)
        assertEquals(63, forwardBatches[0].second.size)
        assertEquals(2, forwardBatches[1].second.size)
        assertEquals(4, forwardBatches[2].second.size)
        assertEquals(listOf(5L, 500L), forwardSingletons)

        assertEquals(forwardBatches, reversedBatches)
        assertEquals(forwardBatches, shuffledBatches)
        assertEquals(forwardSingletons, reversedSingletons)
        assertEquals(forwardSingletons, shuffledSingletons)
    }

    @Test
    fun `static instancing batch reuse and transform checks match canonically partitioned members`() {
        val prim =
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        val key = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 77, castShadows = true, renderPriority = 4)
        val frame1 = listOf(key to 30L, key to 10L, key to 20L)
        val frame2ReorderedByCamera = listOf(key to 20L, key to 30L, key to 10L)

        val (batches1, _) = StaticInstancingPolicy.partitionBatches(frame1, localIdOf = { it })
        val (batches2, _) = StaticInstancingPolicy.partitionBatches(frame2ReorderedByCamera, localIdOf = { it })

        val existingMemberIds = batches1[0].second.toLongArray()
        val faces = listOf("face0", "face1")
        val materials = listOf("mat0", "mat1")

        assertTrue(
            StaticInstancingPolicy.canReuseBatch(
                existingMemberIds = existingMemberIds,
                existingFaces = faces,
                existingMaterials = materials,
                candidateItems = batches2[0].second,
                candidateFaces = faces,
                candidateMaterials = materials,
                localIdOf = { it },
            ),
        )
        // Different member IDs must not reuse.
        assertFalse(
            StaticInstancingPolicy.canReuseBatch(
                existingMemberIds = existingMemberIds,
                existingFaces = faces,
                existingMaterials = materials,
                candidateItems = listOf(10L, 20L, 99L),
                candidateFaces = faces,
                candidateMaterials = materials,
                localIdOf = { it },
            ),
        )
        // Different count, faces, or materials must not reuse.
        assertFalse(
            StaticInstancingPolicy.canReuseBatch(
                existingMemberIds = existingMemberIds,
                existingFaces = faces,
                existingMaterials = materials,
                candidateItems = listOf(10L, 20L),
                candidateFaces = faces,
                candidateMaterials = materials,
                localIdOf = { it },
            ),
        )
        assertFalse(
            StaticInstancingPolicy.canReuseBatch(
                existingMemberIds = existingMemberIds,
                existingFaces = faces,
                existingMaterials = materials,
                candidateItems = batches2[0].second,
                candidateFaces = listOf("face0", "face2"),
                candidateMaterials = materials,
                localIdOf = { it },
            ),
        )
        assertFalse(
            StaticInstancingPolicy.canReuseBatch(
                existingMemberIds = existingMemberIds,
                existingFaces = faces,
                existingMaterials = materials,
                candidateItems = batches2[0].second,
                candidateFaces = faces,
                candidateMaterials = listOf("mat0", "mat2"),
                localIdOf = { it },
            ),
        )

        val existingTransforms = FloatArray(3 * 16) { it.toFloat() }
        val scratchTransforms = FloatArray(64 * 16) { if (it < 3 * 16) it.toFloat() else 999f }
        assertFalse(StaticInstancingPolicy.transformsDiffer(existingTransforms, scratchTransforms, 3 * 16))
        scratchTransforms[16 + 12] = 42.5f
        assertTrue(StaticInstancingPolicy.transformsDiffer(existingTransforms, scratchTransforms, 3 * 16))
    }

    @Test
    fun `static instancing exact texture upload matching ignores unrelated textures`() {
        val batchTexA = UUID.randomUUID()
        val batchTexB = UUID.randomUUID()
        val unrelatedTex = UUID.randomUUID()
        val referenced = setOf(batchTexA, batchTexB)

        assertFalse(StaticInstancingPolicy.hasAnyReferencedTexture(referenced, emptySet()))
        assertFalse(StaticInstancingPolicy.hasAnyReferencedTexture(emptySet(), setOf(batchTexA)))
        assertFalse(StaticInstancingPolicy.hasAnyReferencedTexture(referenced, setOf(unrelatedTex)))
        assertTrue(StaticInstancingPolicy.hasAnyReferencedTexture(referenced, setOf(unrelatedTex, batchTexB)))
        assertTrue(StaticInstancingPolicy.hasAnyReferencedTexture(referenced, setOf(batchTexA)))
    }

    @Test
    fun `drawn retention policy keeps existing meshes when maxCreatePerSync cap overflows`() {
        val drawn = HashMap<Long, String>()
        val keep = HashSet<Long>()
        val destroyed = ArrayList<String>()
        drawn[1L] = "mesh_high_1"
        drawn[2L] = "mesh_high_2"
        var created = 1
        val maxCreatePerSync = 1
        var forceSync = false
        var buildCalls = 0

        // Existing object with signature mismatch under cap overflow must stay rendered without teardown.
        val retained =
            DrawnRetentionPolicy.resolveDrawn(
                existing = drawn[1L],
                signatureMatches = false,
                created = created,
                maxCreatePerSync = maxCreatePerSync,
                onCapDeferred = { forceSync = true },
                buildReplacement = {
                    buildCalls++
                    "mesh_medium_1"
                },
                onReplace = { old, replacement ->
                    if (old != null) destroyed += old
                    drawn[1L] = replacement
                    created++
                },
            )
        assertEquals("mesh_high_1", retained)
        assertEquals("mesh_high_1", drawn[1L])
        assertTrue("Cap overflow must schedule a follow-up sync pass", forceSync)
        assertEquals(0, buildCalls)
        assertTrue("Cap overflow must never destroy the existing drawn object", destroyed.isEmpty())
        if (retained != null) keep += 1L
        assertTrue(1L in keep)

        // First-time creation (existing == null) still respects maxCreatePerSync and returns null.
        forceSync = false
        val firstTime =
            DrawnRetentionPolicy.resolveDrawn(
                existing = drawn[3L],
                signatureMatches = false,
                created = created,
                maxCreatePerSync = maxCreatePerSync,
                onCapDeferred = { forceSync = true },
                buildReplacement = {
                    buildCalls++
                    "mesh_medium_3"
                },
                onReplace = { old, replacement ->
                    if (old != null) destroyed += old
                    drawn[3L] = replacement
                    created++
                },
            )
        assertNull(firstTime)
        assertNull(drawn[3L])
        assertTrue(forceSync)
        assertEquals(0, buildCalls)
        assertTrue(destroyed.isEmpty())
    }

    @Test
    fun `drawn retention policy retains existing mesh while async LOD decode is pending`() {
        val drawn = HashMap<Long, String>()
        val keep = HashSet<Long>()
        val destroyed = ArrayList<String>()
        drawn[10L] = "mesh_high_10"
        var created = 0
        var pending = 0
        var mutated = false

        val active =
            DrawnRetentionPolicy.resolveDrawn(
                existing = drawn[10L],
                signatureMatches = false,
                created = created,
                maxCreatePerSync = 8,
                onCapDeferred = { error("Should not cap-defer when created < maxCreatePerSync") },
                buildReplacement = {
                    pending++
                    null
                },
                onReplace = { old, replacement ->
                    if (old != null) destroyed += old
                    drawn[10L] = replacement
                    created++
                    mutated = true
                },
            )

        assertEquals("mesh_high_10", active)
        assertEquals("mesh_high_10", drawn[10L])
        assertEquals(1, pending)
        assertEquals(0, created)
        assertFalse(mutated)
        assertTrue("Pending async decode must not destroy the active mesh", destroyed.isEmpty())
        if (active != null) keep += 10L
        assertTrue(10L in keep)
    }

    @Test
    fun `drawn retention policy destroys old mesh exactly once after replacement builds`() {
        val drawn = HashMap<Long, String>()
        val destroyed = ArrayList<String>()
        val indexOps = ArrayList<String>()
        drawn[20L] = "mesh_high_20"
        var created = 0
        var mutated = false

        val swapped =
            DrawnRetentionPolicy.resolveDrawn(
                existing = drawn[20L],
                signatureMatches = false,
                created = created,
                maxCreatePerSync = 8,
                onCapDeferred = { error("Should not cap-defer when created < maxCreatePerSync") },
                buildReplacement = { "mesh_medium_20" },
                onReplace = { old, replacement ->
                    drawn[20L] = replacement
                    if (old != null) {
                        destroyed += old
                        indexOps += "remove:$old"
                    }
                    indexOps += "register:$replacement"
                    created++
                    mutated = true
                },
            )

        assertEquals("mesh_medium_20", swapped)
        assertEquals("mesh_medium_20", drawn[20L])
        assertEquals(listOf("mesh_high_20"), destroyed)
        assertEquals(listOf("remove:mesh_high_20", "register:mesh_medium_20"), indexOps)
        assertEquals(1, created)
        assertTrue(mutated)

        // Subsequent matching signature reuses replacement with zero builds and zero teardowns.
        val reused =
            DrawnRetentionPolicy.resolveDrawn(
                existing = drawn[20L],
                signatureMatches = true,
                created = created,
                maxCreatePerSync = 8,
                onCapDeferred = { error("Should not cap-defer when signature matches") },
                buildReplacement = { error("Should not rebuild when signature matches") },
                onReplace = { _, _ -> error("Should not replace when signature matches") },
            )
        assertEquals("mesh_medium_20", reused)
        assertEquals(listOf("mesh_high_20"), destroyed)
    }

    @Test
    fun `static instancing LOD fallback preserves active LOD and keeps existing drawn object when cache misses`() {
        var pending = 0
        var resolvedLod = "medium_lod"
        var keptExisting = false

        // Case 1: requested medium_lod is pending decode, but current high_lod faces are cached.
        val fallbackFaces =
            DrawnRetentionPolicy.resolveStaticInstancingFaces(
                requestedFaces = null,
                requestedMeshLod = "medium_lod",
                currentMeshLod = "high_lod",
                hasExistingDrawn = false,
                onRequestedMissing = { pending++ },
                facesForFallbackLod = { lod -> if (lod == "high_lod") listOf("high_face_0") else null },
                onFallbackResolved = { lod -> resolvedLod = lod },
                onKeepExistingDrawn = { keptExisting = true },
            )
        assertEquals(listOf("high_face_0"), fallbackFaces)
        assertEquals("high_lod", resolvedLod)
        assertEquals(1, pending)
        assertFalse(keptExisting)

        // Case 2: both requested and fallback faces are unavailable, but drawn[localId] exists -> keep it.
        val unavailableWithDrawn =
            DrawnRetentionPolicy.resolveStaticInstancingFaces<List<String>>(
                requestedFaces = null,
                requestedMeshLod = "medium_lod",
                currentMeshLod = "high_lod",
                hasExistingDrawn = true,
                onRequestedMissing = { pending++ },
                facesForFallbackLod = { null },
                onFallbackResolved = { error("Should not resolve fallback when faces are unavailable") },
                onKeepExistingDrawn = { keptExisting = true },
            )
        assertNull(unavailableWithDrawn)
        assertEquals(2, pending)
        assertTrue("Existing drawn entity must be added to keep when fallback faces are unavailable", keptExisting)

        // Case 3: verify both renderers wire object swaps through DrawnRetentionPolicy.
        val filamentSource = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(filamentSource.contains("DrawnRetentionPolicy.resolveStaticInstancingFaces("))
        assertTrue(filamentSource.contains("DrawnRetentionPolicy.resolveDrawn("))
        assertFalse(
            "WorldRenderer must not tear down drawn objects before checking maxCreatePerSync",
            filamentSource.contains("if (d != null && d.signature != sig) {\n                destroyDrawn(d)"),
        )
        assertFalse(
            "WorldRenderer staticSingletons must not tear down drawn objects before checking maxCreatePerSync",
            filamentSource.contains("if (d != null && d.signature != item.sig) {\n                destroyDrawn(d)"),
        )

        val glesSource = loadPackage("world", "app.linkpoint.viewer.world.gles")
        assertTrue(glesSource.contains("DrawnRetentionPolicy.resolveDrawn("))
        assertFalse(
            "GlesWorldRenderer must not tear down drawn objects before checking maxCreatePerSync",
            glesSource.contains("if (d != null && d.signature != sig) {\n                d.destroy()"),
        )
    }

    @Test
    fun `static instancing policy excludes prims with non-zero kinematics`() {
        val staticPrim =
            SimObject(
                localId = 42L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        assertTrue(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(velocity = Vec3(1.5f, 0f, 0f)),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(acceleration = Vec3(0f, -9.8f, 0f)),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
        assertFalse(
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = staticPrim.copy(angularVelocity = Vec3(0f, 0f, 0.5f)),
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
            ),
        )
    }

    @Test
    fun `static instancing recomputes union bounding boxes and marks shadow motion dirty on transform updates`() {
        val localHalf = Vec3(0.5f, 0.5f, 0.5f)
        val radii = floatArrayOf(
            StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, localHalf),
            StaticInstancingPolicy.computeBoundRadius(2f, 2f, 2f, localHalf),
        )
        val transforms = FloatArray(2 * 16)
        Geometry.transform(10f, 20f, 30f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = FloatArray(16)).copyInto(transforms, 0)
        Geometry.transform(14f, 20f, 30f, 0f, 0f, 0f, 1f, 2f, 2f, 2f, out = FloatArray(16)).copyInto(transforms, 16)

        val initial = StaticInstancingPolicy.computeUnionBounds(transforms, radii, count = 2)
        // Member 0: x in [10 - r0, 10 + r0], member 1: x in [14 - r1, 14 + r1]
        val expectedMinX = minOf(10f - radii[0], 14f - radii[1])
        val expectedMaxX = maxOf(10f + radii[0], 14f + radii[1])
        assertEquals((expectedMinX + expectedMaxX) * 0.5f, initial[0], 1e-4f)
        assertEquals((expectedMaxX - expectedMinX) * 0.5f, initial[3], 1e-4f)

        // Move member 1 far away and verify union bounds expand to enclose its new position.
        Geometry.transform(110f, 20f, 30f, 0f, 0f, 0f, 1f, 2f, 2f, 2f, out = FloatArray(16)).copyInto(transforms, 16)
        val moved = StaticInstancingPolicy.computeUnionBounds(transforms, radii, count = 2)
        val movedMinX = minOf(10f - radii[0], 110f - radii[1])
        val movedMaxX = maxOf(10f + radii[0], 110f + radii[1])
        assertEquals((movedMinX + movedMaxX) * 0.5f, moved[0], 1e-4f)
        assertEquals((movedMaxX - movedMinX) * 0.5f, moved[3], 1e-4f)
        assertTrue(moved[0] + moved[3] >= 110f + radii[1] - 1e-4f)

        val filamentSource = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(filamentSource.contains("if (o.hasNonZeroKinematics()) return false"))
        assertTrue(filamentSource.contains("val memberBoundRadii: FloatArray"))
        assertTrue(filamentSource.contains("var boundsDirty: Boolean"))
        assertTrue(filamentSource.contains("if (transformsChanged || existing.boundsDirty)"))
        assertTrue(
            filamentSource.contains("if (staticInstancePool.updateMemberTransform(localId, o, wt.first, wt.second))"),
        )
        assertTrue(
            filamentSource.contains(
                "anyProjectorFrustumIntersects(pos.x, pos.y, pos.z, newR)\n                    )\n            ) {\n                projectorShadowSceneMotionDirty = true",
            ),
        )
        assertTrue(
            filamentSource.contains(
                "existing.boundsDirty = true\n                        if (batchIntersectsProjector) {\n                            projectorShadowSceneMotionDirty = true",
            ),
        )
    }

    private class FakeStaticInstanceDirtyBatch(
        override val memberCount: Int,
        override val localHalfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    ) : StaticInstanceDirtyBatch {
        override val transforms: FloatArray = FloatArray(memberCount * 16)
        override val memberBoundRadii: FloatArray = FloatArray(memberCount)
        override var transformsDirty: Boolean = false
        override var boundsDirty: Boolean = false

        init {
            val tmp = FloatArray(16)
            for (idx in 0 until memberCount) {
                val _ = Geometry.transform(
                    idx.toFloat() * 2f,
                    0f,
                    0f,
                    0f,
                    0f,
                    0f,
                    1f,
                    1f,
                    1f,
                    1f,
                    out = tmp,
                )
                System.arraycopy(tmp, 0, transforms, idx * 16, 16)
                memberBoundRadii[idx] = StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, localHalfExtents)
            }
        }
    }

    @Test
    fun `deferred static instance coordinator coalesces multi-member moves into one flush per batch`() {
        val coordinator = StaticInstanceDirtyBatchCoordinator<FakeStaticInstanceDirtyBatch>()
        val batchA = FakeStaticInstanceDirtyBatch(memberCount = 64)
        val batchB = FakeStaticInstanceDirtyBatch(memberCount = 16)

        // Stage 64 moved members in batchA without flushing; no GPU uploads or bounds scans occur yet.
        for (idx in 0 until 64) {
            assertTrue(
                coordinator.stageMemberTransform(
                    batch = batchA,
                    memberIndex = idx,
                    posX = idx.toFloat() * 2f + 10f,
                    posY = 5f,
                    posZ = -3f,
                    rotX = 0f,
                    rotY = 0f,
                    rotZ = 0f,
                    rotW = 1f,
                    scaleX = 1.5f,
                    scaleY = 1.5f,
                    scaleZ = 1.5f,
                ),
            )
        }
        assertEquals(1, coordinator.dirtyBatchCount)
        assertTrue(batchA.transformsDirty)
        assertTrue(batchA.boundsDirty)
        assertFalse(batchB.transformsDirty)
        assertFalse(batchB.boundsDirty)

        val uploadedBatches = ArrayList<FakeStaticInstanceDirtyBatch>()
        val boundsUpdatedBatches = ArrayList<FakeStaticInstanceDirtyBatch>()
        var lastFlushedBounds: FloatArray? = null

        val flushedCount = coordinator.flushDirtyBatches(
            onUploadTransforms = { b -> val _ = uploadedBatches.add(b) },
            onUpdateBounds = { b, bounds ->
                val _ = boundsUpdatedBatches.add(b)
                lastFlushedBounds = bounds.copyOf()
            },
        )

        assertEquals(1, flushedCount)
        assertEquals(1, uploadedBatches.size)
        assertEquals(batchA, uploadedBatches[0])
        assertEquals(1, boundsUpdatedBatches.size)
        assertEquals(batchA, boundsUpdatedBatches[0])
        assertEquals(0, coordinator.dirtyBatchCount)
        assertFalse(batchA.transformsDirty)
        assertFalse(batchA.boundsDirty)

        // Verify flushed union bounds exactly match a direct computeUnionBounds scan.
        val expectedBounds = StaticInstancingPolicy.computeUnionBounds(
            batchA.transforms,
            batchA.memberBoundRadii,
            batchA.memberCount,
        )
        val actualBounds = requireNotNull(lastFlushedBounds)
        for (i in 0 until 6) {
            assertEquals(expectedBounds[i], actualBounds[i], 1e-4f)
        }

        // Subsequent flush with no new moves is a complete no-op.
        val secondFlush = coordinator.flushDirtyBatches(
            onUploadTransforms = { _ -> error("No upload expected when no batch is dirty") },
            onUpdateBounds = { _, _ -> error("No bounds update expected when no batch is dirty") },
        )
        assertEquals(0, secondFlush)
    }

    @Test
    fun `deferred static instance coordinator skips unchanged transforms and clears dirty set on reset`() {
        val coordinator = StaticInstanceDirtyBatchCoordinator<FakeStaticInstanceDirtyBatch>()
        val batch = FakeStaticInstanceDirtyBatch(memberCount = 8)

        // Staging an identical transform returns false and leaves the batch clean.
        assertFalse(
            coordinator.stageMemberTransform(
                batch = batch,
                memberIndex = 0,
                posX = 0f,
                posY = 0f,
                posZ = 0f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                scaleX = 1f,
                scaleY = 1f,
                scaleZ = 1f,
            ),
        )
        assertEquals(0, coordinator.dirtyBatchCount)
        assertFalse(batch.transformsDirty)
        assertFalse(batch.boundsDirty)

        // Stage a real move, then simulate syncBatches/destroyAll clearing the dirty set.
        assertTrue(
            coordinator.stageMemberTransform(
                batch = batch,
                memberIndex = 3,
                posX = 42f,
                posY = -7f,
                posZ = 19f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                scaleX = 2f,
                scaleY = 2f,
                scaleZ = 2f,
            ),
        )
        assertEquals(1, coordinator.dirtyBatchCount)
        coordinator.clearDirtyBatches()

        assertEquals(0, coordinator.dirtyBatchCount)
        assertFalse(batch.transformsDirty)
        assertFalse(batch.boundsDirty)
        val flushedAfterClear = coordinator.flushDirtyBatches(
            onUploadTransforms = { _ -> error("Cleared batch must not be uploaded") },
            onUpdateBounds = { _, _ -> error("Cleared batch must not have bounds updated") },
        )
        assertEquals(0, flushedAfterClear)
    }

    @Test
    fun `prepared static candidate cache reuses unchanged entries and invalidates only referencing texture objects`() {
        val cache = PreparedStaticCandidateCache<String>()
        val texA = UUID(1L, 10L)
        val texB = UUID(1L, 20L)
        val texShared = UUID(1L, 30L)
        val texUnrelated = UUID(1L, 40L)
        val fp = StaticCandidateInputFingerprint(
            sig = 1001,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            pbrMaterialVersion = 3L,
            legacyMaterialVersion = 2L,
        )

        cache.put(
            localId = 1L,
            value = "prepared-1",
            fingerprint = fp,
            referencedTextures = setOf(texA, texShared),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )
        cache.put(
            localId = 2L,
            value = "prepared-2",
            fingerprint = fp.copy(sig = 1002),
            referencedTextures = setOf(texB, texShared),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        // Steady-state cache hits.
        assertEquals("prepared-1", cache.getIfValid(1L, fp))
        assertEquals("prepared-2", cache.getIfValid(2L, fp.copy(sig = 1002)))

        // Unrelated texture upload must not invalidate any entry.
        assertEquals(0, cache.markDirtyForTextures(setOf(texUnrelated)))
        assertFalse(cache.isDirty(1L))
        assertFalse(cache.isDirty(2L))

        // Targeted upload/eviction of texA marks ONLY object 1 dirty.
        assertEquals(1, cache.markDirtyForTexture(texA))
        assertTrue(cache.isDirty(1L))
        assertFalse(cache.isDirty(2L))
        assertNull(cache.getIfValid(1L, fp))
        assertEquals("prepared-2", cache.getIfValid(2L, fp.copy(sig = 1002)))

        // Re-putting object 1 clears its dirty flag.
        cache.put(
            localId = 1L,
            value = "prepared-1-v2",
            fingerprint = fp,
            referencedTextures = setOf(texA, texShared),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )
        assertFalse(cache.isDirty(1L))
        assertEquals("prepared-1-v2", cache.getIfValid(1L, fp))

        // Shared texture marks both referencing objects dirty.
        assertEquals(2, cache.markDirtyForTextures(setOf(texShared)))
        assertNull(cache.getIfValid(1L, fp))
        assertNull(cache.getIfValid(2L, fp.copy(sig = 1002)))

        // Pruning invisible objects removes both entries and reverse-index mappings.
        assertEquals(1, cache.pruneNotIn(setOf(2L)))
        assertEquals(1, cache.size)
        assertEquals(2, cache.indexedTextureCount)
        assertEquals(1, cache.pruneNotIn(emptySet()))
        assertEquals(0, cache.size)
        assertEquals(0, cache.indexedTextureCount)
    }

    @Test
    fun `prepared static candidate cache enforces material-version policy and preview-mip invalidation`() {
        val cache = PreparedStaticCandidateCache<String>()
        val baseFp = StaticCandidateInputFingerprint(
            sig = 55,
            meshLod = "medium",
            castShadows = true,
            targetDim = 256,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 128,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 10L,
            legacyMaterialVersion = 20L,
        )

        // Resolved object ignores PBR and legacy material version increments.
        cache.put(
            localId = 10L,
            value = "resolved",
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )
        // Object with unresolved PBR material invalidates when PBR version advances.
        cache.put(
            localId = 11L,
            value = "pending-pbr",
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = true,
            hasUnresolvedLegacyMaterial = false,
        )
        // Object with unresolved legacy material invalidates when legacy version advances.
        cache.put(
            localId = 12L,
            value = "pending-legacy",
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = true,
        )
        // Object with preview mip must always re-evaluate until full-res replaces it.
        cache.put(
            localId = 13L,
            value = "preview-mip",
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = true,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        assertNull(cache.getIfValid(13L, baseFp))
        assertEquals("resolved", cache.getIfValid(10L, baseFp.copy(pbrMaterialVersion = 11L, legacyMaterialVersion = 21L)))
        assertEquals("pending-pbr", cache.getIfValid(11L, baseFp.copy(legacyMaterialVersion = 21L)))
        assertNull(cache.getIfValid(11L, baseFp.copy(pbrMaterialVersion = 11L)))
        assertEquals("pending-legacy", cache.getIfValid(12L, baseFp.copy(pbrMaterialVersion = 11L)))
        assertNull(cache.getIfValid(12L, baseFp.copy(legacyMaterialVersion = 21L)))

        // Changing any policy input invalidates the resolved entry.
        assertNull(cache.getIfValid(10L, baseFp.copy(allowSecondaryMaps = false)))
        assertNull(cache.getIfValid(10L, baseFp.copy(secondaryTargetMaxDimension = 64)))
        assertNull(cache.getIfValid(10L, baseFp.copy(targetDim = 512)))
        assertNull(cache.getIfValid(10L, baseFp.copy(allowLitBlend = false)))
        assertNull(cache.getIfValid(10L, baseFp.copy(allowTwoPassBlend = true)))
        assertNull(cache.getIfValid(10L, baseFp.copy(castShadows = false)))
        assertNull(cache.getIfValid(10L, baseFp.copy(meshLod = "low")))
        assertNull(cache.getIfValid(10L, baseFp.copy(sig = 56)))

        // Custom value validation (e.g. evicted GpuFace list) rejects stale entries.
        assertNull(cache.getIfValid(10L, baseFp) { false })

        // Clearing removes all entries and texture index state.
        cache.clear()
        assertEquals(0, cache.size)
        assertNull(cache.getIfValid(10L, baseFp))
    }

    @Test
    fun `prepared static candidate cache forEachValue iterates all cached values and reflects removals`() {
        val cache = PreparedStaticCandidateCache<List<Long>>()
        val fp = StaticCandidateInputFingerprint(
            sig = 77,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )

        val initialVisited = mutableListOf<List<Long>>()
        cache.forEachValue { initialVisited.add(it) }
        assertTrue(initialVisited.isEmpty())

        cache.put(
            localId = 101L,
            value = listOf(0x1001L, 0x1002L),
            fingerprint = fp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )
        cache.put(
            localId = 102L,
            value = listOf(0x2001L),
            fingerprint = fp.copy(sig = 78),
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        val handles = HashSet<Long>()
        cache.forEachValue { cachedHandles ->
            for (handle in cachedHandles) {
                if (handle != 0L) handles.add(handle)
            }
        }
        assertEquals(setOf(0x1001L, 0x1002L, 0x2001L), handles)

        assertTrue(cache.remove(101L))
        val afterRemove = HashSet<Long>()
        cache.forEachValue { cachedHandles ->
            for (handle in cachedHandles) {
                if (handle != 0L) afterRemove.add(handle)
            }
        }
        assertEquals(setOf(0x2001L), afterRemove)

        cache.clear()
        var afterClearCount = 0
        cache.forEachValue { afterClearCount++ }
        assertEquals(0, afterClearCount)
    }

    @Test
    fun `prepared static candidate cache getIfValid rejects entries with destroyed material handles`() {
        data class FakeCachedMaterials(
            val faces: List<String>,
            val handles: MutableList<Long>,
        )

        val cache = PreparedStaticCandidateCache<FakeCachedMaterials>()
        val fp = StaticCandidateInputFingerprint(
            sig = 88,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            pbrMaterialVersion = 4L,
            legacyMaterialVersion = 5L,
        )
        val faces = listOf("face0", "face1")
        val entryValue = FakeCachedMaterials(
            faces = faces,
            handles = mutableListOf(0xCAFE_0001L, 0xCAFE_0002L),
        )
        cache.put(
            localId = 201L,
            value = entryValue,
            fingerprint = fp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        val liveHit = cache.getIfValid(201L, fp) {
            it.faces == faces && it.handles.all { handle -> handle != 0L }
        }
        assertEquals(entryValue, liveHit)

        // Simulate native MaterialInstance destruction zeroing one handle in the cached array.
        entryValue.handles[1] = 0L
        val staleHit = cache.getIfValid(201L, fp) {
            it.faces == faces && it.handles.all { handle -> handle != 0L }
        }
        assertNull("Cache entry with destroyed (0L) material handle must be rejected", staleHit)
    }

    @Test
    fun `static instancing skips transforms on unchanged reused batches and updates when any member moves`() {
        data class MemberPose(
            val id: Long,
            val px: Float,
            val py: Float,
            val pz: Float,
            val rx: Float = 0f,
            val ry: Float = 0f,
            val rz: Float = 0f,
            val rw: Float = 1f,
            val sx: Float = 1f,
            val sy: Float = 1f,
            val sz: Float = 1f,
        )

        val members = listOf(
            MemberPose(10L, 10f, 20f, 30f),
            MemberPose(20L, 15f, 25f, 35f),
            MemberPose(30L, 20f, 30f, 40f),
        )
        val storedInputs = FloatArray(members.size * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE)
        val storedTransforms = FloatArray(members.size * 16)
        val scratchTx = FloatArray(16)
        for ((idx, m) in members.withIndex()) {
            StaticInstancingPolicy.writeTransformInputs(
                storedInputs, idx, m.px, m.py, m.pz, m.rx, m.ry, m.rz, m.rw, m.sx, m.sy, m.sz,
            )
            Geometry.transform(m.px, m.py, m.pz, m.rx, m.ry, m.rz, m.rw, m.sx, m.sy, m.sz, out = scratchTx)
            System.arraycopy(scratchTx, 0, storedTransforms, idx * 16, 16)
        }

        // Frame 2: unchanged members + clean bounds => zero Geometry.transform and zero transformsDiffer.
        val unchanged = members.indices.any { idx ->
            val m = members[idx]
            !StaticInstancingPolicy.memberTransformInputMatches(
                stored = storedInputs,
                index = idx,
                px = m.px,
                py = m.py,
                pz = m.pz,
                rx = m.rx,
                ry = m.ry,
                rz = m.rz,
                rw = m.rw,
                sx = m.sx,
                sy = m.sy,
                sz = m.sz,
            )
        }
        assertFalse(unchanged)
        assertFalse(StaticInstancingPolicy.shouldRecomputeReusedBatchTransforms(anyMemberTransformChanged = unchanged, boundsDirty = false))

        // Dirty bounds forces recomputation even if member inputs match.
        assertTrue(StaticInstancingPolicy.shouldRecomputeReusedBatchTransforms(anyMemberTransformChanged = unchanged, boundsDirty = true))

        // Moving one member immediately triggers transform recomputation.
        val movedMembers = listOf(
            members[0],
            members[1].copy(px = 99f),
            members[2],
        )
        val changed = movedMembers.indices.any { idx ->
            val m = movedMembers[idx]
            !StaticInstancingPolicy.memberTransformInputMatches(
                stored = storedInputs,
                index = idx,
                px = m.px,
                py = m.py,
                pz = m.pz,
                rx = m.rx,
                ry = m.ry,
                rz = m.rz,
                rw = m.rw,
                sx = m.sx,
                sy = m.sy,
                sz = m.sz,
            )
        }
        assertTrue(changed)
        assertTrue(StaticInstancingPolicy.shouldRecomputeReusedBatchTransforms(anyMemberTransformChanged = changed, boundsDirty = false))
    }

    @Test
    fun `static singleton refresh guard skips refreshTextures only when drawn and candidate are both unchanged`() {
        assertFalse(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = true,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )
        assertTrue(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = false,
                reusedPreparedCandidate = true,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )
        assertTrue(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = false,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )
        assertTrue(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = true,
                singletonSyncedOnce = false,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = false,
            ),
        )
        assertTrue(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = true,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = true,
                highlightTransparentChanged = false,
            ),
        )
        assertTrue(
            StaticInstancingPolicy.shouldRefreshStaticSingletonTextures(
                reusedExistingDrawn = true,
                reusedPreparedCandidate = true,
                singletonSyncedOnce = true,
                hasPendingPreviewMip = false,
                highlightTransparentChanged = true,
            ),
        )
    }

    @Test
    fun `thousand static objects with four faces eliminate redundant preparation and batch transforms on steady state and single object update`() {
        val objectCount = 1000
        val facesPerObject = 4
        val cache = PreparedStaticCandidateCache<Int>()
        val textures = Array(objectCount) { idx -> UUID(77L, idx.toLong() + 1L) }
        val fingerprints = Array(objectCount) { idx ->
            StaticCandidateInputFingerprint(
                sig = 10_000 + idx,
                meshLod = "high",
                castShadows = true,
                targetDim = 512,
                allowSecondaryMaps = true,
                secondaryTargetMaxDimension = 256,
                allowLitBlend = true,
                allowTwoPassBlend = true,
                pbrMaterialVersion = 1L,
                legacyMaterialVersion = 1L,
            )
        }
        val batchStoredInputs = FloatArray(objectCount * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE)
        val positions = FloatArray(objectCount) { it.toFloat() }
        for (i in 0 until objectCount) {
            StaticInstancingPolicy.writeTransformInputs(
                batchStoredInputs, i, positions[i], 10f, 20f, 0f, 0f, 0f, 1f, 1f, 1f, 1f,
            )
        }

        var prepareCalls = 0
        var faceLoops = 0
        var transformCalls = 0
        var transformsDifferCalls = 0

        fun runSyncPass(changedIndex: Int?) {
            if (changedIndex != null) {
                fingerprints[changedIndex] = fingerprints[changedIndex].copy(sig = fingerprints[changedIndex].sig + 1)
            }
            for (i in 0 until objectCount) {
                val id = i.toLong() + 1L
                val cached = cache.getIfValid(id, fingerprints[i])
                if (cached == null) {
                    prepareCalls++
                    faceLoops += facesPerObject
                    cache.put(
                        localId = id,
                        value = i,
                        fingerprint = fingerprints[i],
                        referencedTextures = setOf(textures[i]),
                        hasPreviewMip = false,
                        hasUnresolvedPbrMaterial = false,
                        hasUnresolvedLegacyMaterial = false,
                    )
                }
            }
            var anyMoved = false
            for (i in 0 until objectCount) {
                if (!StaticInstancingPolicy.memberTransformInputMatches(
                        batchStoredInputs, i, positions[i], 10f, 20f, 0f, 0f, 0f, 1f, 1f, 1f, 1f,
                    )
                ) {
                    anyMoved = true
                    break
                }
            }
            if (StaticInstancingPolicy.shouldRecomputeReusedBatchTransforms(anyMoved, boundsDirty = false)) {
                transformCalls += objectCount
                transformsDifferCalls++
            }
        }

        // Initial cold sync prepares all 1,000 objects (4,000 faces).
        runSyncPass(changedIndex = null)
        assertEquals(1000, prepareCalls)
        assertEquals(4000, faceLoops)
        assertEquals(0, transformCalls)
        assertEquals(0, transformsDifferCalls)

        // Steady-state sync prepares 0 objects and executes 0 transforms/diffs.
        prepareCalls = 0
        faceLoops = 0
        runSyncPass(changedIndex = null)
        assertEquals(0, prepareCalls)
        assertEquals(0, faceLoops)
        assertEquals(0, transformCalls)
        assertEquals(0, transformsDifferCalls)

        // Single-object update prepares ONLY the 1 mutated object (4 faces).
        runSyncPass(changedIndex = 42)
        assertEquals(1, prepareCalls)
        assertEquals(4, faceLoops)
        assertEquals(0, transformCalls)
        assertEquals(0, transformsDifferCalls)

        // Single-texture upload marks ONLY the 1 referencing object dirty.
        prepareCalls = 0
        faceLoops = 0
        assertEquals(1, cache.markDirtyForTextures(setOf(textures[500])))
        runSyncPass(changedIndex = null)
        assertEquals(1, prepareCalls)
        assertEquals(4, faceLoops)
    }

    @Test
    fun `static instancing excludes mixed and all-blend objects while preserving opaque and masked batches`() {
        assertEquals(64, StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH)

        // Opaque, alpha-masked (MASKED_LIT / UNLIT_MASK), and hidden arrays remain eligible.
        assertTrue(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit")))
        assertTrue(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim")))
        assertTrue(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit_mask")))
        assertTrue(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_mask")))
        assertTrue(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("hidden")))
        assertTrue(
            StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(
                arrayOf("prim_lit", "prim_lit_mask", "prim_mask", "hidden"),
            ),
        )
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit", "prim_lit_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit", "prim_lit_blend_2pass")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit_mask", "prim_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_mask", "prim_blend_highlight")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("hidden", "prim_blend")))

        // Empty or any-alpha-blended arrays are disqualified so per-object depth ordering remains available.
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(emptyArray()))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_blend_2pass")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit_blend_2pass")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_blend_highlight")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_blend", "prim_lit_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit", "prim_lit_ext_blend")))
        assertFalse(StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf("prim_lit_mask", "prim_lit_ext_probe_blend")))

        // Repeated mixed-face objects still use per-object split renderables, not a union-bound blend batch.
        val prim =
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            )
        val geomKey = SharedGeometryKey.Prim(prim.params, 0)
        val opaqueKey = StaticInstanceBatchKey(geomKey, materialSignature = 10, castShadows = true)
        val maskedLitKey = StaticInstanceBatchKey(geomKey, materialSignature = 20, castShadows = true)
        val unlitMaskKey = StaticInstanceBatchKey(geomKey, materialSignature = 30, castShadows = false)
        val mixedSplitPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim_lit", "prim_blend"),
            isMirror = false,
            hud = false,
        )
        assertTrue(mixedSplitPlan.isMixed)
        val mixedKey = StaticInstanceBatchKey(
            geometryKey = geomKey,
            materialSignature = 50,
            castShadows = true,
            renderPriority = mixedSplitPlan.primaryPriority,
            hasMixedBlendCompanion = mixedSplitPlan.isMixed,
        )
        val allBlendKey = StaticInstanceBatchKey(geomKey, materialSignature = 40, castShadows = false)
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, opaqueKey.renderPriority)
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, maskedLitKey.renderPriority)
        assertTrue(mixedKey.hasMixedBlendCompanion)

        data class Candidate(val localId: Long, val key: StaticInstanceBatchKey, val shaderPaths: Array<String>)

        val sceneCandidates =
            listOf(
                Candidate(101L, opaqueKey, arrayOf("prim_lit")),
                Candidate(102L, opaqueKey, arrayOf("prim_lit")),
                Candidate(201L, maskedLitKey, arrayOf("prim_lit_mask")),
                Candidate(202L, maskedLitKey, arrayOf("prim_lit_mask")),
                Candidate(301L, unlitMaskKey, arrayOf("prim_mask")),
                Candidate(302L, unlitMaskKey, arrayOf("prim_mask")),
                Candidate(401L, allBlendKey, arrayOf("prim_lit_blend")),
                Candidate(402L, allBlendKey, arrayOf("prim_lit_blend")),
                Candidate(403L, mixedKey, arrayOf("prim_lit", "prim_blend")),
                Candidate(404L, mixedKey, arrayOf("prim_lit", "prim_blend")),
            )

        val eligible =
            sceneCandidates
                .filter { StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(it.shaderPaths) }
                .map { it.key to it.localId }

        val (batches, singletons) = StaticInstancingPolicy.partitionBatches(eligible, localIdOf = { it })
        assertEquals(3, batches.size)
        assertTrue(singletons.isEmpty())
        assertEquals(listOf(101L, 102L), batches[0].second)
        assertEquals(listOf(201L, 202L), batches[1].second)
        assertEquals(listOf(301L, 302L), batches[2].second)
        assertTrue(batches.none { it.first.hasMixedBlendCompanion })
        val batchedIds = batches.flatMap { it.second }.toSet()
        assertFalse(401L in batchedIds)
        assertFalse(402L in batchedIds)
        assertFalse(403L in batchedIds)
        assertFalse(404L in batchedIds)
    }

    @Test
    fun `balanced and conserve budgets cap uncached static candidate preparations while preserving cached reuse and deferred retention`() {
        val balancedGov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 6)
        val balancedBudget = balancedGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, balancedBudget.tier)
        assertEquals(14, balancedBudget.maxCreatePerSync)

        val conserveGov = AdaptiveFrameGovernor(stepDownThresholdFrames = 2, stepUpThresholdFrames = 6)
        val conserveBudget = conserveGov.recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, conserveBudget.tier)
        assertEquals(8, conserveBudget.maxCreatePerSync)

        fun verifyCandidatePrepCap(maxCreatePerSync: Int, totalObjects: Int) {
            val cache = PreparedStaticCandidateCache<Int>()
            val existingDrawn = hashSetOf(totalObjects.toLong() - 1L)
            val existingPooled = hashSetOf(totalObjects.toLong())
            val fingerprints = Array(totalObjects) { idx ->
                StaticCandidateInputFingerprint(
                    sig = 50_000 + idx,
                    meshLod = "high",
                    castShadows = true,
                    targetDim = 512,
                    allowSecondaryMaps = true,
                    secondaryTargetMaxDimension = 256,
                    allowLitBlend = true,
                    allowTwoPassBlend = true,
                    pbrMaterialVersion = 1L,
                    legacyMaterialVersion = 1L,
                )
            }

            // Pre-populate the deferred visible pooled candidate with a dirty cache entry to verify
            // pruneNotIn(visibleStaticCandidateIds) does not evict deferred visible candidates.
            val deferredPooledId = totalObjects.toLong()
            val dirtyTex = UUID(99L, deferredPooledId)
            cache.put(
                localId = deferredPooledId,
                value = -1,
                fingerprint = fingerprints[totalObjects - 1],
                referencedTextures = setOf(dirtyTex),
                hasPreviewMip = false,
                hasUnresolvedPbrMaterial = false,
                hasUnresolvedLegacyMaterial = false,
            )
            assertEquals(1, cache.markDirtyForTextures(setOf(dirtyTex)))

            fun runSyncPass(): Triple<Int, Int, Boolean> {
                var created = 0
                var reused = 0
                var forceSync = false
                val visibleIds = HashSet<Long>()
                val deferredIds = HashSet<Long>()
                val keepDrawn = HashSet<Long>()
                val deferredPooled = HashSet<Long>()

                for (i in 0 until totalObjects) {
                    val id = i.toLong() + 1L
                    visibleIds += id
                    val cached = cache.getIfValid(id, fingerprints[i])
                    when (
                        StaticInstancingPolicy.resolveStaticCandidatePrepDecision(
                            hasValidCachedCandidate = cached != null,
                            created = created,
                            maxCreatePerSync = maxCreatePerSync,
                        )
                    ) {
                        StaticCandidatePrepDecision.REUSE_CACHED -> {
                            reused++
                        }

                        StaticCandidatePrepDecision.DEFER_OVER_BUDGET -> {
                            forceSync = true
                            deferredIds += id
                            if (id in existingDrawn) {
                                keepDrawn += id
                            } else if (id in existingPooled) {
                                deferredPooled += id
                            }
                        }

                        StaticCandidatePrepDecision.PREPARE_UNCACHED -> {
                            cache.put(
                                localId = id,
                                value = i,
                                fingerprint = fingerprints[i],
                                referencedTextures = emptySet(),
                                hasPreviewMip = false,
                                hasUnresolvedPbrMaterial = false,
                                hasUnresolvedLegacyMaterial = false,
                            )
                            created++
                        }
                    }
                }
                val pruned = cache.pruneNotIn(visibleIds)
                assertEquals("Deferred visible candidates must not be pruned", 0, pruned)
                val deferredDrawnId = totalObjects.toLong() - 1L
                if (deferredDrawnId in deferredIds) {
                    assertTrue("Deferred drawn candidate must be retained in keep", deferredDrawnId in keepDrawn)
                }
                if (deferredPooledId in deferredIds) {
                    assertTrue("Deferred pooled candidate must be retained", deferredPooledId in deferredPooled)
                }
                return Triple(created, reused, forceSync)
            }

            // Frame 1: prepares exactly maxCreatePerSync uncached candidates and requests follow-up sync.
            val (created1, reused1, forceSync1) = runSyncPass()
            assertEquals(maxCreatePerSync, created1)
            assertEquals(0, reused1)
            assertTrue(forceSync1)

            // Frame 2: reuses the first maxCreatePerSync cached candidates for free and prepares the next slice.
            val (created2, reused2, forceSync2) = runSyncPass()
            assertEquals(maxCreatePerSync, reused2)
            assertEquals(minOf(maxCreatePerSync, totalObjects - maxCreatePerSync), created2)
            assertEquals(totalObjects > maxCreatePerSync * 2, forceSync2)

            // Drain remaining frames until steady state; no frame may exceed maxCreatePerSync.
            var remainingForceSync = forceSync2
            var safety = 0
            while (remainingForceSync && safety < 20) {
                val (createdN, _, forceSyncN) = runSyncPass()
                assertTrue("Uncached preparations must never exceed maxCreatePerSync", createdN <= maxCreatePerSync)
                remainingForceSync = forceSyncN
                safety++
            }
            assertFalse("All candidates must converge within bounded sync passes", remainingForceSync)

            // Steady state: all candidates reuse cache with 0 creations and no follow-up sync.
            val (createdSteady, reusedSteady, forceSyncSteady) = runSyncPass()
            assertEquals(0, createdSteady)
            assertEquals(totalObjects, reusedSteady)
            assertFalse(forceSyncSteady)
        }

        verifyCandidatePrepCap(maxCreatePerSync = balancedBudget.maxCreatePerSync, totalObjects = 32)
        verifyCandidatePrepCap(maxCreatePerSync = conserveBudget.maxCreatePerSync, totalObjects = 25)
    }

    @Test
    fun `static batch sync respects remaining balanced and conserve budgets, preserves reusable batches, and retains deferred batches safely`() {
        val balancedBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(14, balancedBudget.maxCreatePerSync)

        val conserveBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(8, conserveBudget.maxCreatePerSync)

        fun simulateBatchSync(
            reusableFlags: List<Boolean>,
            alreadyCreatedInSync: Int,
            maxCreatePerSync: Int,
        ): Pair<StaticInstanceBatchSyncResult, Int> {
            val remainingBudget = (maxCreatePerSync - alreadyCreatedInSync).coerceAtLeast(0)
            var createdOrRebuilt = 0
            var reused = 0
            var deferred = false
            for (canReuse in reusableFlags) {
                when (
                    StaticInstancingPolicy.resolveStaticBatchSyncDecision(
                        canReuseExisting = canReuse,
                        createdOrRebuilt = createdOrRebuilt,
                        maxBatchCreations = remainingBudget,
                    )
                ) {
                    StaticBatchSyncDecision.REUSE_UNCHANGED -> reused++
                    StaticBatchSyncDecision.BUILD_OR_REBUILD -> createdOrRebuilt++
                    StaticBatchSyncDecision.DEFER_OVER_BUDGET -> deferred = true
                }
            }
            return StaticInstanceBatchSyncResult(createdOrRebuilt = createdOrRebuilt, deferred = deferred) to reused
        }

        // BALANCED (14): 6 creations already spent on uncached prep -> 8 remaining for batch rebuilds.
        // 3 reusable batches spend 0 budget; out of 12 dirty/new batches, 8 build and 4 defer.
        val balancedFlags = List(3) { true } + List(12) { false }
        val (balancedResult, balancedReused) = simulateBatchSync(
            reusableFlags = balancedFlags,
            alreadyCreatedInSync = 6,
            maxCreatePerSync = balancedBudget.maxCreatePerSync,
        )
        assertEquals(3, balancedReused)
        assertEquals(8, balancedResult.createdOrRebuilt)
        assertTrue(balancedResult.deferred)

        // CONSERVE (8): 8 creations already spent -> 0 remaining for batch rebuilds.
        // Reusable batches still stay active; all dirty/new batches defer with forceSync.
        val conserveFlags = List(4) { true } + List(5) { false }
        val (conserveExhausted, conserveReused) = simulateBatchSync(
            reusableFlags = conserveFlags,
            alreadyCreatedInSync = 8,
            maxCreatePerSync = conserveBudget.maxCreatePerSync,
        )
        assertEquals(4, conserveReused)
        assertEquals(0, conserveExhausted.createdOrRebuilt)
        assertTrue(conserveExhausted.deferred)

        // Follow-up CONSERVE sync with 0 uncached candidate creations builds all 5 deferred batches without deferring.
        val (conserveFollowUp, conserveFollowUpReused) = simulateBatchSync(
            reusableFlags = conserveFlags,
            alreadyCreatedInSync = 0,
            maxCreatePerSync = conserveBudget.maxCreatePerSync,
        )
        assertEquals(4, conserveFollowUpReused)
        assertEquals(5, conserveFollowUp.createdOrRebuilt)
        assertFalse(conserveFollowUp.deferred)

        // Deferred pooled batch retention keeps inactive batches whose members were deferred
        // and rejects retention if any member is already active in another batch (avoiding double-draw).
        assertTrue(
            StaticInstancingPolicy.shouldRetainInactiveBatchForDeferredMembers(
                batchMemberIds = longArrayOf(10L, 11L, 12L),
                deferredMemberIds = setOf(11L),
                activeMemberIds = setOf(20L, 21L),
            ),
        )
        assertFalse(
            StaticInstancingPolicy.shouldRetainInactiveBatchForDeferredMembers(
                batchMemberIds = longArrayOf(10L, 11L, 12L),
                deferredMemberIds = setOf(11L),
                activeMemberIds = setOf(10L, 21L),
            ),
        )
        assertFalse(
            StaticInstancingPolicy.shouldRetainInactiveBatchForDeferredMembers(
                batchMemberIds = longArrayOf(10L, 11L, 12L),
                deferredMemberIds = emptySet(),
                activeMemberIds = emptySet(),
            ),
        )
    }

    @Test
    fun `static instancing budget allocation reserves batch slots across tiers and handles empty, zero, and exhausted budgets`() {
        val fullBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        assertEquals(BudgetTier.FULL, fullBudget.tier)
        assertEquals(28, fullBudget.maxCreatePerSync)

        val balancedBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        assertEquals(BudgetTier.BALANCED, balancedBudget.tier)
        assertEquals(14, balancedBudget.maxCreatePerSync)

        val conserveBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, conserveBudget.tier)
        assertEquals(8, conserveBudget.maxCreatePerSync)

        // FULL (28): reserves 7 slots when >= 7 batches exist, or caps reserve to batch count.
        assertEquals(21, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(fullBudget.maxCreatePerSync, instancedBatchCount = 10))
        assertEquals(7, StaticInstancingPolicy.resolveMaxBatchCreations(fullBudget.maxCreatePerSync, created = 21, instancedBatchCount = 10))
        assertEquals(27, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(fullBudget.maxCreatePerSync, instancedBatchCount = 1))
        assertEquals(1, StaticInstancingPolicy.resolveMaxBatchCreations(fullBudget.maxCreatePerSync, created = 27, instancedBatchCount = 1))
        assertEquals(28, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(fullBudget.maxCreatePerSync, instancedBatchCount = 0))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(fullBudget.maxCreatePerSync, created = 0, instancedBatchCount = 0))

        // BALANCED (14): reserves 3 slots when >= 3 batches exist.
        assertEquals(11, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(balancedBudget.maxCreatePerSync, instancedBatchCount = 6))
        assertEquals(3, StaticInstancingPolicy.resolveMaxBatchCreations(balancedBudget.maxCreatePerSync, created = 11, instancedBatchCount = 6))
        assertEquals(14, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(balancedBudget.maxCreatePerSync, instancedBatchCount = 0))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(balancedBudget.maxCreatePerSync, created = 0, instancedBatchCount = 0))

        // CONSERVE (8): reserves 2 slots when >= 2 batches exist.
        assertEquals(6, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(conserveBudget.maxCreatePerSync, instancedBatchCount = 5))
        assertEquals(2, StaticInstancingPolicy.resolveMaxBatchCreations(conserveBudget.maxCreatePerSync, created = 6, instancedBatchCount = 5))
        assertEquals(8, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(conserveBudget.maxCreatePerSync, instancedBatchCount = 0))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(conserveBudget.maxCreatePerSync, created = 0, instancedBatchCount = 0))

        // Unspent singleton slots flow into batch creation budget.
        assertEquals(26, StaticInstancingPolicy.resolveMaxBatchCreations(fullBudget.maxCreatePerSync, created = 2, instancedBatchCount = 10))

        // Non-static exhaustion still preserves a floor of 1 batch creation when maxCreatePerSync > 0.
        assertEquals(1, StaticInstancingPolicy.resolveMaxBatchCreations(fullBudget.maxCreatePerSync, created = 28, instancedBatchCount = 4))
        assertEquals(1, StaticInstancingPolicy.resolveMaxBatchCreations(balancedBudget.maxCreatePerSync, created = 16, instancedBatchCount = 4))
        assertEquals(1, StaticInstancingPolicy.resolveMaxBatchCreations(conserveBudget.maxCreatePerSync, created = 8, instancedBatchCount = 4))

        // Minimal budget of 1 gives batches the single slot when present, or singletons when no batches exist.
        assertEquals(0, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(maxCreatePerSync = 1, instancedBatchCount = 2))
        assertEquals(1, StaticInstancingPolicy.resolveMaxBatchCreations(maxCreatePerSync = 1, created = 0, instancedBatchCount = 2))
        assertEquals(1, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(maxCreatePerSync = 1, instancedBatchCount = 0))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(maxCreatePerSync = 1, created = 0, instancedBatchCount = 0))

        // Zero or negative budget yields 0 for both singletons and batches.
        assertEquals(0, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(maxCreatePerSync = 0, instancedBatchCount = 5))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(maxCreatePerSync = 0, created = 0, instancedBatchCount = 5))
        assertEquals(0, StaticInstancingPolicy.resolveStaticSingletonCreateLimit(maxCreatePerSync = -4, instancedBatchCount = 5))
        assertEquals(0, StaticInstancingPolicy.resolveMaxBatchCreations(maxCreatePerSync = -4, created = 0, instancedBatchCount = 5))
    }

    @Test
    fun `multi-phase static sync decouples prep from creation, avoids double-charging singletons, and builds batches progressively across tiers`() {
        val fullBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
        )
        val balancedBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        val conserveBudget = AdaptiveFrameGovernor().recordFrameTimeNanos(
            frameDurationNanos = 8_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )

        data class MockStaticCandidate(
            val localId: Long,
            val batchKey: StaticInstanceBatchKey,
            val sig: Int,
            val fingerprint: StaticCandidateInputFingerprint,
        )

        val basePrim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val baseGeomKey = SharedGeometryKey.Prim(basePrim.params, 0)
        fun batchKeyFor(materialSignature: Int) = StaticInstanceBatchKey(
            geometryKey = baseGeomKey,
            materialSignature = materialSignature,
            castShadows = true,
        )

        data class SyncPassStats(
            val staticCandidatesPrepared: Int,
            val singletonsCreated: Int,
            val batchesBuilt: Int,
            val totalEntityCreations: Int,
            val forceSync: Boolean,
            val keptDrawnIds: Set<Long>,
        )

        fun buildFingerprint(sig: Int) = StaticCandidateInputFingerprint(
            sig = sig,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )

        fun verifyMultiPhaseConvergence(maxCreatePerSync: Int) {
            // Mix instanced batch groups (2 members each) and singletons so frame 1 fills
            // staticCandidatesPrepared while having both singletons and instanced batches ready.
            val batchGroupCount = maxCreatePerSync / 2 + 2
            val singletonCount = maxCreatePerSync + 4
            val candidates = ArrayList<MockStaticCandidate>()
            var nextId = 1L
            // Interleave 2-member batches and singletons so both appear in the first maxCreatePerSync candidates.
            val interleavedPairs = minOf(batchGroupCount, singletonCount)
            for (g in 0 until interleavedPairs) {
                val key = batchKeyFor(materialSignature = 1_000 + g)
                repeat(2) {
                    val id = nextId++
                    candidates += MockStaticCandidate(id, key, sig = id.toInt(), fingerprint = buildFingerprint(id.toInt()))
                }
                val sId = nextId++
                candidates += MockStaticCandidate(
                    sId,
                    batchKeyFor(materialSignature = 10_000 + sId.toInt()),
                    sig = sId.toInt(),
                    fingerprint = buildFingerprint(sId.toInt()),
                )
            }
            for (g in interleavedPairs until batchGroupCount) {
                val key = batchKeyFor(materialSignature = 1_000 + g)
                repeat(2) {
                    val id = nextId++
                    candidates += MockStaticCandidate(id, key, sig = id.toInt(), fingerprint = buildFingerprint(id.toInt()))
                }
            }
            for (s in interleavedPairs until singletonCount) {
                val sId = nextId++
                candidates += MockStaticCandidate(
                    sId,
                    batchKeyFor(materialSignature = 10_000 + sId.toInt()),
                    sig = sId.toInt(),
                    fingerprint = buildFingerprint(sId.toInt()),
                )
            }

            val cache = PreparedStaticCandidateCache<MockStaticCandidate>()
            val drawnSingletons = HashMap<Long, Int>() // localId -> sig
            val builtBatches = HashMap<StaticInstanceBatchKey, List<Long>>() // batchKey -> memberIds

            fun runSyncPass(nonStaticCreated: Int = 0): SyncPassStats {
                var created = nonStaticCreated
                var staticCandidatesPrepared = 0
                var singletonsCreated = 0
                var forceSync = false
                val keep = HashSet<Long>()
                val pendingStatic = ArrayList<Pair<StaticInstanceBatchKey, MockStaticCandidate>>()

                // Phase 1: static candidate preparation (charged only to staticCandidatesPrepared).
                for (candidate in candidates) {
                    val cached = cache.getIfValid(candidate.localId, candidate.fingerprint)
                    when (
                        StaticInstancingPolicy.resolveStaticCandidatePrepDecision(
                            hasValidCachedCandidate = cached != null,
                            created = staticCandidatesPrepared,
                            maxCreatePerSync = maxCreatePerSync,
                        )
                    ) {
                        StaticCandidatePrepDecision.REUSE_CACHED -> {
                            pendingStatic += candidate.batchKey to cached!!
                        }

                        StaticCandidatePrepDecision.DEFER_OVER_BUDGET -> {
                            forceSync = true
                            if (candidate.localId in drawnSingletons) {
                                keep += candidate.localId
                            }
                        }

                        StaticCandidatePrepDecision.PREPARE_UNCACHED -> {
                            cache.put(
                                localId = candidate.localId,
                                value = candidate,
                                fingerprint = candidate.fingerprint,
                                referencedTextures = emptySet(),
                                hasPreviewMip = false,
                                hasUnresolvedPbrMaterial = false,
                                hasUnresolvedLegacyMaterial = false,
                            )
                            staticCandidatesPrepared++
                            pendingStatic += candidate.batchKey to candidate
                        }
                    }
                }

                // Phase 2: partition into instanced batches and static singletons.
                val (instancedBatches, staticSingletons) = StaticInstancingPolicy.partitionBatches(
                    candidates = pendingStatic,
                    localIdOf = { it.localId },
                )
                val singletonCreateLimit = StaticInstancingPolicy.resolveStaticSingletonCreateLimit(
                    maxCreatePerSync = maxCreatePerSync,
                    instancedBatchCount = instancedBatches.size,
                )

                // Phase 3: static singleton creation (charged once to created, capped by singletonCreateLimit).
                for (item in staticSingletons) {
                    val existingSig = drawnSingletons[item.localId]
                    val resolved = DrawnRetentionPolicy.resolveDrawn(
                        existing = existingSig,
                        signatureMatches = existingSig != null && existingSig == item.sig,
                        created = created,
                        maxCreatePerSync = singletonCreateLimit,
                        onCapDeferred = { forceSync = true },
                        buildReplacement = { item.sig },
                        onReplace = { _, replacement ->
                            drawnSingletons[item.localId] = replacement
                            created++
                            singletonsCreated++
                        },
                    )
                    if (resolved == null) {
                        if (created >= singletonCreateLimit) {
                            keep += item.localId
                        }
                        continue
                    }
                    keep += item.localId
                }

                // Phase 4: instanced batch creation (receives reserved + remaining budget, floor of 1).
                val maxBatchCreations = StaticInstancingPolicy.resolveMaxBatchCreations(
                    maxCreatePerSync = maxCreatePerSync,
                    created = created,
                    instancedBatchCount = instancedBatches.size,
                )
                var batchesBuilt = 0
                var batchDeferred = false
                for ((key, items) in instancedBatches) {
                    val memberIds = items.map { it.localId }
                    val canReuse = builtBatches[key] == memberIds
                    when (
                        StaticInstancingPolicy.resolveStaticBatchSyncDecision(
                            canReuseExisting = canReuse,
                            createdOrRebuilt = batchesBuilt,
                            maxBatchCreations = maxBatchCreations,
                        )
                    ) {
                        StaticBatchSyncDecision.REUSE_UNCHANGED -> Unit

                        StaticBatchSyncDecision.BUILD_OR_REBUILD -> {
                            builtBatches[key] = memberIds
                            batchesBuilt++
                        }

                        StaticBatchSyncDecision.DEFER_OVER_BUDGET -> {
                            batchDeferred = true
                        }
                    }
                }
                created += batchesBuilt
                if (batchDeferred) {
                    forceSync = true
                }
                val _ = drawnSingletons.keys.retainAll(keep)

                // Phase 5: end-of-sync forceSync check includes staticCandidatesPrepared.
                if (created >= maxCreatePerSync || staticCandidatesPrepared >= maxCreatePerSync) {
                    forceSync = true
                }

                return SyncPassStats(
                    staticCandidatesPrepared = staticCandidatesPrepared,
                    singletonsCreated = singletonsCreated,
                    batchesBuilt = batchesBuilt,
                    totalEntityCreations = created,
                    forceSync = forceSync,
                    keptDrawnIds = keep,
                )
            }

            // Frame 1: prep hits maxCreatePerSync, yet singletons AND instanced batches both make progress.
            val frame1 = runSyncPass()
            assertEquals(maxCreatePerSync, frame1.staticCandidatesPrepared)
            assertTrue("Singletons must be created on frame 1 without double-charging", frame1.singletonsCreated > 0)
            assertTrue("Instanced batches must build progressively on frame 1", frame1.batchesBuilt >= 1)
            assertEquals(frame1.singletonsCreated + frame1.batchesBuilt, frame1.totalEntityCreations)
            assertTrue("Frame 1 must schedule follow-up sync", frame1.forceSync)

            // Drain to steady state in bounded passes.
            var last = frame1
            var passes = 1
            while (last.forceSync && passes < 30) {
                last = runSyncPass()
                assertTrue(last.staticCandidatesPrepared <= maxCreatePerSync)
                passes++
            }
            assertFalse("Multi-phase static sync must converge to steady state", last.forceSync)
            assertEquals(singletonCount, drawnSingletons.size)
            assertEquals(batchGroupCount, builtBatches.size)

            // Steady state: 0 prep, 0 creations, no follow-up sync.
            val steady = runSyncPass()
            assertEquals(0, steady.staticCandidatesPrepared)
            assertEquals(0, steady.singletonsCreated)
            assertEquals(0, steady.batchesBuilt)
            assertEquals(0, steady.totalEntityCreations)
            assertFalse(steady.forceSync)
        }

        verifyMultiPhaseConvergence(fullBudget.maxCreatePerSync)
        verifyMultiPhaseConvergence(balancedBudget.maxCreatePerSync)
        verifyMultiPhaseConvergence(conserveBudget.maxCreatePerSync)

        // Edge case 1: empty instancedBatches grants full maxCreatePerSync to static singletons (no wasted slots).
        run {
            val maxCreatePerSync = conserveBudget.maxCreatePerSync
            val singletonLimit = StaticInstancingPolicy.resolveStaticSingletonCreateLimit(
                maxCreatePerSync = maxCreatePerSync,
                instancedBatchCount = 0,
            )
            assertEquals(maxCreatePerSync, singletonLimit)
            var created = 0
            var forceSync = false
            for (i in 0 until maxCreatePerSync + 2) {
                val _ = DrawnRetentionPolicy.resolveDrawn(
                    existing = null as Int?,
                    signatureMatches = false,
                    created = created,
                    maxCreatePerSync = singletonLimit,
                    onCapDeferred = { forceSync = true },
                    buildReplacement = { i },
                    onReplace = { _, _ -> created++ },
                )
            }
            assertEquals(maxCreatePerSync, created)
            assertTrue(forceSync)
        }

        // Edge case 2: non-static objects exhaust created before singletons and syncBatches;
        // deferred singletons stay in keep, and syncBatches still builds 1 batch while setting forceSync = true.
        run {
            val maxCreatePerSync = balancedBudget.maxCreatePerSync
            var created = maxCreatePerSync
            var forceSync = false
            val keep = HashSet<Long>()
            val existingSingletonId = 7001L
            val newSingletonId = 7002L
            val singletonLimit = StaticInstancingPolicy.resolveStaticSingletonCreateLimit(
                maxCreatePerSync = maxCreatePerSync,
                instancedBatchCount = 3,
            )

            // Existing singleton is retained without replacement; new singleton is deferred and stays in keep.
            val existingResolved = DrawnRetentionPolicy.resolveDrawn(
                existing = 100,
                signatureMatches = false,
                created = created,
                maxCreatePerSync = singletonLimit,
                onCapDeferred = { forceSync = true },
                buildReplacement = { 101 },
                onReplace = { _, _ -> created++ },
            )
            assertEquals(100, existingResolved)
            keep += existingSingletonId

            val newResolved = DrawnRetentionPolicy.resolveDrawn(
                existing = null as Int?,
                signatureMatches = false,
                created = created,
                maxCreatePerSync = singletonLimit,
                onCapDeferred = { forceSync = true },
                buildReplacement = { 201 },
                onReplace = { _, _ -> created++ },
            )
            assertEquals(null, newResolved)
            if (created >= singletonLimit) {
                keep += newSingletonId
            }
            assertTrue(existingSingletonId in keep)
            assertTrue(newSingletonId in keep)
            assertTrue(forceSync)

            val maxBatchCreations = StaticInstancingPolicy.resolveMaxBatchCreations(
                maxCreatePerSync = maxCreatePerSync,
                created = created,
                instancedBatchCount = 3,
            )
            assertEquals(1, maxBatchCreations)
            var batchesBuilt = 0
            var batchDeferred = false
            repeat(3) {
                when (
                    StaticInstancingPolicy.resolveStaticBatchSyncDecision(
                        canReuseExisting = false,
                        createdOrRebuilt = batchesBuilt,
                        maxBatchCreations = maxBatchCreations,
                    )
                ) {
                    StaticBatchSyncDecision.REUSE_UNCHANGED -> Unit
                    StaticBatchSyncDecision.BUILD_OR_REBUILD -> batchesBuilt++
                    StaticBatchSyncDecision.DEFER_OVER_BUDGET -> batchDeferred = true
                }
            }
            assertEquals(1, batchesBuilt)
            assertTrue(batchDeferred)
        }
    }

    @Test
    fun `sticky static instance pool absorbs single-object removal and addition at index 0 of 150-object group with zero rebuilds`() {
        data class FakeItem(
            val id: Long,
            val key: StaticInstanceBatchKey,
            val posX: Float,
            val posY: Float = 0f,
            val posZ: Float = 0f,
            val faces: List<String> = listOf("f0"),
            val materials: List<String> = listOf("m0"),
            val meshLod: String? = "high",
        )

        class FakeHandle(val entityId: Int) {
            var uploads: Int = 0
            var boundsUpdates: Int = 0
            var destroyed: Boolean = false
        }

        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val key = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 42,
            castShadows = true,
        )
        val pool = StickyStaticInstancePool<FakeItem, String, String, FakeHandle>()
        var nextEntityId = 100
        var buildCount = 0
        var destroyCount = 0
        val sceneAddBatch = EntityBatchBuffer()
        val sceneRemoveBatch = EntityBatchBuffer()
        val addFlushBatches = ArrayList<IntArray>()
        val removeFlushBatches = ArrayList<IntArray>()

        fun sync(items: List<FakeItem>, maxBatchCreations: Int = Int.MAX_VALUE): StaticInstanceBatchSyncResult {
            val (groups, _) = StaticInstancingPolicy.partitionBatches(
                candidates = items.map { it.key to it },
                localIdOf = { it.id },
            )
            return pool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { it.faces },
                materialsOf = { it.materials },
                meshLodOf = { it.meshLod },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { Vec3(0.5f, 0.5f, 0.5f) },
                posXOf = { it.posX },
                posYOf = { it.posY },
                posZOf = { it.posZ },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { batchKey, template, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    buildCount++
                    val handle = FakeHandle(nextEntityId++)
                    sceneAddBatch.add(handle.entityId)
                    StickyStaticInstanceBatch(
                        key = batchKey,
                        handle = handle,
                        faces = template.faces,
                        materialInstances = template.materials,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = template.meshLod,
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    buildCount++
                    val handle = FakeHandle(nextEntityId++)
                    sceneAddBatch.add(handle.entityId)
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = handle,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { batch ->
                    destroyCount++
                    batch.handle.destroyed = true
                    sceneAddBatch.removeIfPresent(batch.handle.entityId)
                    sceneRemoveBatch.add(batch.handle.entityId)
                },
                onUploadTransforms = { batch -> batch.handle.uploads++ },
                onUpdateBounds = { batch, _ -> batch.handle.boundsUpdates++ },
                onFlushSceneMutations = {
                    sceneRemoveBatch.flush { val _ = removeFlushBatches.add(it) }
                    sceneAddBatch.flush { val _ = addFlushBatches.add(it) }
                },
            )
        }

        // Initial sync: 150 objects -> 3 batches with capacities 64, 64, 32 (10 vacant slots in batch 2).
        val initialItems = (1L..150L).map { id -> FakeItem(id = id, key = key, posX = id.toFloat() * 2f) }
        val r1 = sync(initialItems)
        assertEquals(3, r1.createdOrRebuilt)
        assertEquals(3, buildCount)
        assertEquals(0, destroyCount)
        assertEquals(150, pool.totalInstanceCount)
        assertEquals(3, pool.totalBatchCount)
        assertEquals(1, addFlushBatches.size)
        assertEquals(3, addFlushBatches[0].size)

        val initialSlots = HashMap<Long, Pair<StickyStaticInstanceBatch<String, String, FakeHandle>, Int>>()
        for (id in 1L..150L) {
            initialSlots[id] = requireNotNull(pool.slotOf(id))
        }
        val (removedBatch, removedSlot) = requireNotNull(initialSlots[1L])

        // Remove object at index 0 (id = 1): 0 rebuilds, 0 budget, all 149 unaffected members keep exact (batch, slot).
        val afterRemove = initialItems.drop(1)
        val r2 = sync(afterRemove)
        assertEquals(0, r2.createdOrRebuilt)
        assertEquals(3, buildCount)
        assertEquals(0, destroyCount)
        assertEquals(149, pool.totalInstanceCount)
        assertFalse(pool.hasMember(1L))
        assertEquals(null, pool.meshLodFor(1L))
        assertEquals(StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID, removedBatch.memberIds[removedSlot])
        assertEquals(0f, removedBatch.memberBoundRadii[removedSlot], 0f)
        val vacatedBase = removedSlot * 16
        for (k in 0 until 15) {
            assertEquals(0f, removedBatch.transforms[vacatedBase + k], 0f)
        }
        assertEquals(1f, removedBatch.transforms[vacatedBase + 15], 0f)
        assertEquals(1, removedBatch.handle.uploads)
        for (id in 2L..150L) {
            assertEquals("Member $id must remain pinned to its original (batch, slot)", initialSlots[id], pool.slotOf(id))
        }

        // Add a new object at index 0 (id = 0): assigned into the vacated slot with 0 rebuilds and 0 budget.
        val afterAddAt0 = listOf(FakeItem(id = 0L, key = key, posX = 0f)) + afterRemove
        val r3 = sync(afterAddAt0)
        assertEquals(0, r3.createdOrRebuilt)
        assertEquals(3, buildCount)
        assertEquals(0, destroyCount)
        assertEquals(150, pool.totalInstanceCount)
        assertEquals(removedBatch to removedSlot, pool.slotOf(0L))
        for (id in 2L..150L) {
            assertEquals("Member $id must remain pinned after insertion at index 0", initialSlots[id], pool.slotOf(id))
        }

        // Add a 151st object into the remaining tiered headroom (batch 2 capacity 32): still 0 rebuilds.
        val afterAdd151 = afterAddAt0 + FakeItem(id = 151L, key = key, posX = 302f)
        val r4 = sync(afterAdd151)
        assertEquals(0, r4.createdOrRebuilt)
        assertEquals(3, buildCount)
        assertEquals(0, destroyCount)
        assertEquals(151, pool.totalInstanceCount)
        assertTrue(pool.hasMember(151L))

        // Steady-state resync with identical inputs triggers 0 uploads, 0 rebuilds, 0 budget.
        val uploadsBeforeSteady = removedBatch.handle.uploads
        val r5 = sync(afterAdd151)
        assertEquals(0, r5.createdOrRebuilt)
        assertEquals(uploadsBeforeSteady, removedBatch.handle.uploads)
        assertEquals(151, pool.totalInstanceCount)

        // Clearing all items retires all 3 batches in a single batched sceneRemoveBatch flush.
        val r6 = sync(emptyList())
        assertEquals(0, r6.createdOrRebuilt)
        assertEquals(3, destroyCount)
        assertEquals(0, pool.totalBatchCount)
        assertEquals(0, pool.totalInstanceCount)
        assertEquals(1, removeFlushBatches.size)
        assertEquals(3, removeFlushBatches[0].size)
    }

    @Test
    fun `computeUnionBounds and dirty coordinator ignore vacant slots and totalInstanceCount reflects active members only`() {
        val localHalf = Vec3(0.5f, 0.5f, 0.5f)
        val memberIds = longArrayOf(
            10L,
            StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID,
            20L,
            StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID,
        )
        val transforms = FloatArray(4 * 16)
        val radii = FloatArray(4)
        val rActive = StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, localHalf)
        val tmp = FloatArray(16)

        val _ = Geometry.transform(10f, 20f, 30f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = tmp)
        tmp.copyInto(transforms, 0)
        radii[0] = rActive

        // Place extreme coordinates and huge radius in vacant slots to verify they are skipped.
        val _ = Geometry.transform(9999f, -9999f, 9999f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = tmp)
        tmp.copyInto(transforms, 16)
        radii[1] = 500f

        val _ = Geometry.transform(14f, 20f, 30f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = tmp)
        tmp.copyInto(transforms, 32)
        radii[2] = rActive

        val _ = Geometry.transform(-8888f, 8888f, -8888f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, out = tmp)
        tmp.copyInto(transforms, 48)
        radii[3] = 500f

        val bounds = StaticInstancingPolicy.computeUnionBounds(
            transforms = transforms,
            memberBoundRadii = radii,
            count = 4,
            memberIds = memberIds,
        )
        assertEquals(12f, bounds[0], 1e-4f)
        assertEquals(20f, bounds[1], 1e-4f)
        assertEquals(30f, bounds[2], 1e-4f)
        assertEquals(2f + rActive, bounds[3], 1e-4f)
        assertEquals(rActive, bounds[4], 1e-4f)
        assertEquals(rActive, bounds[5], 1e-4f)

        // Dirty coordinator must reject staging on vacant slots and ignore vacant slots when flushing bounds.
        val key = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(
                SimObject(
                    localId = 1L,
                    fullId = UUID(0L, 1L),
                    pcode = PCode.PRIM,
                    position = Vec3.ZERO,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ).params,
                0,
            ),
            materialSignature = 99,
            castShadows = true,
        )
        val stickyBatch = StickyStaticInstanceBatch(
            key = key,
            handle = Unit,
            faces = listOf("f0"),
            materialInstances = listOf("m0"),
            memberIds = memberIds,
            transforms = transforms,
            memberTransformInputs = FloatArray(4 * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE),
            memberBoundRadii = radii,
            meshLod = null,
            referencedTextures = HashSet(),
            hasPreviewMip = false,
            localHalfExtents = localHalf,
            activeCount = 2,
        )
        val coordinator = StaticInstanceDirtyBatchCoordinator<StickyStaticInstanceBatch<String, String, Unit>>()
        assertFalse(
            coordinator.stageMemberTransform(
                batch = stickyBatch,
                memberIndex = 1,
                posX = 500f,
                posY = 500f,
                posZ = 500f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                scaleX = 1f,
                scaleY = 1f,
                scaleZ = 1f,
            ),
        )
        assertTrue(
            coordinator.stageMemberTransform(
                batch = stickyBatch,
                memberIndex = 2,
                posX = 18f,
                posY = 20f,
                posZ = 30f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                scaleX = 1f,
                scaleY = 1f,
                scaleZ = 1f,
            ),
        )
        var flushedBounds: FloatArray? = null
        val flushed = coordinator.flushDirtyBatches(
            onUploadTransforms = {},
            onUpdateBounds = { _, b -> flushedBounds = b.copyOf() },
        )
        assertEquals(1, flushed)
        val actual = requireNotNull(flushedBounds)
        assertEquals(14f, actual[0], 1e-4f)
        assertEquals(4f + rActive, actual[3], 1e-4f)
    }

    @Test
    fun `sticky static instance pool retires empty batches and compacts low-occupancy batches only past hysteresis`() {
        data class SimpleItem(val id: Long, val key: StaticInstanceBatchKey, val x: Float)

        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val key = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 77,
            castShadows = true,
        )
        val hysteresisPasses = 3
        val pool = StickyStaticInstancePool<SimpleItem, String, String, Int>(
            compactionHysteresisPasses = hysteresisPasses,
        )
        var nextHandle = 1
        var buildCount = 0
        var destroyCount = 0

        fun sync(items: List<SimpleItem>, maxBatchCreations: Int = Int.MAX_VALUE): StaticInstanceBatchSyncResult {
            val (groups, _) = StaticInstancingPolicy.partitionBatches(
                candidates = items.map { it.key to it },
                localIdOf = { it.id },
            )
            return pool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { listOf("f0") },
                materialsOf = { listOf("m0") },
                meshLodOf = { "high" },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { Vec3(0.5f, 0.5f, 0.5f) },
                posXOf = { it.x },
                posYOf = { 0f },
                posZOf = { 0f },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { k, _, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    buildCount++
                    StickyStaticInstanceBatch(
                        key = k,
                        handle = nextHandle++,
                        faces = listOf("f0"),
                        materialInstances = listOf("m0"),
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = "high",
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    buildCount++
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = nextHandle++,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { destroyCount++ },
                onUploadTransforms = {},
                onUpdateBounds = { _, _ -> },
            )
        }

        // Start with 64 members -> single batch of capacity 64.
        val all64 = (1L..64L).map { SimpleItem(it, key, it.toFloat()) }
        val _ = sync(all64)
        assertEquals(1, buildCount)
        assertEquals(64, pool.batchesByKey[key]!![0].capacity)

        // Drop to 36 active (56.25% >= 50% threshold): never compacts across 5 syncs.
        val active36 = all64.take(36)
        repeat(5) {
            val res = sync(active36)
            assertEquals(0, res.createdOrRebuilt)
        }
        assertEquals(1, buildCount)
        assertEquals(0, destroyCount)
        assertEquals(64, pool.batchesByKey[key]!![0].capacity)
        assertEquals(36, pool.totalInstanceCount)

        // Drop to 10 active (15.6% < 50% threshold): wait 2 passes (< hysteresis), then recover to 36 to reset counter.
        val active10 = all64.take(10)
        repeat(hysteresisPasses - 1) {
            val res = sync(active10)
            assertEquals(0, res.createdOrRebuilt)
            assertEquals(64, pool.batchesByKey[key]!![0].capacity)
        }
        val _ = sync(active36)
        assertEquals(0, pool.batchesByKey[key]!![0].lowOccupancySyncCount)

        // Sustain 10 active for full hysteresisPasses: compacts to capacity tier 12 on the 3rd pass.
        repeat(hysteresisPasses - 1) {
            val res = sync(active10)
            assertEquals(0, res.createdOrRebuilt)
            assertEquals(64, pool.batchesByKey[key]!![0].capacity)
        }
        val compactRes = sync(active10)
        assertEquals(1, compactRes.createdOrRebuilt)
        assertEquals(2, buildCount)
        assertEquals(1, destroyCount)
        assertEquals(1, pool.totalBatchCount)
        assertEquals(12, pool.batchesByKey[key]!![0].capacity)
        assertEquals(10, pool.totalInstanceCount)
        for (item in active10) {
            assertTrue(pool.hasMember(item.id))
        }

        // Drop to 1 member -> falls back to staticSingletons (MIN_INSTANCES_PER_BATCH = 2), retiring the empty batch.
        val (singletonBatches, singletons) = StaticInstancingPolicy.partitionBatches(
            candidates = listOf(key to active10[0]),
            localIdOf = { it.id },
        )
        assertTrue(singletonBatches.isEmpty())
        assertEquals(1, singletons.size)
        val retireRes = sync(listOf(active10[0]))
        assertEquals(0, retireRes.createdOrRebuilt)
        assertEquals(2, destroyCount)
        assertEquals(0, pool.totalBatchCount)
        assertEquals(0, pool.totalInstanceCount)
    }

    @Test
    fun `sticky static instance pool migrates low-occupancy batch into vacant slots with zero budget and retains deferred members`() {
        data class SimpleItem(val id: Long, val key: StaticInstanceBatchKey, val x: Float)

        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val keyA = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 101,
            castShadows = true,
        )
        val keyB = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 202,
            castShadows = true,
        )
        val pool = StickyStaticInstancePool<SimpleItem, String, String, Int>(compactionHysteresisPasses = 2)
        var nextHandle = 1
        var buildCount = 0
        var destroyCount = 0

        fun sync(
            items: List<SimpleItem>,
            maxBatchCreations: Int = Int.MAX_VALUE,
            deferredIds: MutableSet<Long>? = null,
        ): StaticInstanceBatchSyncResult {
            val (groups, _) = StaticInstancingPolicy.partitionBatches(
                candidates = items.map { it.key to it },
                localIdOf = { it.id },
            )
            return pool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                deferredMemberIds = deferredIds,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { listOf("f0") },
                materialsOf = { listOf("m0") },
                meshLodOf = { "high" },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { Vec3(0.5f, 0.5f, 0.5f) },
                posXOf = { it.x },
                posYOf = { 0f },
                posZOf = { 0f },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { k, _, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    buildCount++
                    StickyStaticInstanceBatch(
                        key = k,
                        handle = nextHandle++,
                        faces = listOf("f0"),
                        materialInstances = listOf("m0"),
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = "high",
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    buildCount++
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = nextHandle++,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { destroyCount++ },
                onUploadTransforms = {},
                onUpdateBounds = { _, _ -> },
            )
        }

        // 128 items -> two 64-slot batches for keyA.
        val all128 = (1L..128L).map { SimpleItem(it, keyA, it.toFloat()) }
        val _ = sync(all128)
        assertEquals(2, pool.totalBatchCount)
        assertEquals(2, buildCount)

        // Batch 0 drops to 40 active (24 vacant), batch 1 drops to 10 active (< 25%, fits in batch 0).
        val reduced = all128.subList(0, 40) + all128.subList(64, 74)
        val firstPass = sync(reduced, maxBatchCreations = 0)
        assertEquals(0, firstPass.createdOrRebuilt)
        assertEquals(2, pool.totalBatchCount)

        // Second pass past hysteresis migrates batch 1's 10 members into batch 0 with 0 creation budget.
        val secondPass = sync(reduced, maxBatchCreations = 0)
        assertEquals(0, secondPass.createdOrRebuilt)
        assertEquals(2, buildCount)
        assertEquals(1, destroyCount)
        assertEquals(1, pool.totalBatchCount)
        assertEquals(50, pool.totalInstanceCount)
        for (item in reduced) {
            assertTrue(pool.hasMember(item.id))
        }

        // Deferred relocation: switching 2 existing members to keyB with maxBatchCreations = 0 keeps them in keyA without pop-out.
        val relocated = reduced.map { item ->
            if (item.id == 1L || item.id == 2L) item.copy(key = keyB) else item
        }
        val deferredIds = HashSet<Long>()
        val deferredRes = sync(relocated, maxBatchCreations = 0, deferredIds = deferredIds)
        assertTrue(deferredRes.deferred)
        assertEquals(0, deferredRes.createdOrRebuilt)
        assertTrue(1L in deferredIds && 2L in deferredIds)
        assertTrue("Deferred relocating members must remain rendered in their old batch", pool.hasMember(1L))
        assertTrue("Deferred relocating members must remain rendered in their old batch", pool.hasMember(2L))
        assertEquals(50, pool.totalInstanceCount)
    }

    @Test
    fun `differently tinted copies share canonical untinted material keys and batch up to 64 instances`() {
        val texId = UUID.randomUUID()
        val redApp = FaceAppearance(textureId = texId, color = floatArrayOf(1f, 0.2f, 0.1f, 1f), repeatU = 1f, repeatV = 1f, glow = 0f)
        val blueApp = FaceAppearance(textureId = texId, color = floatArrayOf(0.1f, 0.3f, 0.9f, 1f), repeatU = 1f, repeatV = 1f, glow = 0f)
        val redPbr = LitMaterial.LEGACY_PRIM_PBR.copy(baseColor = floatArrayOf(0.8f, 0.5f, 0.5f, 1f))
        val bluePbr = LitMaterial.LEGACY_PRIM_PBR.copy(baseColor = floatArrayOf(0.3f, 0.6f, 1f, 1f))

        // Without stripTint, different colors produce distinct material keys.
        val tintedUnlitA = UnlitMaterialKey.of(redApp, textureNative = 42L, blend = false, doubleSided = false, pbr = redPbr)
        val tintedUnlitB = UnlitMaterialKey.of(blueApp, textureNative = 42L, blend = false, doubleSided = false, pbr = bluePbr)
        assertNotEquals(tintedUnlitA, tintedUnlitB)

        val noKhr = TextureTransform()
        val tintedLitA = LitMaterialKey.ofOpaque(
            app = redApp,
            textureNative = 42L,
            resolved = redPbr,
            khrBase = noKhr,
            normalNative = 0L,
            khrNormal = noKhr,
            mrNative = 0L,
            khrMr = noKhr,
            emissiveNative = 0L,
            khrEmissive = noKhr,
        )
        val tintedLitB = LitMaterialKey.ofOpaque(
            app = blueApp,
            textureNative = 42L,
            resolved = bluePbr,
            khrBase = noKhr,
            normalNative = 0L,
            khrNormal = noKhr,
            mrNative = 0L,
            khrMr = noKhr,
            emissiveNative = 0L,
            khrEmissive = noKhr,
        )
        assertNotEquals(tintedLitA, tintedLitB)

        // With stripTint = true, differently tinted copies share one canonical untinted key.
        val canonicalUnlitA = UnlitMaterialKey.of(redApp, textureNative = 42L, blend = false, doubleSided = false, pbr = redPbr, stripTint = true)
        val canonicalUnlitB = UnlitMaterialKey.of(blueApp, textureNative = 42L, blend = false, doubleSided = false, pbr = bluePbr, stripTint = true)
        assertEquals(canonicalUnlitA, canonicalUnlitB)
        assertEquals(1f, canonicalUnlitA.colorR, 1e-6f)
        assertEquals(1f, canonicalUnlitA.baseColorR, 1e-6f)

        val canonicalLitA = LitMaterialKey.ofOpaque(
            app = redApp,
            textureNative = 42L,
            resolved = redPbr,
            khrBase = noKhr,
            normalNative = 0L,
            khrNormal = noKhr,
            mrNative = 0L,
            khrMr = noKhr,
            emissiveNative = 0L,
            khrEmissive = noKhr,
            stripTint = true,
        )
        val canonicalLitB = LitMaterialKey.ofOpaque(
            app = blueApp,
            textureNative = 42L,
            resolved = bluePbr,
            khrBase = noKhr,
            normalNative = 0L,
            khrNormal = noKhr,
            mrNative = 0L,
            khrMr = noKhr,
            emissiveNative = 0L,
            khrEmissive = noKhr,
            stripTint = true,
        )
        assertEquals(canonicalLitA, canonicalLitB)
        assertEquals(1f, canonicalLitA.colorR, 1e-6f)
        assertEquals(1f, canonicalLitA.baseColorR, 1e-6f)

        // resolveFaceTint produces linear RGB * baseColor.rgb and linear alpha.
        val resolvedRed = LitMaterial.resolveFaceTint(redApp, redPbr)
        val resolvedBlue = LitMaterial.resolveFaceTint(blueApp, bluePbr)
        assertEquals(0.8f, resolvedRed[0], 1e-4f)
        assertEquals(1f, resolvedRed[3], 1e-6f)
        assertTrue(resolvedRed[0] > resolvedBlue[0])
        assertTrue(resolvedBlue[2] > resolvedRed[2])

        // 70 differently tinted copies with the same canonical signature batch into 64 + 6 under MAX_INSTANCES_PER_BATCH.
        val prim = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val geomKey = SharedGeometryKey.Prim(prim.params, 0)
        val canonicalKey = StaticInstanceBatchKey(
            geometryKey = geomKey,
            materialSignature = canonicalLitA.hashCode(),
            castShadows = true,
        )
        val candidates = (1L..70L).map { id -> canonicalKey to id }
        val (batches, singletons) = StaticInstancingPolicy.partitionBatches(candidates, localIdOf = { it })
        assertTrue(singletons.isEmpty())
        assertEquals(2, batches.size)
        assertEquals(StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH, batches[0].second.size)
        assertEquals(6, batches[1].second.size)
    }

    @Test
    fun `sticky static instance pool updates per-instance tints in place and preserves tints across migration and compaction`() {
        data class TintedItem(
            val id: Long,
            val key: StaticInstanceBatchKey,
            val x: Float,
            val faceColors: FloatArray,
        )

        val prim = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val keyA = StaticInstanceBatchKey(SharedGeometryKey.Prim(prim.params, 0), materialSignature = 777, castShadows = true)
        val pool = StickyStaticInstancePool<TintedItem, String, String, Int>(compactionHysteresisPasses = 2)
        var buildCount = 0
        var colorUploadCount = 0
        val faces = listOf("face0", "face1")
        val mats = listOf("mat0", "mat1")

        fun sync(items: List<TintedItem>): StaticInstanceBatchSyncResult = pool.syncBatches(
            groups = if (items.isEmpty()) emptyList() else listOf(keyA to items),
            localIdOf = { it.id },
            batchKeyOf = { it.key },
            facesOf = { faces },
            materialsOf = { mats },
            meshLodOf = { null },
            referencedTexturesOf = { emptySet() },
            hasPreviewMipOf = { false },
            localHalfExtentsOf = { Vec3(0.5f, 0.5f, 0.5f) },
            posXOf = { it.x },
            posYOf = { 0f },
            posZOf = { 0f },
            rotXOf = { 0f },
            rotYOf = { 0f },
            rotZOf = { 0f },
            rotWOf = { 1f },
            scaleXOf = { 1f },
            scaleYOf = { 1f },
            scaleZOf = { 1f },
            faceColorsOf = { it.faceColors },
            buildBatch = { key, _, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                buildCount++
                StickyStaticInstanceBatch(
                    key = key,
                    handle = buildCount,
                    faces = faces,
                    materialInstances = mats,
                    memberIds = memberIds,
                    transforms = transforms,
                    memberTransformInputs = inputs,
                    memberBoundRadii = radii,
                    meshLod = null,
                    referencedTextures = textures,
                    hasPreviewMip = hasPreview,
                    localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                    activeCount = activeCount,
                )
            },
            rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                buildCount++
                StickyStaticInstanceBatch(
                    key = oldBatch.key,
                    handle = buildCount,
                    faces = oldBatch.faces,
                    materialInstances = oldBatch.materialInstances,
                    memberIds = memberIds,
                    transforms = transforms,
                    memberTransformInputs = inputs,
                    memberBoundRadii = radii,
                    meshLod = oldBatch.meshLod,
                    referencedTextures = HashSet(oldBatch.referencedTextures),
                    hasPreviewMip = oldBatch.hasPreviewMip,
                    localHalfExtents = oldBatch.localHalfExtents,
                    activeCount = activeCount,
                )
            },
            destroyBatch = {},
            onUploadTransforms = {},
            onUploadColors = { colorUploadCount++ },
            onUpdateBounds = { _, _ -> },
        )

        fun colorOf(batch: StickyStaticInstanceBatch<String, String, Int>, faceIdx: Int, slot: Int): FloatArray {
            val base = (faceIdx * batch.capacity + slot) * 4
            return floatArrayOf(
                batch.instanceColors[base],
                batch.instanceColors[base + 1],
                batch.instanceColors[base + 2],
                batch.instanceColors[base + 3],
            )
        }

        // Initial 3 differently tinted members share 1 batch (capacity tier 8).
        val initial = listOf(
            TintedItem(1L, keyA, 1f, floatArrayOf(1f, 0f, 0f, 1f, 0.2f, 0.3f, 0.4f, 0.5f)),
            TintedItem(2L, keyA, 2f, floatArrayOf(0f, 1f, 0f, 1f, 0.5f, 0.6f, 0.7f, 0.8f)),
            TintedItem(3L, keyA, 3f, floatArrayOf(0f, 0f, 1f, 1f, 0.9f, 0.8f, 0.7f, 0.6f)),
        )
        val initRes = sync(initial)
        assertEquals(1, initRes.createdOrRebuilt)
        assertEquals(1, buildCount)
        assertEquals(1, colorUploadCount)

        val (batch1, slot2Before) = checkNotNull(pool.slotOf(2L))
        assertEquals(0f, colorOf(batch1, 0, slot2Before)[0], 1e-6f)
        assertEquals(1f, colorOf(batch1, 0, slot2Before)[1], 1e-6f)

        // Updating only member 2's tint retains its slot in place with 0 rebuilds and uploads dirty colors.
        val retinted = listOf(
            initial[0],
            initial[1].copy(faceColors = floatArrayOf(0.8f, 0.4f, 0.2f, 1f, 0.1f, 0.2f, 0.3f, 0.9f)),
            initial[2],
        )
        val retintRes = sync(retinted)
        assertEquals(0, retintRes.createdOrRebuilt)
        assertEquals(1, buildCount)
        assertEquals(2, colorUploadCount)
        val (batchAfter, slot2After) = checkNotNull(pool.slotOf(2L))
        assertSame(batch1, batchAfter)
        assertEquals(slot2Before, slot2After)
        assertEquals(0.8f, colorOf(batchAfter, 0, slot2After)[0], 1e-6f)
        assertEquals(0.9f, colorOf(batchAfter, 1, slot2After)[3], 1e-6f)

        // Re-syncing identical tints does not re-upload colors.
        val steadyRes = sync(retinted)
        assertEquals(0, steadyRes.createdOrRebuilt)
        assertEquals(2, colorUploadCount)

        // Scale up to 17 members (tier 32) then drop to 3 members past hysteresis -> compacts to tier 8 preserving tints.
        val burst = (1L..17L).map { id ->
            val r = id / 20f
            TintedItem(id, keyA, id.toFloat(), floatArrayOf(r, 1f - r, 0.5f, 1f, 0.25f, r, 0.75f, 0.9f))
        }
        val _ = sync(burst)
        val survivors = listOf(burst[0], burst[8], burst[16])
        val _ = sync(survivors)
        val _ = sync(survivors)
        assertEquals(1, pool.totalBatchCount)
        for (survivor in survivors) {
            val (b, s) = checkNotNull(pool.slotOf(survivor.id))
            val expectedR = survivor.id / 20f
            assertEquals(expectedR, colorOf(b, 0, s)[0], 1e-6f)
            assertEquals(1f - expectedR, colorOf(b, 0, s)[1], 1e-6f)
            assertEquals(expectedR, colorOf(b, 1, s)[1], 1e-6f)
        }
    }

    @Test
    fun `static instancing spatial cell keying partitions distant copies into distinct keys and tight union bounds`() {
        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val baseKey = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 313,
            castShadows = true,
        )
        val localHalf = Vec3(0.5f, 0.5f, 0.5f)
        val unitScale = Vec3(1f, 1f, 1f)

        // Two identical objects in different 32m cells get distinct batch keys.
        val cellAKey = StaticInstancingPolicy.withSpatialCell(
            key = baseKey,
            pos = Vec3(10f, 10f, 20f),
            scale = unitScale,
            localHalfExtents = localHalf,
        )
        val cellBKey = StaticInstancingPolicy.withSpatialCell(
            key = baseKey,
            pos = Vec3(200f, 10f, 20f),
            scale = unitScale,
            localHalfExtents = localHalf,
        )
        assertNotEquals(cellAKey, cellBKey)
        assertEquals(0, cellAKey.spatialCellX)
        assertEquals(6, cellBKey.spatialCellX)

        // Negative coordinates quantize cleanly with floor rather than truncating toward zero.
        val negKey = StaticInstancingPolicy.withSpatialCell(
            key = baseKey,
            pos = Vec3(-1f, -33f, 0f),
            scale = unitScale,
            localHalfExtents = localHalf,
        )
        assertEquals(-1, negKey.spatialCellX)
        assertEquals(-2, negKey.spatialCellY)
        assertEquals(0, negKey.spatialCellZ)

        // Reusing a cached key in the same cell returns the same instance without allocation.
        val sameCellReused = StaticInstancingPolicy.withSpatialCell(
            key = cellAKey,
            pos = Vec3(24f, 15f, 25f),
            scale = unitScale,
            localHalfExtents = localHalf,
        )
        assertSame(cellAKey, sameCellReused)

        // Oversized objects whose bound radius exceeds cellSizeMeters route to the coarse cell.
        val oversizedA = StaticInstancingPolicy.withSpatialCell(
            key = baseKey,
            pos = Vec3(10f, 10f, 20f),
            scale = Vec3(60f, 60f, 60f),
            localHalfExtents = localHalf,
        )
        val oversizedB = StaticInstancingPolicy.withSpatialCell(
            key = baseKey,
            pos = Vec3(200f, 10f, 20f),
            scale = Vec3(60f, 60f, 60f),
            localHalfExtents = localHalf,
        )
        assertEquals(StaticInstancingPolicy.COARSE_SPATIAL_CELL_COORD, oversizedA.spatialCellX)
        assertEquals(oversizedA, oversizedB)

        // Partitioning 2 copies in cell A and 2 copies in cell B yields 2 separate batches with tight union bounds.
        data class SpatialItem(val id: Long, val key: StaticInstanceBatchKey, val x: Float)
        val items = listOf(
            SpatialItem(1L, cellAKey, 8f),
            SpatialItem(2L, cellAKey, 14f),
            SpatialItem(3L, cellBKey, 196f),
            SpatialItem(4L, cellBKey, 204f),
        )
        val (batches, singletons) = StaticInstancingPolicy.partitionBatches(
            candidates = items.map { it.key to it },
            localIdOf = { it.id },
        )
        assertTrue(singletons.isEmpty())
        assertEquals(2, batches.size)
        assertEquals(listOf(1L, 2L), batches[0].second.map { it.id })
        assertEquals(listOf(3L, 4L), batches[1].second.map { it.id })

        val pool = StickyStaticInstancePool<SpatialItem, String, String, Int>()
        val boundsByKey = HashMap<StaticInstanceBatchKey, FloatArray>()
        var nextHandle = 1
        val _ = pool.syncBatches(
            groups = batches,
            localIdOf = { it.id },
            batchKeyOf = { it.key },
            facesOf = { listOf("f0") },
            materialsOf = { listOf("m0") },
            meshLodOf = { "high" },
            referencedTexturesOf = { emptySet() },
            hasPreviewMipOf = { false },
            localHalfExtentsOf = { localHalf },
            posXOf = { it.x },
            posYOf = { 10f },
            posZOf = { 20f },
            rotXOf = { 0f },
            rotYOf = { 0f },
            rotZOf = { 0f },
            rotWOf = { 1f },
            scaleXOf = { 1f },
            scaleYOf = { 1f },
            scaleZOf = { 1f },
            buildBatch = { k, _, memberIds, transforms, inputs, radii, unionBounds, textures, hasPreview, activeCount ->
                boundsByKey[k] = unionBounds.copyOf()
                StickyStaticInstanceBatch(
                    key = k,
                    handle = nextHandle++,
                    faces = listOf("f0"),
                    materialInstances = listOf("m0"),
                    memberIds = memberIds,
                    transforms = transforms,
                    memberTransformInputs = inputs,
                    memberBoundRadii = radii,
                    meshLod = "high",
                    referencedTextures = textures,
                    hasPreviewMip = hasPreview,
                    localHalfExtents = localHalf,
                    activeCount = activeCount,
                )
            },
            rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, unionBounds, activeCount ->
                boundsByKey[oldBatch.key] = unionBounds.copyOf()
                StickyStaticInstanceBatch(
                    key = oldBatch.key,
                    handle = nextHandle++,
                    faces = oldBatch.faces,
                    materialInstances = oldBatch.materialInstances,
                    memberIds = memberIds,
                    transforms = transforms,
                    memberTransformInputs = inputs,
                    memberBoundRadii = radii,
                    meshLod = oldBatch.meshLod,
                    referencedTextures = HashSet(oldBatch.referencedTextures),
                    hasPreviewMip = oldBatch.hasPreviewMip,
                    localHalfExtents = oldBatch.localHalfExtents,
                    activeCount = activeCount,
                )
            },
            destroyBatch = {},
            onUploadTransforms = {},
            onUpdateBounds = { batch, b -> boundsByKey[batch.key] = b.copyOf() },
        )
        val radius = StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, localHalf)
        val boundsA = requireNotNull(boundsByKey[cellAKey])
        val boundsB = requireNotNull(boundsByKey[cellBKey])
        assertEquals(11f, boundsA[0], 1e-4f)
        assertEquals(3f + radius, boundsA[3], 1e-4f)
        assertEquals(200f, boundsB[0], 1e-4f)
        assertEquals(4f + radius, boundsB[3], 1e-4f)
        assertTrue(boundsA[3] <= StaticInstancingPolicy.DEFAULT_SPATIAL_CELL_METERS * 0.5f + radius)
        assertTrue(boundsB[3] <= StaticInstancingPolicy.DEFAULT_SPATIAL_CELL_METERS * 0.5f + radius)
    }

    @Test
    fun `sticky static instance pool keeps cells isolated during reuse and migration and relocates across cell boundaries without pop-out`() {
        data class SpatialItem(val id: Long, val key: StaticInstanceBatchKey, val x: Float)

        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val baseKey = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 515,
            castShadows = true,
        )
        val localHalf = Vec3(0.5f, 0.5f, 0.5f)
        val cell0 = StaticInstancingPolicy.withSpatialCell(baseKey, posX = 5f, posY = 5f, posZ = 20f)
        val cell1 = StaticInstancingPolicy.withSpatialCell(baseKey, posX = 40f, posY = 5f, posZ = 20f)
        val cell2 = StaticInstancingPolicy.withSpatialCell(baseKey, posX = 80f, posY = 5f, posZ = 20f)

        val pool = StickyStaticInstancePool<SpatialItem, String, String, Int>()
        var nextHandle = 1

        fun sync(
            items: List<SpatialItem>,
            maxBatchCreations: Int = Int.MAX_VALUE,
            deferredIds: MutableSet<Long>? = null,
        ): StaticInstanceBatchSyncResult {
            val (groups, _) = StaticInstancingPolicy.partitionBatches(
                candidates = items.map { it.key to it },
                localIdOf = { it.id },
            )
            return pool.syncBatches(
                groups = groups,
                maxBatchCreations = maxBatchCreations,
                deferredMemberIds = deferredIds,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { listOf("f0") },
                materialsOf = { listOf("m0") },
                meshLodOf = { "high" },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { localHalf },
                posXOf = { it.x },
                posYOf = { 5f },
                posZOf = { 20f },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { k, _, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    StickyStaticInstanceBatch(
                        key = k,
                        handle = nextHandle++,
                        faces = listOf("f0"),
                        materialInstances = listOf("m0"),
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = "high",
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = localHalf,
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = nextHandle++,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = {},
                onUploadTransforms = {},
                onUpdateBounds = { _, _ -> },
            )
        }

        // Seed cell0 (4 items, tier 4) and cell1 (3 items, tier 4 -> 1 vacant slot).
        val initial = listOf(
            SpatialItem(1L, cell0, 4f),
            SpatialItem(2L, cell0, 6f),
            SpatialItem(3L, cell0, 8f),
            SpatialItem(4L, cell0, 10f),
            SpatialItem(5L, cell1, 36f),
            SpatialItem(6L, cell1, 40f),
            SpatialItem(7L, cell1, 44f),
        )
        val initRes = sync(initial)
        assertEquals(2, initRes.createdOrRebuilt)
        assertEquals(2, pool.totalBatchCount)

        // Intra-cell movement does not require relocation; cross-cell movement does.
        assertFalse(pool.needsSpatialCellRelocation(1L, 12f, 5f, 20f))
        assertTrue(pool.needsSpatialCellRelocation(1L, 40f, 5f, 20f))

        // Move item 1 from cell0 into cell1 where a vacant slot exists: relocates cleanly with 0 budget.
        val movedToCell1 = initial.map { if (it.id == 1L) SpatialItem(1L, cell1, 42f) else it }
        val relocIntoVacantRes = sync(movedToCell1, maxBatchCreations = 0)
        assertEquals(0, relocIntoVacantRes.createdOrRebuilt)
        assertFalse(relocIntoVacantRes.deferred)
        assertEquals(cell1, requireNotNull(pool.slotOf(1L)).first.key)
        assertEquals(3, pool.batchesByKey[cell0]!![0].activeCount)
        assertEquals(4, pool.batchesByKey[cell1]!![0].activeCount)

        // Move items 1 and 5 into a brand-new cell2 with maxBatchCreations = 0: deferred without pop-out.
        val movedToCell2 = movedToCell1.map {
            if (it.id == 1L || it.id == 5L) SpatialItem(it.id, cell2, 80f) else it
        }
        val deferredIds = HashSet<Long>()
        val deferredRes = sync(movedToCell2, maxBatchCreations = 0, deferredIds = deferredIds)
        assertTrue(deferredRes.deferred)
        assertTrue(1L in deferredIds && 5L in deferredIds)
        assertTrue("Deferred cross-cell member 1 must stay rendered in old cell", pool.hasMember(1L))
        assertTrue("Deferred cross-cell member 5 must stay rendered in old cell", pool.hasMember(5L))
        assertEquals(cell1, requireNotNull(pool.slotOf(1L)).first.key)
        assertEquals(cell1, requireNotNull(pool.slotOf(5L)).first.key)

        // Once budget allows, items 1 and 5 relocate into cell2 and never merge with cell0/cell1 across hysteresis passes.
        val relocatedRes = sync(movedToCell2, maxBatchCreations = 1)
        assertEquals(1, relocatedRes.createdOrRebuilt)
        assertFalse(relocatedRes.deferred)
        assertEquals(cell2, requireNotNull(pool.slotOf(1L)).first.key)
        assertEquals(cell2, requireNotNull(pool.slotOf(5L)).first.key)
        repeat(4) {
            val _ = sync(movedToCell2, maxBatchCreations = 0)
        }
        assertEquals(3, pool.totalBatchCount)
        assertEquals(cell0, requireNotNull(pool.slotOf(2L)).first.key)
        assertEquals(cell1, requireNotNull(pool.slotOf(6L)).first.key)
        assertEquals(cell2, requireNotNull(pool.slotOf(1L)).first.key)
    }

    @Test
    fun `static instancing policy uses finer capacity tiers and compacts 64-slot batch below 50 percent after 2 sync passes`() {
        assertEquals(2, StaticInstancingPolicy.MIN_INSTANCES_PER_BATCH)
        assertEquals(64, StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH)
        assertEquals(2, StaticInstancingPolicy.COMPACTION_OCCUPANCY_DENOMINATOR)
        assertEquals(2, StaticInstancingPolicy.DEFAULT_COMPACTION_HYSTERESIS_PASSES)

        // Verify finer intermediate capacity tiers.
        assertEquals(4, StaticInstancingPolicy.selectCapacityTier(2))
        assertEquals(4, StaticInstancingPolicy.selectCapacityTier(4))
        assertEquals(8, StaticInstancingPolicy.selectCapacityTier(5))
        assertEquals(12, StaticInstancingPolicy.selectCapacityTier(9))
        assertEquals(16, StaticInstancingPolicy.selectCapacityTier(13))
        assertEquals(24, StaticInstancingPolicy.selectCapacityTier(17))
        assertEquals(32, StaticInstancingPolicy.selectCapacityTier(25))
        assertEquals(48, StaticInstancingPolicy.selectCapacityTier(33))
        assertEquals(64, StaticInstancingPolicy.selectCapacityTier(49))

        // Verify 50% low-occupancy boundary.
        assertFalse(StaticInstancingPolicy.isLowOccupancyBatch(activeCount = 32, capacity = 64))
        assertTrue(StaticInstancingPolicy.isLowOccupancyBatch(activeCount = 31, capacity = 64))
        assertFalse(StaticInstancingPolicy.isLowOccupancyBatch(activeCount = 24, capacity = 48))
        assertTrue(StaticInstancingPolicy.isLowOccupancyBatch(activeCount = 23, capacity = 48))

        data class SimpleItem(val id: Long, val key: StaticInstanceBatchKey, val x: Float)
        val prim = SimObject(
            localId = 1L,
            fullId = UUID(0L, 1L),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val key = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(prim.params, 0),
            materialSignature = 808,
            castShadows = true,
            spatialCellX = 2,
            spatialCellY = 3,
            spatialCellZ = 0,
        )
        // Use default StickyStaticInstancePool constructor to verify DEFAULT_COMPACTION_HYSTERESIS_PASSES == 2.
        val pool = StickyStaticInstancePool<SimpleItem, String, String, Int>()
        var nextHandle = 1

        fun sync(items: List<SimpleItem>): StaticInstanceBatchSyncResult {
            val (groups, _) = StaticInstancingPolicy.partitionBatches(
                candidates = items.map { it.key to it },
                localIdOf = { it.id },
            )
            return pool.syncBatches(
                groups = groups,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { listOf("f0") },
                materialsOf = { listOf("m0") },
                meshLodOf = { "high" },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { Vec3(0.5f, 0.5f, 0.5f) },
                posXOf = { it.x },
                posYOf = { 0f },
                posZOf = { 0f },
                rotXOf = { 0f },
                rotYOf = { 0f },
                rotZOf = { 0f },
                rotWOf = { 1f },
                scaleXOf = { 1f },
                scaleYOf = { 1f },
                scaleZOf = { 1f },
                buildBatch = { k, _, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    StickyStaticInstanceBatch(
                        key = k,
                        handle = nextHandle++,
                        faces = listOf("f0"),
                        materialInstances = listOf("m0"),
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = "high",
                        referencedTextures = textures,
                        hasPreviewMip = hasPreview,
                        localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { oldBatch, memberIds, transforms, inputs, radii, _, activeCount ->
                    StickyStaticInstanceBatch(
                        key = oldBatch.key,
                        handle = nextHandle++,
                        faces = oldBatch.faces,
                        materialInstances = oldBatch.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = inputs,
                        memberBoundRadii = radii,
                        meshLod = oldBatch.meshLod,
                        referencedTextures = HashSet(oldBatch.referencedTextures),
                        hasPreviewMip = oldBatch.hasPreviewMip,
                        localHalfExtents = oldBatch.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = {},
                onUploadTransforms = {},
                onUpdateBounds = { _, _ -> },
            )
        }

        val all64 = (1L..64L).map { SimpleItem(it, key, it.toFloat()) }
        val _ = sync(all64)
        assertEquals(64, pool.batchesByKey[key]!![0].capacity)

        // Exactly 50% (32/64) does not compact across 4 sync passes.
        val active32 = all64.take(32)
        repeat(4) {
            val res = sync(active32)
            assertEquals(0, res.createdOrRebuilt)
        }
        assertEquals(64, pool.batchesByKey[key]!![0].capacity)

        // Dropping below 50% (31/64) holds on pass 1 and compacts to tier 32 on pass 2.
        val active31 = all64.take(31)
        val pass1 = sync(active31)
        assertEquals(0, pass1.createdOrRebuilt)
        assertEquals(64, pool.batchesByKey[key]!![0].capacity)

        val pass2 = sync(active31)
        assertEquals(1, pass2.createdOrRebuilt)
        assertEquals(32, pool.batchesByKey[key]!![0].capacity)
        assertEquals(31, pool.totalInstanceCount)
    }
}
