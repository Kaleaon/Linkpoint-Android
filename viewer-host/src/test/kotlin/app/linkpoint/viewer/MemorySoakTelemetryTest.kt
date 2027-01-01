package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for [MemorySoakBudgetCeiling], [MemorySoakEvaluator], and [MemorySoakReport].
 *
 * Covers both positive plateau/trim behaviors and negative regression cases (simulated GPU/native
 * leaks across teleports and bypassed trim callbacks).
 */
class MemorySoakTelemetryTest {

    private fun standardProfile(): MemoryBudgetProfile = MemoryBudgetProfile.forDevice(
        maxHeapBytes = 512L * 1024L * 1024L,
        totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
        vramBudgetMb = 256,
        isLowRamDevice = false,
        deviceTier = DeviceTier.STANDARD,
    )

    private fun constrainedProfile(): MemoryBudgetProfile = MemoryBudgetProfile.forDevice(
        maxHeapBytes = 256L * 1024L * 1024L,
        totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
        vramBudgetMb = 128,
        isLowRamDevice = true,
        deviceTier = DeviceTier.CONSTRAINED,
    )

    private fun highEndProfile(): MemoryBudgetProfile = MemoryBudgetProfile.forDevice(
        maxHeapBytes = 512L * 1024L * 1024L,
        totalDeviceRamBytes = 12L * 1024L * 1024L * 1024L,
        vramBudgetMb = 512,
        isLowRamDevice = false,
        deviceTier = DeviceTier.HIGH_END,
    )

    @Test
    fun ceilingDerivedFromProfileScalesWithBudgetProfile() {
        val standard = MemorySoakBudgetCeiling.fromProfile(standardProfile())
        val constrained = MemorySoakBudgetCeiling.fromProfile(constrainedProfile())

        assertTrue("Standard ceiling should exceed constrained ceiling", standard.maxTotalPssKb > constrained.maxTotalPssKb)
        assertTrue(
            "Standard native+graphics ceiling should exceed constrained ceiling",
            standard.maxNativeAndGraphicsPssKb > constrained.maxNativeAndGraphicsPssKb,
        )
        assertTrue("Total ceiling must exceed native+graphics ceiling", standard.maxTotalPssKb > standard.maxNativeAndGraphicsPssKb)
        assertTrue(
            "Loopback-calibrated 6 GiB ceiling (${standard.maxTotalPssKb}KB) must stay below 800 MiB",
            standard.maxTotalPssKb < 800L * 1024L,
        )
        assertTrue(
            "Loopback-calibrated 6 GiB ceiling (${standard.maxTotalPssKb}KB) must stay above observed ATD baseline",
            standard.maxTotalPssKb > 450L * 1024L,
        )
        assertTrue(
            "Constrained API 34 ATD ceiling (${constrained.maxTotalPssKb}KB) must respect 512 MiB SwiftShader floor",
            constrained.maxTotalPssKb >= MemorySoakBudgetCeiling.MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB,
        )
        assertEquals(MemorySoakBudgetCeiling.DEFAULT_WARMUP_CYCLES, standard.warmupCycles)
    }

    @Test
    fun plateauEvaluatorFailsWhenPeakTotalPssExceedsCalibratedCeiling() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(constrainedProfile(), warmupCycles = 2)
        val overCeilingKb = (ceiling.maxTotalPssKb + 32_768L).toInt()
        val samples = List(8) { idx ->
            PssMemorySample(
                label = "Over Ceiling Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 40_000,
                nativePssKb = 100_000,
                graphicsPssKb = 0,
                totalPssKb = overCeilingKb,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertFalse("Peak total PSS above calibrated ceiling must fail plateau evaluation", eval.passed)
        assertTrue(
            "Expected ceiling violation, got ${eval.violations}",
            eval.violations.any { it.contains("ceiling", ignoreCase = true) },
        )
    }

    @Test
    fun plateauEvaluatorPassesOnNoisyBoundedPlateauAfterWarmup() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        // Warmup climbs from 180MB -> 260MB, then oscillates on a bounded ~260MB plateau (GC jitter).
        val pssSeriesKb = listOf(
            180_000,
            235_000,
            262_000,
            258_000,
            264_000,
            259_000,
            263_000,
            260_000,
            265_000,
            258_000,
            262_000,
            261_000,
        )
        val samples = pssSeriesKb.mapIndexed { idx, totalKb ->
            PssMemorySample(
                label = "Soak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = (totalKb - 110_000),
                graphicsPssKb = 50_000,
                totalPssKb = totalKb,
                gpuTextureBytes = 24L * 1024L * 1024L,
                gpuGeometryBytes = 4L * 1024L * 1024L,
                sharedPoolBytes = 8L * 1024L * 1024L,
                activeDrawnCount = 16,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertTrue("Expected bounded plateau to pass, violations=${eval.violations}", eval.passed)
        assertTrue("Violations should be empty", eval.violations.isEmpty())
        assertEquals(samples.size, eval.totalSamples)
    }

    @Test
    fun plateauEvaluatorFailsOnSimulatedUnboundedTeleportLeak() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        // Simulated leak: +12 MB retained per teleport across 12 cycles.
        val samples = List(12) { idx ->
            val leakedKb = idx * 12_288
            PssMemorySample(
                label = "Soak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000 + leakedKb / 2,
                graphicsPssKb = 60_000 + leakedKb / 2,
                totalPssKb = 220_000 + leakedKb,
                gpuTextureBytes = (16L + idx * 8L) * 1024L * 1024L,
                gpuGeometryBytes = (4L + idx * 2L) * 1024L * 1024L,
                sharedPoolBytes = 8L * 1024L * 1024L,
                activeDrawnCount = 16,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertFalse("Simulated teleport leak must fail plateau evaluation", eval.passed)
        assertTrue("Expected slope or median growth violation, got ${eval.violations}", eval.violations.isNotEmpty())
        assertTrue("Expected positive slope > limit", eval.slopeKbPerCycle > ceiling.maxPostWarmupSlopeKbPerCycle)
    }

    @Test
    fun plateauEvaluatorFailsOnModeratePerTeleportLeakUnderTightenedCeiling() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        // Moderate leak: +1.5 MiB (1,536 KB) retained per teleport across 12 cycles.
        // Previously passed under the 2,048 KB/cycle ceiling; must fail under the tightened 1,024 KB/cycle ceiling.
        val samples = List(12) { idx ->
            val leakedKb = idx * 1_536
            PssMemorySample(
                label = "Soak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000 + leakedKb / 2,
                graphicsPssKb = 60_000 + leakedKb / 2,
                totalPssKb = 220_000 + leakedKb,
                gpuTextureBytes = (16L + idx) * 1024L * 1024L,
                gpuGeometryBytes = 4L * 1024L * 1024L,
                sharedPoolBytes = 8L * 1024L * 1024L,
                activeDrawnCount = 16,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertFalse("Moderate 1.5 MiB/cycle leak must fail tightened plateau evaluation", eval.passed)
        assertTrue("Expected slope violation, got ${eval.violations}", eval.violations.any { "slope" in it })
        assertTrue(
            "Expected slope (${eval.slopeKbPerCycle}) > ceiling (${ceiling.maxPostWarmupSlopeKbPerCycle})",
            eval.slopeKbPerCycle > ceiling.maxPostWarmupSlopeKbPerCycle,
        )
    }

    @Test
    fun ceilingFromProfileHonorsOptionalSlopeAndGrowthOverrides() {
        val custom = MemorySoakBudgetCeiling.fromProfile(
            profile = standardProfile(),
            warmupCycles = 3,
            maxPostWarmupSlopeKbPerCycle = 512.0,
            maxPostWarmupMedianGrowthKb = 6L * 1024L,
        )
        assertEquals(3, custom.warmupCycles)
        assertEquals(512.0, custom.maxPostWarmupSlopeKbPerCycle, 0.001)
        assertEquals(6L * 1024L, custom.maxPostWarmupMedianGrowthKb)

        val sanitized = MemorySoakBudgetCeiling.fromProfile(
            profile = standardProfile(),
            warmupCycles = -1,
            maxPostWarmupSlopeKbPerCycle = Double.NaN,
            maxPostWarmupMedianGrowthKb = -500L,
        )
        assertEquals(0, sanitized.warmupCycles)
        assertEquals(MemorySoakBudgetCeiling.DEFAULT_MAX_SLOPE_KB_PER_CYCLE, sanitized.maxPostWarmupSlopeKbPerCycle, 0.001)
        assertEquals(0L, sanitized.maxPostWarmupMedianGrowthKb)
    }

    @Test
    fun backgroundTrimEvaluatorRequiresCacheResidencyDropWithoutRequiringPssDrop() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 10,
            dalvikPssKb = 72_000,
            nativePssKb = 140_000,
            graphicsPssKb = 95_000,
            totalPssKb = 307_000,
            gpuTextureBytes = 48L * 1024L * 1024L,
            gpuGeometryBytes = 12L * 1024L * 1024L,
            sharedPoolBytes = 16L * 1024L * 1024L,
            activeDrawnCount = 16,
        )

        val postUnchangedCache = preTrim.copy(label = "post-TRIM_MEMORY_BACKGROUND", cycleIndex = 11)
        val failedEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postUnchangedCache,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = false,
        )
        assertFalse("TRIM_MEMORY_BACKGROUND must fail when cache residency does not drop", failedEval.passed)
        assertEquals(1, failedEval.violations.size)

        val postDroppedCacheOnly = preTrim.copy(
            label = "post-TRIM_MEMORY_BACKGROUND",
            cycleIndex = 11,
            gpuTextureBytes = 12L * 1024L * 1024L,
            sharedPoolBytes = 0L,
        )
        val passedEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postDroppedCacheOnly,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = false,
        )
        assertTrue("TRIM_MEMORY_BACKGROUND should pass when cache residency drops even without PSS drop", passedEval.passed)
        assertTrue(passedEval.cacheResidencyDeltaBytes > 0L)

        // When requireNativeOrGraphicsPssDrop = true (as enforced by MultiTeleportPssSoakInstrumentationTest),
        // dropping only cache residency without native/graphics PSS reduction must fail on hardware GLES.
        val strictFailedEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postDroppedCacheOnly,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = true,
        )
        assertFalse(
            "TRIM_MEMORY_BACKGROUND with requireNativeOrGraphicsPssDrop=true must fail when PSS does not drop",
            strictFailedEval.passed,
        )
    }

    @Test
    fun backgroundTrimWithPssGateRespectsSwiftShaderNativeJitterTolerance() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 11,
            dalvikPssKb = 14_200,
            nativePssKb = 37_098,
            graphicsPssKb = 0,
            totalPssKb = 433_257,
            gpuTextureBytes = 151_360L,
            gpuGeometryBytes = 1_308L,
            sharedPoolBytes = 38_592L,
        )
        val postWithinTolerance = preTrim.copy(
            label = "post-TRIM_MEMORY_BACKGROUND",
            cycleIndex = 13,
            dalvikPssKb = 12_005,
            nativePssKb = 37_098 + MemorySoakEvaluator.SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB,
            totalPssKb = 432_686,
            gpuTextureBytes = 0L,
            sharedPoolBytes = 0L,
        )
        val passEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postWithinTolerance,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = true,
        )
        assertTrue(
            "SwiftShader TRIM_MEMORY_BACKGROUND should accept bounded <=512 KiB native jitter when caches and total PSS drop: ${passEval.violations}",
            passEval.passed,
        )

        val postExceedsTolerance = postWithinTolerance.copy(
            nativePssKb = preTrim.nativePssKb + MemorySoakEvaluator.SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB + 1,
        )
        val failEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postExceedsTolerance,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = true,
        )
        assertFalse(
            "SwiftShader TRIM_MEMORY_BACKGROUND must fail when native jitter exceeds 512 KiB (+513 KiB)",
            failEval.passed,
        )
    }

    @Test
    fun trimEvaluatorPassesWhenCacheResidencyAndGraphicsNativePssDecrease() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 10,
            dalvikPssKb = 72_000,
            nativePssKb = 140_000,
            graphicsPssKb = 95_000,
            totalPssKb = 307_000,
            gpuTextureBytes = 48L * 1024L * 1024L,
            gpuGeometryBytes = 12L * 1024L * 1024L,
            sharedPoolBytes = 16L * 1024L * 1024L,
            activeDrawnCount = 16,
        )
        val postTrim = PssMemorySample(
            label = "post-onLowMemory",
            cycleIndex = 11,
            dalvikPssKb = 68_000,
            nativePssKb = 115_000,
            graphicsPssKb = 70_000,
            totalPssKb = 253_000,
            gpuTextureBytes = 8L * 1024L * 1024L,
            gpuGeometryBytes = 2L * 1024L * 1024L,
            sharedPoolBytes = 0L,
            activeDrawnCount = 16,
        )

        val eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = postTrim,
        )
        assertTrue("Expected trim reclamation to pass, violations=${eval.violations}", eval.passed)
        assertTrue("Expected positive cache drop", eval.cacheResidencyDeltaBytes > 0L)
        assertTrue("Expected positive native+graphics PSS drop", eval.nativeAndGraphicsPssDeltaKb > 0)
    }

    @Test
    fun trimEvaluatorFailsWhenTrimIsBypassedAndAllocationsRemainRetained() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 10,
            dalvikPssKb = 72_000,
            nativePssKb = 140_000,
            graphicsPssKb = 95_000,
            totalPssKb = 307_000,
            gpuTextureBytes = 48L * 1024L * 1024L,
            gpuGeometryBytes = 12L * 1024L * 1024L,
            sharedPoolBytes = 16L * 1024L * 1024L,
            activeDrawnCount = 16,
        )
        // Bypassed trim: neither cache residency nor graphics/native PSS decreased.
        val postBypass = preTrim.copy(
            label = "post-bypassed-trim",
            cycleIndex = 11,
            nativePssKb = 141_000,
            graphicsPssKb = 96_000,
            totalPssKb = 309_000,
        )

        val eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "bypassed-trim",
            preTrimSample = preTrim,
            postTrimSample = postBypass,
        )
        assertFalse("Bypassed trim must fail evaluation", eval.passed)
        assertEquals(2, eval.violations.size)
    }

    @Test
    fun trimEvaluatorPassesOnSoftwareGlWhenCachesAndTotalPssDropDespiteTinyNativeJitter() {
        // Exact telemetry observed on SwiftShader API 34 ATD (CI run 50542798506):
        // graphicsPssKb == 0, 100% of gpuTextureBytes and sharedPoolBytes reclaimed,
        // totalPssKb dropped by 1,969 KB, while nativePssKb ticked up +32 KB from allocator noise.
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 11,
            dalvikPssKb = 12_712,
            nativePssKb = 36_133,
            graphicsPssKb = 0,
            totalPssKb = 422_917,
            gpuTextureBytes = 173_232L,
            gpuGeometryBytes = 1_308L,
            sharedPoolBytes = 38_592L,
        )
        val postTrim = PssMemorySample(
            label = "post-onLowMemory",
            cycleIndex = 14,
            dalvikPssKb = 10_748,
            nativePssKb = 36_165,
            graphicsPssKb = 0,
            totalPssKb = 420_948,
            gpuTextureBytes = 0L,
            gpuGeometryBytes = 1_308L,
            sharedPoolBytes = 0L,
        )

        val eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = postTrim,
        )
        assertTrue("Expected software-GL trim reclamation to pass, violations=${eval.violations}", eval.passed)
        assertEquals(173_232L + 38_592L, eval.cacheResidencyDeltaBytes)
        assertEquals(1_969, eval.totalPssDeltaKb)
    }

    @Test
    fun trimEvaluatorRejectsLegacyLargeNativeJitterOnSoftwareGlDuringOnLowMemory() {
        // Legacy +1,624 KiB native growth previously slipped through the 2,048 KiB escape hatch;
        // under the tightened 512 KiB bound it must fail.
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 11,
            dalvikPssKb = 14_200,
            nativePssKb = 37_098,
            graphicsPssKb = 0,
            totalPssKb = 433_257,
            gpuTextureBytes = 4L * 1024L * 1024L,
            gpuGeometryBytes = 128L * 1024L,
            sharedPoolBytes = 1L * 1024L * 1024L,
        )
        val postTrim = PssMemorySample(
            label = "post-onLowMemory",
            cycleIndex = 14,
            dalvikPssKb = 12_005,
            nativePssKb = 38_722,
            graphicsPssKb = 0,
            totalPssKb = 432_686,
            gpuTextureBytes = 0L,
            gpuGeometryBytes = 128L * 1024L,
            sharedPoolBytes = 0L,
        )

        val eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = postTrim,
        )
        assertFalse("Software-GL onLowMemory must reject +1,624 KiB native growth under 512 KiB bound", eval.passed)
        assertEquals(-1_624, eval.nativeAndGraphicsPssDeltaKb)
    }

    @Test
    fun trimEvaluatorFailsOnSoftwareGlWhenGpuOrSharedCacheFailsToReclaim() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 11,
            dalvikPssKb = 12_712,
            nativePssKb = 36_133,
            graphicsPssKb = 0,
            totalPssKb = 422_917,
            gpuTextureBytes = 173_232L,
            gpuGeometryBytes = 1_308L,
            sharedPoolBytes = 38_592L,
        )

        // GPU textures not reclaimed even though sharedPoolBytes and totalPssKb dropped.
        val gpuNotReclaimed = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-gpu-stuck",
                dalvikPssKb = 10_748,
                nativePssKb = 36_165,
                totalPssKb = 420_948,
                sharedPoolBytes = 0L,
            ),
        )
        assertFalse("Software-GL trim must fail when GPU textures do not reclaim", gpuNotReclaimed.passed)

        // Shared pool not reclaimed even though GPU textures and totalPssKb dropped.
        val sharedNotReclaimed = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-shared-stuck",
                dalvikPssKb = 10_748,
                nativePssKb = 36_165,
                totalPssKb = 420_948,
                gpuTextureBytes = 0L,
            ),
        )
        assertFalse("Software-GL trim must fail when shared pool does not reclaim", sharedNotReclaimed.passed)

        // Total PSS did not drop.
        val totalNotDropped = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-total-flat",
                nativePssKb = 36_165,
                totalPssKb = 422_917,
                gpuTextureBytes = 0L,
                sharedPoolBytes = 0L,
            ),
        )
        assertFalse("Software-GL trim must fail when total PSS does not drop", totalNotDropped.passed)

        // Native PSS grew beyond allocator jitter tolerance.
        val nativeSpike = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-native-spike",
                dalvikPssKb = 10_000,
                nativePssKb = 36_133 + MemorySoakEvaluator.SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB + 1,
                totalPssKb = 420_948,
                gpuTextureBytes = 0L,
                sharedPoolBytes = 0L,
            ),
        )
        assertFalse("Software-GL trim must fail when native PSS spikes beyond jitter tolerance", nativeSpike.passed)

        // Previously allowed +513 KiB native growth must fail under tightened 512 KiB bound.
        val legacyAllowedNativeGrowth = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-legacy-native-growth",
                dalvikPssKb = 9_000,
                nativePssKb = 36_133 + 513,
                totalPssKb = 420_948,
                gpuTextureBytes = 0L,
                sharedPoolBytes = 0L,
            ),
        )
        assertEquals(512, MemorySoakEvaluator.SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB)
        assertFalse(
            "Software-GL trim must reject +513 KiB native growth under tightened 512 KiB tolerance",
            legacyAllowedNativeGrowth.passed,
        )

        // GPU geometry growing during trim must fail explicit cache eviction verification.
        val geometryGrew = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(
                label = "post-geometry-grew",
                dalvikPssKb = 10_748,
                nativePssKb = 36_165,
                totalPssKb = 420_948,
                gpuTextureBytes = 0L,
                gpuGeometryBytes = preTrim.gpuGeometryBytes + 4_096L,
                sharedPoolBytes = 0L,
            ),
        )
        assertFalse("Software-GL trim must fail when GPU geometry cache grows", geometryGrew.passed)

        // Software-GL exemption must fail when no active cache was populated before trim.
        val noEvictableCache = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim.copy(
                gpuTextureBytes = 0L,
                gpuGeometryBytes = 0L,
                sharedPoolBytes = 0L,
            ),
            postTrimSample = preTrim.copy(
                label = "post-empty-cache",
                dalvikPssKb = 10_748,
                nativePssKb = 36_165,
                totalPssKb = 420_948,
                gpuTextureBytes = 0L,
                gpuGeometryBytes = 0L,
                sharedPoolBytes = 0L,
            ),
            requireCacheResidencyDrop = false,
            requireNativeOrGraphicsPssDrop = true,
            minCacheDropBytes = 0L,
        )
        assertFalse(
            "Software-GL trim must fail when there is no explicit cache eviction",
            noEvictableCache.passed,
        )

        // Bypassed trim on software GL.
        val bypassed = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "bypassed-onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = preTrim.copy(label = "post-bypass"),
        )
        assertFalse("Bypassed software-GL trim must fail", bypassed.passed)
        assertEquals(2, bypassed.violations.size)
    }

    @Test
    fun plateauEvaluatorEnforcesMaxNativeAndGraphicsPssCeiling() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        // Flat total PSS stays below maxTotalPssKb, but native+graphics PSS exceeds maxNativeAndGraphicsPssKb.
        val overNativeGraphicsKb = (ceiling.maxNativeAndGraphicsPssKb + 8_192L).toInt()
        val totalPssKb = overNativeGraphicsKb + 16_384
        assertTrue(
            "Test fixture totalPssKb ($totalPssKb) should remain below maxTotalPssKb (${ceiling.maxTotalPssKb})",
            totalPssKb.toLong() <= ceiling.maxTotalPssKb,
        )
        val samples = List(8) { idx ->
            PssMemorySample(
                label = "Soak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 16_384,
                nativePssKb = overNativeGraphicsKb - 32_768,
                graphicsPssKb = 32_768,
                totalPssKb = totalPssKb,
                gpuTextureBytes = 24L * 1024L * 1024L,
                gpuGeometryBytes = 4L * 1024L * 1024L,
                sharedPoolBytes = 8L * 1024L * 1024L,
                activeDrawnCount = 16,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertFalse("Plateau must fail when native+graphics PSS exceeds ceiling", eval.passed)
        assertTrue(
            "Expected native+graphics ceiling violation, got ${eval.violations}",
            eval.violations.any { "native+graphics PSS" in it },
        )
    }

    @Test
    fun plateauEvaluatorFailsOnSingleRegionTextureLeakEvenWhenTotalPssIsFlat() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        // Simulated 100% leak of one scaled region's 4 MiB textures per teleport cycle.
        // Even if allocator pooling masks totalPssKb, tracked gpuTextureBytes plateau checks must fail.
        val regionTextureBytes = 4L * 1024L * 1024L
        val samples = List(12) { idx ->
            PssMemorySample(
                label = "Soak Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000,
                graphicsPssKb = 0,
                totalPssKb = 260_000,
                gpuTextureBytes = (idx + 1).toLong() * regionTextureBytes,
                gpuGeometryBytes = 256L * 1024L,
                sharedPoolBytes = 2L * 1024L * 1024L,
                activeDrawnCount = 20,
            )
        }

        val eval = MemorySoakEvaluator.evaluatePlateau(samples, ceiling)
        assertFalse("Single-region 4 MiB texture leak must fail plateau evaluation", eval.passed)
        assertTrue(
            "Expected gpuTextureBytes plateau violation, got ${eval.violations}",
            eval.violations.any { "gpuTextureBytes" in it },
        )
        assertTrue(
            "Expected gpuTextureSlopeBytesPerCycle (${eval.gpuTextureSlopeBytesPerCycle}) > limit",
            eval.gpuTextureSlopeBytesPerCycle > ceiling.maxPostWarmupCacheSlopeBytesPerCycle,
        )
    }

    @Test
    fun plateauEvaluatorFailsOnGeometryOrSharedPoolCacheLeak() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile(), warmupCycles = 2)
        val geometryLeakSamples = List(12) { idx ->
            PssMemorySample(
                label = "Geom Leak %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000,
                graphicsPssKb = 0,
                totalPssKb = 260_000,
                gpuTextureBytes = 4L * 1024L * 1024L,
                gpuGeometryBytes = (idx + 1).toLong() * 1024L * 1024L,
                sharedPoolBytes = 2L * 1024L * 1024L,
            )
        }
        val geomEval = MemorySoakEvaluator.evaluatePlateau(geometryLeakSamples, ceiling)
        assertFalse("Geometry cache leak must fail plateau evaluation", geomEval.passed)
        assertTrue(
            "Expected gpuGeometryBytes violation, got ${geomEval.violations}",
            geomEval.violations.any { "gpuGeometryBytes" in it },
        )

        val sharedLeakSamples = List(12) { idx ->
            PssMemorySample(
                label = "Shared Leak %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 60_000,
                nativePssKb = 100_000,
                graphicsPssKb = 0,
                totalPssKb = 260_000,
                gpuTextureBytes = 4L * 1024L * 1024L,
                gpuGeometryBytes = 256L * 1024L,
                sharedPoolBytes = (idx + 1).toLong() * 1024L * 1024L,
            )
        }
        val sharedEval = MemorySoakEvaluator.evaluatePlateau(sharedLeakSamples, ceiling)
        assertFalse("Shared pool cache leak must fail plateau evaluation", sharedEval.passed)
        assertTrue(
            "Expected sharedPoolBytes violation, got ${sharedEval.violations}",
            sharedEval.violations.any { "sharedPoolBytes" in it },
        )
    }

    @Test
    fun softwareGlTrimEvaluatorEnforcesProportionalCacheDropOnBackgroundAndLowMemory() {
        val preTrim = PssMemorySample(
            label = "pre-trim",
            cycleIndex = 11,
            dalvikPssKb = 14_000,
            nativePssKb = 40_000,
            graphicsPssKb = 0,
            totalPssKb = 420_000,
            gpuTextureBytes = 4L * 1024L * 1024L,
            gpuGeometryBytes = 0L,
            sharedPoolBytes = 2L * 1024L * 1024L,
        )
        // Total pre-trim cache = 6 MiB.

        // Under-50% eviction (2.5 MiB dropped = ~41.7%) must fail TRIM_MEMORY_BACKGROUND on software GL.
        val postUnderHalfBackground = preTrim.copy(
            label = "post-bg-under-50pct",
            dalvikPssKb = 12_000,
            nativePssKb = 40_128,
            totalPssKb = 418_500,
            gpuTextureBytes = 2L * 1024L * 1024L,
            sharedPoolBytes = 1_536L * 1024L,
        )
        val underHalfEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postUnderHalfBackground,
        )
        assertFalse(
            "Software-GL TRIM_MEMORY_BACKGROUND must fail when cache eviction is under 50%",
            underHalfEval.passed,
        )
        assertEquals(2, underHalfEval.violations.size)

        // Exactly 50% eviction (3 MiB dropped) with +512 KiB native jitter and net totalPss drop passes TRIM_MEMORY_BACKGROUND.
        val postHalfBackground = preTrim.copy(
            label = "post-bg-50pct",
            dalvikPssKb = 12_000,
            nativePssKb = 40_512,
            totalPssKb = 418_500,
            gpuTextureBytes = 2L * 1024L * 1024L,
            sharedPoolBytes = 1L * 1024L * 1024L,
        )
        val halfEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postHalfBackground,
        )
        assertTrue(
            "Software-GL TRIM_MEMORY_BACKGROUND should pass with 50% cache drop, <=512 KiB native jitter, and net totalPss drop: ${halfEval.violations}",
            halfEval.passed,
        )

        // 66.7% eviction (4 MiB dropped) fails onLowMemory because onLowMemory requires >= 75%.
        val postUnder75LowMemory = preTrim.copy(
            label = "post-lowmem-under-75pct",
            dalvikPssKb = 12_000,
            nativePssKb = 40_128,
            totalPssKb = 418_000,
            gpuTextureBytes = 1L * 1024L * 1024L,
            sharedPoolBytes = 1L * 1024L * 1024L,
        )
        val under75Eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = postUnder75LowMemory,
        )
        assertFalse(
            "Software-GL onLowMemory must fail when cache eviction is under 75%",
            under75Eval.passed,
        )

        // 75% eviction (4.5 MiB dropped) passes onLowMemory when native jitter <= 512 KiB and totalPss drops.
        val post75LowMemory = preTrim.copy(
            label = "post-lowmem-75pct",
            dalvikPssKb = 12_000,
            nativePssKb = 40_512,
            totalPssKb = 418_000,
            gpuTextureBytes = 1L * 1024L * 1024L,
            sharedPoolBytes = 512L * 1024L,
        )
        val pass75Eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "onLowMemory",
            preTrimSample = preTrim,
            postTrimSample = post75LowMemory,
        )
        assertTrue(
            "Software-GL onLowMemory should pass with 75% cache drop, <=512 KiB native jitter, and net totalPss drop: ${pass75Eval.violations}",
            pass75Eval.passed,
        )
    }

    @Test
    fun reportToJsonEmitsStructuredFieldsForCiArchiving() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile())
        val sample = PssMemorySample(
            label = "Soak Region 01",
            cycleIndex = 1,
            dalvikPssKb = 50_000,
            nativePssKb = 80_000,
            graphicsPssKb = 40_000,
            totalPssKb = 170_000,
            gpuTextureBytes = 10_000_000L,
            gpuGeometryBytes = 2_000_000L,
            sharedPoolBytes = 3_000_000L,
            activeDrawnCount = 12,
            timestampMs = 1_700_000_000_000L,
        )
        val plateau = MemorySoakEvaluator.evaluatePlateau(List(6) { sample.copy(cycleIndex = it) }, ceiling)
        val trim = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = sample,
            postTrimSample = sample.copy(
                label = "post-trim",
                nativePssKb = 70_000,
                graphicsPssKb = 32_000,
                totalPssKb = 152_000,
                gpuTextureBytes = 4_000_000L,
            ),
        )
        val report = MemorySoakReport(
            suiteName = "MultiTeleportPssSoakInstrumentationTest",
            backend = "filament",
            regionCount = 10,
            budgetCeiling = ceiling,
            teleportSamples = listOf(sample),
            plateauEvaluation = plateau,
            trimEvaluations = listOf(trim),
            activeGraphicsApi = "VULKAN",
            executionProfile = "physical_device",
            usedSoftwareGlFallback = false,
        )
        val json = report.toJson()
        assertTrue(json.contains("\"suiteName\": \"MultiTeleportPssSoakInstrumentationTest\""))
        assertTrue(json.contains("\"backend\": \"filament\""))
        assertTrue(json.contains("\"activeGraphicsApi\": \"VULKAN\""))
        assertTrue(json.contains("\"executionProfile\": \"physical_device\""))
        assertTrue(json.contains("\"usedSoftwareGlFallback\": false"))
        assertTrue(json.contains("\"graphicsPssEvaluationMode\": \"real_graphics_pss\""))
        assertTrue(json.contains("\"dalvikPssKb\":50000"))
        assertTrue(json.contains("\"nativePssKb\":80000"))
        assertTrue(json.contains("\"graphicsPssKb\":40000"))
        assertTrue(json.contains("\"totalPssKb\":170000"))
        assertTrue(json.contains("\"stageName\": \"TRIM_MEMORY_BACKGROUND\""))
    }

    @Test
    fun trimEvaluationDistinguishesRealGraphicsPssFromSoftwareGlFallback() {
        val realPre = PssMemorySample(
            label = "pre-real",
            cycleIndex = 10,
            dalvikPssKb = 50_000,
            nativePssKb = 90_000,
            graphicsPssKb = 60_000,
            totalPssKb = 200_000,
            gpuTextureBytes = 24L * 1024L * 1024L,
            sharedPoolBytes = 8L * 1024L * 1024L,
        )
        val realPost = realPre.copy(
            label = "post-real",
            nativePssKb = 80_000,
            graphicsPssKb = 40_000,
            totalPssKb = 170_000,
            gpuTextureBytes = 4L * 1024L * 1024L,
            sharedPoolBytes = 0L,
        )
        val realEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = realPre,
            postTrimSample = realPost,
        )
        assertTrue(realEval.passed)
        assertFalse(realEval.usedSoftwareGlFallback)
        assertEquals("real_graphics_pss", realEval.graphicsPssEvaluationMode)

        val swPre = realPre.copy(
            label = "pre-sw",
            graphicsPssKb = 0,
            totalPssKb = 140_000,
        )
        val swPost = swPre.copy(
            label = "post-sw",
            dalvikPssKb = 48_000,
            nativePssKb = 90_128,
            graphicsPssKb = 0,
            totalPssKb = 138_128,
            gpuTextureBytes = 0L,
            sharedPoolBytes = 0L,
        )
        val swEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = swPre,
            postTrimSample = swPost,
        )
        assertTrue(swEval.passed)
        assertTrue(swEval.usedSoftwareGlFallback)
        assertEquals("software_gl_fallback", swEval.graphicsPssEvaluationMode)

        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile())
        val plateau = MemorySoakEvaluator.evaluatePlateau(List(6) { swPre.copy(cycleIndex = it) }, ceiling)
        val swReport = MemorySoakReport(
            suiteName = "MultiTeleportPssSoakInstrumentationTest",
            backend = "filament",
            regionCount = 10,
            budgetCeiling = ceiling,
            teleportSamples = listOf(swPre),
            plateauEvaluation = plateau,
            trimEvaluations = listOf(swEval),
            activeGraphicsApi = "OPENGL_ES",
            executionProfile = "software_emulator",
            usedSoftwareGlFallback = swEval.usedSoftwareGlFallback,
        )
        val json = swReport.toJson()
        assertTrue(json.contains("\"activeGraphicsApi\": \"OPENGL_ES\""))
        assertTrue(json.contains("\"executionProfile\": \"software_emulator\""))
        assertTrue(json.contains("\"usedSoftwareGlFallback\": true"))
        assertTrue(json.contains("\"graphicsPssEvaluationMode\": \"software_gl_fallback\""))
    }

    @Test
    fun strictPhysicalHardwareModeFailsWhenSoftwareGlFallbackTriggersAndPassesWithRealGraphicsPss() {
        val swPre = PssMemorySample(
            label = "pre-sw-strict",
            cycleIndex = 10,
            dalvikPssKb = 50_000,
            nativePssKb = 90_000,
            graphicsPssKb = 0,
            totalPssKb = 140_000,
            gpuTextureBytes = 24L * 1024L * 1024L,
            sharedPoolBytes = 8L * 1024L * 1024L,
        )
        val swPost = swPre.copy(
            label = "post-sw-strict",
            dalvikPssKb = 48_000,
            nativePssKb = 90_128,
            graphicsPssKb = 0,
            totalPssKb = 138_128,
            gpuTextureBytes = 0L,
            sharedPoolBytes = 0L,
        )
        val strictSwEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = swPre,
            postTrimSample = swPost,
            allowSoftwareGlFallback = false,
        )
        assertFalse(
            "Strict hardware mode must fail when graphicsPssKb == 0 triggers software GL fallback",
            strictSwEval.passed,
        )
        assertTrue(strictSwEval.usedSoftwareGlFallback)
        assertTrue(
            strictSwEval.violations.any { it.contains("software GL fallback disallowed", ignoreCase = true) },
        )

        val realPre = swPre.copy(
            label = "pre-hw-strict",
            graphicsPssKb = 60_000,
            totalPssKb = 200_000,
        )
        val realPost = realPre.copy(
            label = "post-hw-strict",
            nativePssKb = 82_000,
            graphicsPssKb = 42_000,
            totalPssKb = 174_000,
            gpuTextureBytes = 2L * 1024L * 1024L,
            sharedPoolBytes = 0L,
        )
        val strictRealEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = realPre,
            postTrimSample = realPost,
            allowSoftwareGlFallback = false,
        )
        assertTrue(
            "Strict hardware mode must pass when real graphicsPssKb > 0 drops: ${strictRealEval.violations}",
            strictRealEval.passed,
        )
        assertFalse(strictRealEval.usedSoftwareGlFallback)
        assertEquals("real_graphics_pss", strictRealEval.graphicsPssEvaluationMode)
    }

    @Test
    fun strictPhysicalHardwareModeFailsZeroGraphicsPssEvenWhenNativePssDrops() {
        val preTrim = PssMemorySample(
            label = "pre-zero-gfx",
            cycleIndex = 10,
            dalvikPssKb = 50_000,
            nativePssKb = 95_000,
            graphicsPssKb = 0,
            totalPssKb = 145_000,
            gpuTextureBytes = 24L * 1024L * 1024L,
            sharedPoolBytes = 8L * 1024L * 1024L,
        )
        val postTrim = preTrim.copy(
            label = "post-zero-gfx",
            nativePssKb = 80_000,
            graphicsPssKb = 0,
            totalPssKb = 130_000,
            gpuTextureBytes = 0L,
            sharedPoolBytes = 0L,
        )

        val eval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_BACKGROUND",
            preTrimSample = preTrim,
            postTrimSample = postTrim,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = true,
            allowSoftwareGlFallback = false,
        )
        assertFalse(
            "Physical hardware mode must fail when graphicsPssKb stays zero even if nativePssKb drops",
            eval.passed,
        )
        assertTrue(
            "Expected software GL fallback disallowed violation, got ${eval.violations}",
            eval.violations.any { it.contains("software GL fallback disallowed", ignoreCase = true) },
        )
    }

    @Test
    fun reportToJsonSerializesSoakClassificationAndViewportDimensions() {
        val ceiling = MemorySoakBudgetCeiling.fromProfile(standardProfile())
        val sample = PssMemorySample(
            label = "Soak Region 01",
            cycleIndex = 1,
            dalvikPssKb = 50_000,
            nativePssKb = 80_000,
            graphicsPssKb = 40_000,
            totalPssKb = 170_000,
            gpuTextureBytes = 10_000_000L,
            gpuGeometryBytes = 2_000_000L,
            sharedPoolBytes = 3_000_000L,
        )
        val plateau = MemorySoakEvaluator.evaluatePlateau(List(6) { sample.copy(cycleIndex = it) }, ceiling)
        val hwReport = MemorySoakReport(
            suiteName = "MultiTeleportPssSoakInstrumentationTest",
            backend = "filament-vulkan",
            regionCount = 10,
            budgetCeiling = ceiling,
            teleportSamples = listOf(sample),
            plateauEvaluation = plateau,
            trimEvaluations = emptyList(),
            activeGraphicsApi = "VULKAN",
            executionProfile = ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE,
            usedSoftwareGlFallback = false,
            viewportWidthPx = 1080,
            viewportHeightPx = 2400,
        )
        assertEquals(MemorySoakReport.SOAK_CLASSIFICATION_HARDWARE, hwReport.soakClassification)
        val hwJson = hwReport.toJson()
        assertTrue(hwJson.contains("\"soakClassification\": \"hardware_soak\""))
        assertTrue(hwJson.contains("\"viewportWidthPx\": 1080"))
        assertTrue(hwJson.contains("\"viewportHeightPx\": 2400"))

        val emuReport = hwReport.copy(
            backend = "filament",
            activeGraphicsApi = "OPENGL_ES",
            executionProfile = ThermalSoakExecutionConfig.EXECUTION_PROFILE_SOFTWARE_EMULATOR,
            soakClassification = MemorySoakReport.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL,
            usedSoftwareGlFallback = true,
            viewportWidthPx = 512,
            viewportHeightPx = 512,
        )
        val emuJson = emuReport.toJson()
        assertTrue(emuJson.contains("\"soakClassification\": \"emulator_functional\""))
        assertTrue(emuJson.contains("\"viewportWidthPx\": 512"))
        assertTrue(emuJson.contains("\"viewportHeightPx\": 512"))
    }

    @Test
    fun ceilingFromProfileAppliesTighterHardwareCeilingsThanSoftwareEmulatorAcrossAllTiers() {
        val profiles = listOf(
            "CONSTRAINED" to constrainedProfile(),
            "STANDARD" to standardProfile(),
            "HIGH_END" to highEndProfile(),
        )

        for ((label, profile) in profiles) {
            val emulatorCeiling = MemorySoakBudgetCeiling.fromProfile(profile, isSoftwareEmulator = true)
            val physicalCeiling = MemorySoakBudgetCeiling.fromProfile(profile, isSoftwareEmulator = false)

            assertTrue(
                "$label physical maxTotalPssKb (${physicalCeiling.maxTotalPssKb}) must be lower than " +
                    "emulator (${emulatorCeiling.maxTotalPssKb})",
                physicalCeiling.maxTotalPssKb < emulatorCeiling.maxTotalPssKb,
            )
            assertTrue(
                "$label physical maxNativeAndGraphicsPssKb (${physicalCeiling.maxNativeAndGraphicsPssKb}) must be lower than " +
                    "emulator (${emulatorCeiling.maxNativeAndGraphicsPssKb})",
                physicalCeiling.maxNativeAndGraphicsPssKb < emulatorCeiling.maxNativeAndGraphicsPssKb,
            )
            assertTrue(
                "$label physical maxTotalPssKb (${physicalCeiling.maxTotalPssKb}) must exceed " +
                    "maxNativeAndGraphicsPssKb (${physicalCeiling.maxNativeAndGraphicsPssKb})",
                physicalCeiling.maxTotalPssKb > physicalCeiling.maxNativeAndGraphicsPssKb,
            )
        }

        val physicalConstrained = MemorySoakBudgetCeiling.fromProfile(constrainedProfile(), isSoftwareEmulator = false)
        val physicalStandard = MemorySoakBudgetCeiling.fromProfile(standardProfile(), isSoftwareEmulator = false)
        val physicalHighEnd = MemorySoakBudgetCeiling.fromProfile(highEndProfile(), isSoftwareEmulator = false)
        val emulatorConstrained = MemorySoakBudgetCeiling.fromProfile(constrainedProfile(), isSoftwareEmulator = true)

        assertTrue(
            "Physical CONSTRAINED total ceiling (${physicalConstrained.maxTotalPssKb}KB) must stay below 512 MiB SwiftShader floor",
            physicalConstrained.maxTotalPssKb < MemorySoakBudgetCeiling.MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB,
        )
        assertTrue(
            "Physical STANDARD total ceiling (${physicalStandard.maxTotalPssKb}KB) must stay below 512 MiB SwiftShader floor",
            physicalStandard.maxTotalPssKb < MemorySoakBudgetCeiling.MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB,
        )
        assertTrue(
            "Emulator CONSTRAINED total ceiling (${emulatorConstrained.maxTotalPssKb}KB) must preserve 512 MiB SwiftShader floor",
            emulatorConstrained.maxTotalPssKb >= MemorySoakBudgetCeiling.MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB,
        )
        assertTrue(
            "Physical ceilings must scale monotonically across CONSTRAINED < STANDARD < HIGH_END",
            physicalConstrained.maxTotalPssKb < physicalStandard.maxTotalPssKb &&
                physicalStandard.maxTotalPssKb < physicalHighEnd.maxTotalPssKb,
        )
    }

    @Test
    fun plateauEvaluatorFailsPhysicalCeilingBreachThatWouldPassEmulatorCeiling() {
        val constrained = constrainedProfile()
        val physicalCeiling = MemorySoakBudgetCeiling.fromProfile(constrained, warmupCycles = 2, isSoftwareEmulator = false)
        val emulatorCeiling = MemorySoakBudgetCeiling.fromProfile(constrained, warmupCycles = 2, isSoftwareEmulator = true)

        // 460 MiB sits inside the 512 MiB SwiftShader emulator floor but well above the physical constrained ceiling.
        val sampleTotalPssKb = 460 * 1024
        assertTrue(sampleTotalPssKb.toLong() > physicalCeiling.maxTotalPssKb)
        assertTrue(sampleTotalPssKb.toLong() < emulatorCeiling.maxTotalPssKb)

        val samples = List(8) { idx ->
            PssMemorySample(
                label = "Physical Breach Region %02d".format(idx),
                cycleIndex = idx,
                dalvikPssKb = 80_000,
                nativePssKb = 100_000,
                graphicsPssKb = 40_000,
                totalPssKb = sampleTotalPssKb,
            )
        }

        val physicalEval = MemorySoakEvaluator.evaluatePlateau(samples, physicalCeiling)
        assertFalse("460 MiB peak total PSS must fail physical CONSTRAINED ceiling evaluation", physicalEval.passed)
        assertTrue(
            "Expected totalPss ceiling violation, got ${physicalEval.violations}",
            physicalEval.violations.any { it.contains("Peak totalPss", ignoreCase = true) },
        )

        val emulatorEval = MemorySoakEvaluator.evaluatePlateau(samples, emulatorCeiling)
        assertTrue("460 MiB peak total PSS remains calibrated to pass emulator ceiling: ${emulatorEval.violations}", emulatorEval.passed)
    }

    @Test
    fun uiHiddenDefaultDropFractionMatchesTrimTierAndDeviceTierContract() {
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN"),
            0.0001,
        )
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", MemoryTrimTier.NORMAL),
            0.0001,
        )
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_AGGRESSIVE_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", MemoryTrimTier.AGGRESSIVE),
            0.0001,
        )
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_AGGRESSIVE_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", DeviceTier.CONSTRAINED),
            0.0001,
        )
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", DeviceTier.STANDARD),
            0.0001,
        )
        assertEquals(
            MemorySoakEvaluator.DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION,
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", DeviceTier.HIGH_END),
            0.0001,
        )
        assertTrue(MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN") > 0.0)
        assertTrue(
            MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", DeviceTier.CONSTRAINED) >
                MemorySoakEvaluator.defaultMinCacheDropFraction("TRIM_MEMORY_UI_HIDDEN", DeviceTier.STANDARD),
        )
    }

    @Test
    fun uiHiddenTrimEvaluatorRejectsOneByteCacheDropAndReportsRequiredFraction() {
        val preTrim = PssMemorySample(
            label = "pre-ui-hidden",
            cycleIndex = 11,
            dalvikPssKb = 60_000,
            nativePssKb = 110_000,
            graphicsPssKb = 80_000,
            totalPssKb = 250_000,
            gpuTextureBytes = 32L * 1024L * 1024L,
            gpuGeometryBytes = 4L * 1024L * 1024L,
            sharedPoolBytes = 4L * 1024L * 1024L,
        )
        // Drop only 1 byte from tracked cache while PSS drops; must still fail fractional contract.
        val postOneByteDrop = preTrim.copy(
            label = "post-ui-hidden-1b",
            cycleIndex = 12,
            nativePssKb = 100_000,
            graphicsPssKb = 70_000,
            totalPssKb = 230_000,
            gpuTextureBytes = preTrim.gpuTextureBytes - 1L,
        )

        val defaultEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_UI_HIDDEN",
            preTrimSample = preTrim,
            postTrimSample = postOneByteDrop,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = false,
        )
        assertFalse("TRIM_MEMORY_UI_HIDDEN must reject a 1-byte cache drop", defaultEval.passed)
        assertTrue(
            "Expected violation message to report required 25% fractional threshold, got ${defaultEval.violations}",
            defaultEval.violations.any { "25%" in it && "required>=" in it },
        )

        val aggressiveEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_UI_HIDDEN",
            preTrimSample = preTrim,
            postTrimSample = postOneByteDrop,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = false,
            minCacheDropFraction = MemorySoakEvaluator.defaultMinCacheDropFraction(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse("CONSTRAINED TRIM_MEMORY_UI_HIDDEN must reject a 1-byte cache drop", aggressiveEval.passed)
        assertTrue(
            "Expected violation message to report required 50% fractional threshold, got ${aggressiveEval.violations}",
            aggressiveEval.violations.any { "50%" in it && "required>=" in it },
        )
    }

    @Test
    fun stage1UiHiddenEnforcesPssDropOnPhysicalHardwareAndAggressiveEmulator() {
        assertTrue(
            "Physical hardware must enforce Stage 1 PSS drop under NORMAL trim tier",
            MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = false,
                trimTier = MemoryTrimTier.NORMAL,
            ),
        )
        assertTrue(
            "Physical hardware must enforce Stage 1 PSS drop under AGGRESSIVE trim tier",
            MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = false,
                trimTier = MemoryTrimTier.AGGRESSIVE,
            ),
        )
        assertTrue(
            "Software emulator must enforce Stage 1 PSS drop when escalated to AGGRESSIVE",
            MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = true,
                trimTier = MemoryTrimTier.AGGRESSIVE,
            ),
        )
        assertFalse(
            "Software emulator NORMAL Stage 1 defers strict PSS drop until TRIM_MEMORY_BACKGROUND",
            MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = true,
                trimTier = MemoryTrimTier.NORMAL,
            ),
        )

        val hwPreTrim = PssMemorySample(
            label = "pre-hw-ui-hidden",
            cycleIndex = 11,
            dalvikPssKb = 60_000,
            nativePssKb = 120_000,
            graphicsPssKb = 80_000,
            totalPssKb = 260_000,
            gpuTextureBytes = 32L * 1024L * 1024L,
            gpuGeometryBytes = 4L * 1024L * 1024L,
            sharedPoolBytes = 4L * 1024L * 1024L,
        )
        // Tracked cache drops by 35% (14 MiB / 40 MiB), but native & graphics PSS stay flat -> must fail on physical hardware.
        val hwPostFlatPss = hwPreTrim.copy(
            label = "post-hw-ui-hidden-flat-pss",
            cycleIndex = 12,
            gpuTextureBytes = 20L * 1024L * 1024L,
            sharedPoolBytes = 2L * 1024L * 1024L,
        )
        val hwFlatPssEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_UI_HIDDEN",
            preTrimSample = hwPreTrim,
            postTrimSample = hwPostFlatPss,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = false,
                trimTier = MemoryTrimTier.NORMAL,
            ),
            minCacheDropFraction = MemorySoakEvaluator.defaultMinCacheDropFraction(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                trimTier = MemoryTrimTier.NORMAL,
            ),
            allowSoftwareGlFallback = false,
        )
        assertFalse("Physical Stage 1 must fail when native/graphics PSS stays flat", hwFlatPssEval.passed)
        assertTrue(
            "Expected graphics/native PSS violation, got ${hwFlatPssEval.violations}",
            hwFlatPssEval.violations.any { it.contains("graphics/native PSS did not decrease", ignoreCase = true) },
        )

        // With real graphics+native PSS reduction and >= 25% cache drop, physical Stage 1 passes.
        val hwPostReclaimed = hwPostFlatPss.copy(
            label = "post-hw-ui-hidden-reclaimed",
            nativePssKb = 112_000,
            graphicsPssKb = 68_000,
            totalPssKb = 240_000,
        )
        val hwPassEval = MemorySoakEvaluator.evaluateTrimReclamation(
            stageName = "TRIM_MEMORY_UI_HIDDEN",
            preTrimSample = hwPreTrim,
            postTrimSample = hwPostReclaimed,
            requireCacheResidencyDrop = true,
            requireNativeOrGraphicsPssDrop = MemorySoakEvaluator.requireNativeOrGraphicsPssDropForStage(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                isSoftwareEmulator = false,
                trimTier = MemoryTrimTier.NORMAL,
            ),
            minCacheDropFraction = MemorySoakEvaluator.defaultMinCacheDropFraction(
                stageName = "TRIM_MEMORY_UI_HIDDEN",
                trimTier = MemoryTrimTier.NORMAL,
            ),
            allowSoftwareGlFallback = false,
        )
        assertTrue("Physical Stage 1 must pass when cache and graphics/native PSS drop: ${hwPassEval.violations}", hwPassEval.passed)
    }
}
