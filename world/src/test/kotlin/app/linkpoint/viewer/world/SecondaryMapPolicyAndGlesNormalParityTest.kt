package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.shouldInvalidateGlesSecondaryMapCache
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedSecondaryMaterialMapPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.sqrt

class SecondaryMapPolicyAndGlesNormalParityTest {
    private val dummyHttp = object : Http {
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

    private fun makeNormalTextureData(
        width: Int,
        height: Int,
        hasAlpha: Boolean,
        targetMaxDimension: Int = maxOf(width, height),
    ): TextureData {
        val rgba = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            rgba[i * 4] = 128.toByte()
            rgba[i * 4 + 1] = 128.toByte()
            rgba[i * 4 + 2] = 255.toByte()
            rgba[i * 4 + 3] = if (hasAlpha) 180.toByte() else 255.toByte()
        }
        val levels = TextureOps.buildNormalMipChain(rgba, width, height, hasAlpha)
        return TextureData(
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            levels = levels,
            targetMaxDimension = targetMaxDimension,
            pixelFormat = if (hasAlpha) TexturePixelFormat.RGBA8 else TexturePixelFormat.RG8,
            usage = TextureUsage.TANGENT_NORMAL,
            isTopDown = true,
        )
    }

    @Test
    fun `AdaptiveFrameGovernor sheds secondary material maps in CONSERVE and restores on recovery`() {
        val gov = AdaptiveFrameGovernor(
            stepDownThresholdFrames = 2,
            stepUpThresholdFrames = 3,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertTrue(gov.currentSnapshot.allowSecondaryMaterialMaps)
        assertEquals(1, gov.currentSnapshot.secondaryMapDimensionDivisor)

        // Thermal throttling immediately forces CONSERVE and sheds secondary maps
        val throttled = gov.recordFrameTimeNanos(
            frameDurationNanos = 12_000_000L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(BudgetTier.CONSERVE, throttled.tier)
        assertFalse(throttled.allowSecondaryMaterialMaps)

        // Battery Saver also forces CONSERVE and sheds secondary maps
        gov.reset()
        val batterySaver = gov.recordFrameTimeNanos(
            frameDurationNanos = 12_000_000L,
            targetFps = 30f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, batterySaver.tier)
        assertFalse(batterySaver.allowSecondaryMaterialMaps)

        // Recovery to BALANCED and FULL restores secondary maps
        var steps = 0
        while (gov.currentSnapshot.tier == BudgetTier.CONSERVE && steps < 20) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
            steps++
        }
        assertEquals(BudgetTier.BALANCED, gov.currentSnapshot.tier)
        assertTrue(gov.currentSnapshot.allowSecondaryMaterialMaps)

        steps = 0
        while (gov.currentSnapshot.tier == BudgetTier.BALANCED && steps < 20) {
            val _ = gov.recordFrameTimeNanos(
                frameDurationNanos = 6_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
            )
            steps++
        }
        assertEquals(BudgetTier.FULL, gov.currentSnapshot.tier)
        assertTrue(gov.currentSnapshot.allowSecondaryMaterialMaps)
    }

    @Test
    fun `SharedSecondaryMaterialMapPolicy caps CONSTRAINED and sheds CONSERVE while preserving STANDARD and HIGH_END`() {
        val standardGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD)
        val fullBudget = standardGov.currentSnapshot

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val res = SharedSecondaryMaterialMapPolicy.resolve(
                tierPolicy = RenderTierPolicy.forTier(tier),
                budget = fullBudget,
                baseTargetDimension = 1024,
                distanceMeters = 96f,
                currentlyBound = false,
            )
            assertTrue(res.allowSecondaryMaps)
            assertEquals(1024, res.targetMaxDimension)
        }

        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedGov = AdaptiveFrameGovernor(deviceTier = DeviceTier.CONSTRAINED)
        val balancedBudget = constrainedGov.currentSnapshot

        // Close object on CONSTRAINED gets capped resolution (512 / 2 = 256; 1024 / 2 capped at 256)
        val nearHigh = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            baseTargetDimension = 1024,
            distanceMeters = 10f,
            currentlyBound = false,
        )
        assertTrue(nearHigh.allowSecondaryMaps)
        assertEquals(256, nearHigh.targetMaxDimension)

        val nearMid = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            baseTargetDimension = 256,
            distanceMeters = 10f,
            currentlyBound = false,
        )
        assertTrue(nearMid.allowSecondaryMaps)
        assertEquals(128, nearMid.targetMaxDimension)

        // Distant object on CONSTRAINED sheds secondary maps, with hysteresis band [24m, 28m]
        val beyondCutoffFresh = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            baseTargetDimension = 512,
            distanceMeters = 26f,
            currentlyBound = false,
        )
        assertFalse(beyondCutoffFresh.allowSecondaryMaps)
        assertEquals(0, beyondCutoffFresh.targetMaxDimension)

        val insideHysteresisBound = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            baseTargetDimension = 512,
            distanceMeters = 26f,
            currentlyBound = true,
        )
        assertTrue(insideHysteresisBound.allowSecondaryMaps)
        assertEquals(256, insideHysteresisBound.targetMaxDimension)

        val beyondHysteresisBound = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = constrainedPolicy,
            budget = balancedBudget,
            baseTargetDimension = 512,
            distanceMeters = 29f,
            currentlyBound = true,
        )
        assertFalse(beyondHysteresisBound.allowSecondaryMaps)

        // CONSERVE sheds secondary maps regardless of tier or close distance
        val conserveBudget = standardGov.recordFrameTimeNanos(
            frameDurationNanos = 16_000_000L,
            targetFps = 60f,
            batterySaverEnabled = true,
        )
        assertEquals(BudgetTier.CONSERVE, conserveBudget.tier)
        val conserveRes = SharedSecondaryMaterialMapPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.HIGH_END),
            budget = conserveBudget,
            baseTargetDimension = 1024,
            distanceMeters = 2f,
            currentlyBound = true,
        )
        assertFalse(conserveRes.allowSecondaryMaps)
        assertEquals(0, conserveRes.targetMaxDimension)
    }

    @Test
    fun `GlesTextureCache accepts RG8 on ES 3_0 only and plans direct normal mip-chain uploads`() {
        val profile = TextureCompressionProfile.UNCOMPRESSED
        assertTrue(GlesTextureCache.supportsFormat(profile, TexturePixelFormat.RG8, isEs3 = true))
        assertFalse(GlesTextureCache.supportsFormat(profile, TexturePixelFormat.RG8, isEs3 = false))
        assertTrue(GlesTextureCache.supportsFormat(profile, TexturePixelFormat.RGBA8, isEs3 = false))

        val rg8Data = makeNormalTextureData(width = 64, height = 64, hasAlpha = false)
        val es3Plan = GlesTextureCache.planNormalMipChainUpload(rg8Data, maxTextureSize = 2048, isEs3 = true)
        assertNotNull(es3Plan)
        assertTrue(es3Plan!!.isRg8)
        assertEquals(2, es3Plan.bytesPerPixel)
        assertEquals(0, es3Plan.startLevel)
        assertEquals(7, es3Plan.levelsToUpload)
        assertEquals(64, es3Plan.uploadWidth)
        assertEquals(64, es3Plan.uploadHeight)
        assertTrue(es3Plan.useMipmapFilter)
        assertNull(es3Plan.maxLevelToSet)

        // ES 2.0 must never upload RG8
        assertNull(GlesTextureCache.planNormalMipChainUpload(rg8Data, maxTextureSize = 2048, isEs3 = false))

        // Clamping to smaller maxTextureSize skips oversized top mip levels
        val clampedPlan = GlesTextureCache.planNormalMipChainUpload(rg8Data, maxTextureSize = 16, isEs3 = true)
        assertNotNull(clampedPlan)
        assertEquals(2, clampedPlan!!.startLevel)
        assertEquals(16, clampedPlan.uploadWidth)
        assertEquals(16, clampedPlan.uploadHeight)
        assertEquals(5, clampedPlan.levelsToUpload)

        // Partial mip chain on ES 3.0 sets GL_TEXTURE_MAX_LEVEL
        val partialData = TextureData(
            width = rg8Data.width,
            height = rg8Data.height,
            hasAlpha = rg8Data.hasAlpha,
            levels = rg8Data.levels.take(3),
            targetMaxDimension = rg8Data.targetMaxDimension,
            pixelFormat = rg8Data.pixelFormat,
            usage = rg8Data.usage,
            isTopDown = rg8Data.isTopDown,
        )
        val partialPlan = GlesTextureCache.planNormalMipChainUpload(partialData, maxTextureSize = 2048, isEs3 = true)
        assertNotNull(partialPlan)
        assertEquals(3, partialPlan!!.levelsToUpload)
        assertEquals(2, partialPlan.maxLevelToSet)

        // Alpha-bearing RGBA8 tangent normal chain is accepted on both ES 3.0 and ES 2.0
        val rgbaNormalData = makeNormalTextureData(width = 32, height = 32, hasAlpha = true)
        val rgbaEs3Plan = GlesTextureCache.planNormalMipChainUpload(rgbaNormalData, maxTextureSize = 2048, isEs3 = true)
        assertNotNull(rgbaEs3Plan)
        assertFalse(rgbaEs3Plan!!.isRg8)
        assertEquals(4, rgbaEs3Plan.bytesPerPixel)
        assertEquals(6, rgbaEs3Plan.levelsToUpload)
    }

    @Test
    fun `GlesTextureCache forwards TANGENT_NORMAL usage, tracks isTopDown, and halves RG8 VRAM estimate`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val sharedPool = SharedRenderResourcePool()
            val uploadedUsages = ArrayList<TextureUsage>()
            val uploadedFormats = ArrayList<TexturePixelFormat>()
            var nextGlId = 100
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = sharedPool,
                uploadOverride = { _, data ->
                    uploadedUsages += data.usage
                    uploadedFormats += data.pixelFormat
                    GlesTexture(
                        glId = nextGlId++,
                        hasAlpha = data.hasAlpha,
                        width = data.width,
                        height = data.height,
                        isPreviewMip = data.isPreviewMip,
                        targetMaxDimension = data.targetMaxDimension,
                        isTopDown = data.isTopDown,
                    )
                },
                deleteOverride = {},
            )

            val normalId = UUID.randomUUID()
            val rg8Normal = makeNormalTextureData(width = 64, height = 64, hasAlpha = false)
            val rgbaNormal = makeNormalTextureData(width = 64, height = 64, hasAlpha = true)
            assertEquals(
                TextureEviction.gpuBytes(rgbaNormal) / 2L,
                cache.estimatedGlBytes(rg8Normal, allowCompactRgb565 = false),
            )

            val _ = sharedPool.putTexture(normalId, rg8Normal)
            cache.beginFrame()
            cache.enqueuePriority(
                id = normalId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 16f,
                targetMaxDimension = 64,
                highPriority = false,
                allowCompactRgb565 = false,
                usage = TextureUsage.TANGENT_NORMAL,
            )
            val uploaded = cache.get(
                id = normalId,
                highPriority = false,
                targetMaxDimension = 64,
                allowCompactRgb565 = false,
                usage = TextureUsage.TANGENT_NORMAL,
            )
            assertNotNull(uploaded)
            assertTrue(uploaded!!.isTopDown)
            assertTrue(cache.isTopDownGlId(uploaded.glId))
            assertEquals(listOf(TextureUsage.TANGENT_NORMAL), uploadedUsages)
            assertEquals(listOf(TexturePixelFormat.RG8), uploadedFormats)

            // Residency is keyed by TextureUsage: TANGENT_NORMAL hits while LINEAR_DATA misses
            assertNotNull(cache.peekResident(normalId, usage = TextureUsage.TANGENT_NORMAL))
            assertNull(cache.peekResident(normalId, usage = TextureUsage.LINEAR_DATA))
            cache.destroy()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `GlesShaderLibrary ES 3_0 lit fragment shader reconstructs normal Z and retains normalSample alpha`() {
        val frag = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true).fragmentSource
        assertTrue(
            "ES 3.0 lit fragment shader must preserve normalSample.a for legacy gloss maps",
            frag.contains("normalAlpha = normalSample.a;"),
        )
        assertTrue(
            "ES 3.0 lit fragment shader must decode XY from normalSample.xy",
            frag.contains("vec2 mapXY = normalSample.xy * 2.0 - 1.0;"),
        )
        assertTrue(
            "ES 3.0 lit fragment shader must reconstruct positive tangent-space normal Z for RG8 parity",
            frag.contains("vec3 mapN = vec3(mapXY, sqrt(max(0.0, 1.0 - dot(mapXY, mapXY))));"),
        )
        assertFalse(
            "ES 3.0 lit fragment shader must not read B channel directly via normalSample.xyz * 2.0 - 1.0",
            frag.contains("vec3 mapN = normalSample.xyz * 2.0 - 1.0;"),
        )

        // Verify mathematical reconstruction for RG8 (b=0, a=1) and RGBA8 (a=gloss) samples
        fun decodeTangentNormal(r: Float, g: Float, a: Float): Pair<Triple<Float, Float, Float>, Float> {
            val x = r * 2f - 1f
            val y = g * 2f - 1f
            val z = sqrt(maxOf(0f, 1f - (x * x + y * y)))
            return Triple(x, y, z) to a
        }

        val (flatNormal, rg8Alpha) = decodeTangentNormal(r = 0.5f, g = 0.5f, a = 1.0f)
        assertEquals(0f, flatNormal.first, 1e-5f)
        assertEquals(0f, flatNormal.second, 1e-5f)
        assertEquals(1f, flatNormal.third, 1e-5f)
        assertEquals(1f, rg8Alpha, 1e-5f)

        val (tiltedNormal, legacyGloss) = decodeTangentNormal(r = 0.8f, g = 0.5f, a = 0.42f)
        val lenSq =
            tiltedNormal.first * tiltedNormal.first +
                tiltedNormal.second * tiltedNormal.second +
                tiltedNormal.third * tiltedNormal.third
        assertEquals(1f, lenSq, 1e-5f)
        assertEquals(0.8f, tiltedNormal.third, 1e-5f)
        assertEquals(0.42f, legacyGloss, 1e-5f)
    }

    @Test
    fun `PostFrameGovernorReconciliation invokes onBudgetTierChanged on FULL to BALANCED and triggers effective ARC sync`() {
        val pacing = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 3,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        var lastAllowSecondaryMaps = true
        var lastEffectiveArc = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
            userMaxAvatarComplexity = 120_000,
            avatarComplexityScale = pacing.currentBudget.avatarComplexityScale,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(120_000, lastEffectiveArc)
        var budgetTierChangedCount = 0
        var arcForceSyncCount = 0

        val elevatedResult = pacing.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 8_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
            targetFps = 60f,
        )
        assertEquals(BudgetTier.BALANCED, elevatedResult.budget.tier)
        assertTrue(elevatedResult.budgetTierChanged)
        assertTrue(elevatedResult.budget.allowSecondaryMaterialMaps)

        PostFrameGovernorReconciliation.apply(
            frameResult = elevatedResult,
            lastBudgetAllowSecondaryMaps = lastAllowSecondaryMaps,
            onVsyncDirty = {},
            onDynamicResDirty = {},
            onSunShadowsDirty = {},
            onQualityPostDirty = {},
            onSecondaryMaterialMapsChanged = { lastAllowSecondaryMaps = it },
            onBudgetTierChanged = {
                budgetTierChangedCount++
                lastEffectiveArc = WorldRenderOptimization.reconcileEffectiveMaxAvatarComplexity(
                    previousEffectiveCeiling = lastEffectiveArc,
                    userMaxAvatarComplexity = 120_000,
                    avatarComplexityScale = elevatedResult.budget.avatarComplexityScale,
                    deviceTier = DeviceTier.STANDARD,
                ) {
                    arcForceSyncCount++
                }
            },
        )
        assertEquals(1, budgetTierChangedCount)
        assertEquals(90_000, lastEffectiveArc)
        assertEquals(1, arcForceSyncCount)
    }

    @Test
    fun `PostFrameGovernorReconciliation invalidates static pool and records telemetry on rendered CONSERVE entry and recovery`() {
        val pacing = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 3,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        val telemetry = FramePacingTelemetry()
        var lastAllowSecondaryMaps = true
        var poolInvalidationCount = 0
        var forceSyncCount = 0
        var dynamicResDirtyCount = 0
        var sunShadowsDirtyCount = 0
        var qualityPostDirtyCount = 0

        fun reconcile(result: SharedFramePacingCoordinator.FrameCompletionResult) {
            PostFrameGovernorReconciliation.apply(
                frameResult = result,
                lastBudgetAllowSecondaryMaps = lastAllowSecondaryMaps,
                onVsyncDirty = {},
                onDynamicResDirty = { dynamicResDirtyCount++ },
                onSunShadowsDirty = { sunShadowsDirtyCount++ },
                onQualityPostDirty = { qualityPostDirtyCount++ },
                onSecondaryMaterialMapsChanged = { allowSecondaryMaps ->
                    lastAllowSecondaryMaps = allowSecondaryMaps
                    poolInvalidationCount++
                    forceSyncCount++
                },
            )
        }

        // Thermal throttling on a rendered frame enters CONSERVE and sheds secondary maps
        val throttledResult = pacing.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 12_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 60f,
        )
        assertEquals(BudgetTier.CONSERVE, throttledResult.budget.tier)
        assertFalse(throttledResult.budget.allowSecondaryMaterialMaps)

        PostFrameGovernorReconciliation.recordRenderedTelemetry(
            frameTelemetry = telemetry,
            frameResult = throttledResult,
            syncNanos = 2_000_000L,
            avatarSkinNanos = 1_000_000L,
            uiNanos = 500_000L,
            swapNanos = 750_000L,
            drawCalls = 42,
            triangleCount = 12_000,
            textureBytes = 4L * 1024L * 1024L,
            geometryBytes = 2L * 1024L * 1024L,
            shadowBufferBytes = 1L * 1024L * 1024L,
        )
        reconcile(throttledResult)

        assertFalse(lastAllowSecondaryMaps)
        assertEquals(1, poolInvalidationCount)
        assertEquals(1, forceSyncCount)
        assertEquals(1, dynamicResDirtyCount)
        assertEquals(1, sunShadowsDirtyCount)
        assertEquals(1, qualityPostDirtyCount)

        val snapAfterConserve = telemetry.snapshot(nowNanos = 1_000_000_000L)
        assertEquals(1, snapAfterConserve.sampleCount)
        assertEquals(42, snapAfterConserve.drawCalls)
        assertEquals(12_000, snapAfterConserve.triangleCount)
        assertTrue(snapAfterConserve.syncPhaseMs > 0f)
        assertTrue(snapAfterConserve.uiPhaseMs > 0f)
        assertTrue(snapAfterConserve.swapPhaseMs > 0f)

        // Staying in CONSERVE on a subsequent frame does not re-invalidate the pool
        val steadyConserveResult = pacing.recordRenderedFrame(
            frameTimeNanos = 1_016_666_666L,
            workNanos = 10_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 60f,
        )
        reconcile(steadyConserveResult)
        assertEquals(1, poolInvalidationCount)
        assertEquals(1, forceSyncCount)

        // Recovery out of CONSERVE restores allowSecondaryMaterialMaps and invalidates pool again
        var frameTs = 1_033_333_333L
        var steps = 0
        while (pacing.currentBudget.tier == BudgetTier.CONSERVE && steps < 20) {
            val recoveryResult = pacing.recordRenderedFrame(
                frameTimeNanos = frameTs,
                workNanos = 6_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 60f,
            )
            PostFrameGovernorReconciliation.recordRenderedTelemetry(
                frameTelemetry = telemetry,
                frameResult = recoveryResult,
                syncNanos = 1_000_000L,
                avatarSkinNanos = 500_000L,
                uiNanos = 250_000L,
                swapNanos = 250_000L,
                drawCalls = 42,
                triangleCount = 12_000,
                textureBytes = 4L * 1024L * 1024L,
                geometryBytes = 2L * 1024L * 1024L,
                shadowBufferBytes = 1L * 1024L * 1024L,
            )
            reconcile(recoveryResult)
            frameTs += 16_666_666L
            steps++
        }

        assertEquals(BudgetTier.BALANCED, pacing.currentBudget.tier)
        assertTrue(lastAllowSecondaryMaps)
        assertEquals(2, poolInvalidationCount)
        assertEquals(2, forceSyncCount)
        assertTrue(telemetry.snapshot(nowNanos = frameTs).sampleCount >= 2)
    }

    @Test
    fun `PostFrameGovernorReconciliation invalidates static pool and records guarded jank telemetry on skipped CONSERVE transition`() {
        val pacing = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 3,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        val telemetry = FramePacingTelemetry()
        var lastAllowSecondaryMaps = true
        var poolInvalidationCount = 0
        var forceSyncCount = 0
        var dynamicResDirty = false
        var sunShadowsDirty = false
        var qualityPostDirty = false

        // Skipped frame under thermal throttling flips directly into CONSERVE
        val skippedResult = pacing.recordSkippedFrame(
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 0f, // invalid refresh rate must be coerced safely
            workNanos = 500_000L,
        )
        assertEquals(BudgetTier.CONSERVE, skippedResult.budget.tier)
        assertFalse(skippedResult.budget.allowSecondaryMaterialMaps)

        PostFrameGovernorReconciliation.recordSkippedTelemetry(
            frameTelemetry = telemetry,
            targetFps = 0f,
            workNanos = 500_000L,
        )
        PostFrameGovernorReconciliation.apply(
            frameResult = skippedResult,
            lastBudgetAllowSecondaryMaps = lastAllowSecondaryMaps,
            onVsyncDirty = {},
            onDynamicResDirty = { dynamicResDirty = true },
            onSunShadowsDirty = { sunShadowsDirty = true },
            onQualityPostDirty = { qualityPostDirty = true },
            onSecondaryMaterialMapsChanged = { allowSecondaryMaps ->
                lastAllowSecondaryMaps = allowSecondaryMaps
                poolInvalidationCount++
                forceSyncCount++
            },
        )

        assertFalse(lastAllowSecondaryMaps)
        assertEquals(1, poolInvalidationCount)
        assertEquals(1, forceSyncCount)
        assertTrue(dynamicResDirty)
        assertTrue(sunShadowsDirty)
        assertTrue(qualityPostDirty)

        // targetFps = 0f clamps to 24f (~41.67 ms interval) instead of dividing by zero
        assertEquals((1_000_000_000.0 / 24f).toLong(), PostFrameGovernorReconciliation.targetFrameIntervalNanos(0f))
        assertEquals((1_000_000_000.0 / 24f).toLong(), PostFrameGovernorReconciliation.targetFrameIntervalNanos(-30f))
        assertEquals((1_000_000_000.0 / 144f).toLong(), PostFrameGovernorReconciliation.targetFrameIntervalNanos(240f))
        assertEquals((1_000_000_000.0 / 60f).toLong(), PostFrameGovernorReconciliation.targetFrameIntervalNanos(Float.NaN))

        val snap = telemetry.snapshot(nowNanos = 2_000_000_000L)
        assertEquals(1, snap.sampleCount)
        assertEquals(1, snap.jankFrames)
        assertEquals(1000f / 24f, snap.p50FrameMs, 0.1f)
    }

    @Test
    fun `resolveEffectiveLegacyBumpiness suppresses bump fallback when secondary maps are disallowed`() {
        val procedural = LegacySurfaceMaterial.BUMP_BRICKS
        val brightness = LegacySurfaceMaterial.BUMP_BRIGHTNESS
        val darkness = LegacySurfaceMaterial.BUMP_DARKNESS

        assertEquals(
            procedural,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = procedural,
                hud = false,
                allowSecondaryMaps = true,
            ),
        )
        assertEquals(
            brightness,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = brightness,
                hud = false,
                allowSecondaryMaps = true,
            ),
        )
        assertEquals(
            darkness,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = darkness,
                hud = false,
                allowSecondaryMaps = true,
            ),
        )

        // Suppresses both procedural and luminance presets when secondary maps are disallowed
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = procedural,
                hud = false,
                allowSecondaryMaps = false,
            ),
        )
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = brightness,
                hud = false,
                allowSecondaryMaps = false,
            ),
        )
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = darkness,
                hud = false,
                allowSecondaryMaps = false,
            ),
        )

        // Still preserves HUD, glTF PBR, and legacy RenderMaterials precedence when allowed
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = null,
                bumpiness = procedural,
                hud = true,
                allowSecondaryMaps = true,
            ),
        )
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = ResolvedPbr.resolve(null, null),
                legacyMaterial = null,
                bumpiness = procedural,
                hud = false,
                allowSecondaryMaps = true,
            ),
        )
        assertEquals(
            LegacySurfaceMaterial.BUMP_NONE,
            resolveEffectiveLegacyBumpiness(
                pbr = null,
                legacyMaterial = LegacyMaterial(),
                bumpiness = procedural,
                hud = false,
                allowSecondaryMaps = true,
            ),
        )
    }

    @Test
    fun `Filament and OpenGL ES secondary-map reconciliation refreshes avatar bindings on allowAvatarSecondaryMaterialMaps toggle without leaking onto world prims`() {
        val tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val pacing = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 3,
                deviceTier = DeviceTier.STANDARD,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )

        var filamentWorldSecondaryAllowed = true
        var filamentAvatarSecondaryAllowed = true
        var filamentWorldPoolInvalidations = 0
        var filamentAvatarRefreshCount = 0

        var glesWorldSecondaryAllowed = true
        var glesAvatarSecondaryAllowed = true
        var glesCacheInvalidations = 0

        fun reconcileBoth(result: SharedFramePacingCoordinator.FrameCompletionResult) {
            PostFrameGovernorReconciliation.apply(
                frameResult = result,
                lastBudgetAllowSecondaryMaps = filamentWorldSecondaryAllowed,
                lastBudgetAllowAvatarSecondaryMaps = filamentAvatarSecondaryAllowed,
                onVsyncDirty = {},
                onDynamicResDirty = {},
                onSunShadowsDirty = {},
                onQualityPostDirty = {},
                onSecondaryMaterialMapsChanged = { allowWorld ->
                    filamentWorldSecondaryAllowed = allowWorld
                    filamentWorldPoolInvalidations++
                },
                onAvatarSecondaryMaterialMapsChanged = { allowAvatar ->
                    filamentAvatarSecondaryAllowed = allowAvatar
                    filamentAvatarRefreshCount++
                },
            )
            val currentWorld = result.budget.allowSecondaryMaterialMaps
            val currentAvatar = result.budget.allowAvatarSecondaryMaterialMaps
            if (shouldInvalidateGlesSecondaryMapCache(
                    currentWorldSecondaryMapsAllowed = currentWorld,
                    lastWorldSecondaryMapsAllowed = glesWorldSecondaryAllowed,
                    currentAvatarSecondaryMapsAllowed = currentAvatar,
                    lastAvatarSecondaryMapsAllowed = glesAvatarSecondaryAllowed,
                )
            ) {
                glesWorldSecondaryAllowed = currentWorld
                glesAvatarSecondaryAllowed = currentAvatar
                glesCacheInvalidations++
            }
        }

        // 1. Step into frame-time CONSERVE with PROTECT_AVATARS: world secondary maps shed, avatar secondary maps stay enabled.
        var frameTs = 1_000_000_000L
        var lastResult: SharedFramePacingCoordinator.FrameCompletionResult? = null
        repeat(15) {
            val result = pacing.recordRenderedFrame(
                frameTimeNanos = frameTs,
                workNanos = 45_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 60f,
            )
            reconcileBoth(result)
            lastResult = result
            frameTs += 45_000_000L
        }
        val frameConserveBudget = lastResult!!.budget
        assertEquals(BudgetTier.CONSERVE, frameConserveBudget.tier)
        assertFalse(frameConserveBudget.safetyConserveActive)
        assertFalse(frameConserveBudget.allowSecondaryMaterialMaps)
        assertTrue(frameConserveBudget.allowAvatarSecondaryMaterialMaps)
        assertFalse(filamentWorldSecondaryAllowed)
        assertTrue(filamentAvatarSecondaryAllowed)
        assertEquals(1, filamentWorldPoolInvalidations)
        assertEquals(0, filamentAvatarRefreshCount)
        assertFalse(glesWorldSecondaryAllowed)
        assertTrue(glesAvatarSecondaryAllowed)
        assertEquals(1, glesCacheInvalidations)

        // Verify world prims shed secondary maps while avatar attachments retain them.
        val avatarQualityFrameConserve = SharedAvatarQualityPolicy.resolve(
            tierPolicy = tierPolicy,
            budget = frameConserveBudget,
            worldLodFactor = 2.0f,
        )
        assertFalse(
            SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
                tierPolicy = tierPolicy,
                budget = frameConserveBudget,
                avatarQuality = avatarQualityFrameConserve,
                isAvatarAttachment = false,
                baseTargetDimension = 1024,
                distanceMeters = 5f,
            ).allowSecondaryMaps,
        )
        assertTrue(
            SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
                tierPolicy = tierPolicy,
                budget = frameConserveBudget,
                avatarQuality = avatarQualityFrameConserve,
                isAvatarAttachment = true,
                baseTargetDimension = 1024,
                distanceMeters = 5f,
            ).allowSecondaryMaps,
        )

        // 2. Thermal throttling activates while already in CONSERVE: world flag stays false, avatar flag flips true -> false.
        val safetyResult = pacing.recordRenderedFrame(
            frameTimeNanos = frameTs,
            workNanos = 12_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 60f,
        )
        reconcileBoth(safetyResult)
        assertEquals(BudgetTier.CONSERVE, safetyResult.budget.tier)
        assertTrue(safetyResult.budget.safetyConserveActive)
        assertFalse(safetyResult.budget.allowSecondaryMaterialMaps)
        assertFalse(safetyResult.budget.allowAvatarSecondaryMaterialMaps)
        assertEquals(1, filamentWorldPoolInvalidations)
        assertEquals(1, filamentAvatarRefreshCount)
        assertFalse(filamentAvatarSecondaryAllowed)
        assertEquals(2, glesCacheInvalidations)
        assertFalse(glesAvatarSecondaryAllowed)

        // 3. Thermal pressure clears while still in CONSERVE: avatar flag flips false -> true without leaking onto world prims.
        frameTs += 16_666_666L
        val backToFrameConserve = pacing.recordRenderedFrame(
            frameTimeNanos = frameTs,
            workNanos = 10_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            targetFps = 60f,
        )
        reconcileBoth(backToFrameConserve)
        assertEquals(BudgetTier.CONSERVE, backToFrameConserve.budget.tier)
        assertFalse(backToFrameConserve.budget.allowSecondaryMaterialMaps)
        assertTrue(backToFrameConserve.budget.allowAvatarSecondaryMaterialMaps)
        assertEquals(1, filamentWorldPoolInvalidations)
        assertEquals(2, filamentAvatarRefreshCount)
        assertTrue(filamentAvatarSecondaryAllowed)
        assertEquals(3, glesCacheInvalidations)
        assertTrue(glesAvatarSecondaryAllowed)
        assertFalse(
            SharedSecondaryMaterialMapPolicy.resolve(
                tierPolicy = tierPolicy,
                budget = backToFrameConserve.budget,
                baseTargetDimension = 1024,
                distanceMeters = 5f,
                isAvatarAttachment = false,
            ).allowSecondaryMaps,
        )
        assertTrue(
            SharedSecondaryMaterialMapPolicy.resolve(
                tierPolicy = tierPolicy,
                budget = backToFrameConserve.budget,
                baseTargetDimension = 1024,
                distanceMeters = 5f,
                isAvatarAttachment = true,
            ).allowSecondaryMaps,
        )
    }

    @Test
    fun `applyPostFrameGovernorResult skips HUD texture invalidation and only evicts secondary-map candidates on CONSERVE entry and recovery`() {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val theUnsafeField = unsafeClass.getDeclaredField("theUnsafe")
        theUnsafeField.isAccessible = true
        val unsafe = theUnsafeField.get(null)
        val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)

        fun <T> allocate(clazz: Class<T>): T {
            @Suppress("UNCHECKED_CAST")
            return allocateInstance.invoke(unsafe, clazz) as T
        }

        fun setField(target: Any, name: String, value: Any?) {
            var c: Class<*>? = target.javaClass
            while (c != null) {
                val field = c.declaredFields.firstOrNull { it.name == name }
                if (field != null) {
                    field.isAccessible = true
                    field.set(target, value)
                    return
                }
                c = c.superclass
            }
            error("Field '$name' not found on ${target.javaClass.name}")
        }

        val renderer = allocate(WorldRenderer::class.java)
        val hudRenderer = allocate(HudRenderer::class.java)
        val hudSyncGate = HudSyncGate()
        setField(hudRenderer, "destroyed", false)
        setField(hudRenderer, "syncGate", hudSyncGate)

        val avatarRenderer = allocate(AvatarRenderer::class.java)
        val avatarCoordinator = allocate(SharedAvatarPoseCoordinator::class.java)
        setField(avatarCoordinator, "maxAvatarComplexity", 120_000)
        setField(avatarRenderer, "coordinator", avatarCoordinator)

        val candidateCache = PreparedStaticCandidateCache<CachedPreparedStaticCandidate>()
        val staticPool = StaticInstancePool(renderer)
        setField(renderer, "deviceTier", DeviceTier.STANDARD)
        setField(renderer, "hudRenderer", hudRenderer)
        setField(renderer, "avatarRenderer", avatarRenderer)
        setField(renderer, "staticInstancePool", staticPool)
        setField(renderer, "preparedStaticCandidateCache", candidateCache)
        setField(renderer, "sceneRemoveBatch", EntityBatchBuffer())
        setField(renderer, "lastBudgetAllowSecondaryMaps", true)
        setField(renderer, "lastBudgetAllowAvatarSecondaryMaps", true)
        setField(renderer, "lastEffectiveMaxAvatarComplexity", 120_000)
        setField(renderer, "forceSync", false)

        val baseFp = StaticCandidateInputFingerprint(
            sig = 100,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 512,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )
        val diffuseKey = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.Prim(PrimParams(), 0),
            materialSignature = 11,
            castShadows = true,
            renderPriority = 4,
            nonCasterLayer = false,
        )
        val secondaryKey = diffuseKey.copy(materialSignature = 22)
        val mixedKey = diffuseKey.copy(materialSignature = 33)

        fun makeCached(key: StaticInstanceBatchKey, usesSecondary: Boolean) = CachedPreparedStaticCandidate(
            faces = emptyList(),
            materialInstances = emptyList(),
            faceColors = FloatArray(0),
            shaderPaths = arrayOf("prim_lit"),
            referencedTextures = emptySet(),
            localHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            geomKind = "prim",
            assetStr = null,
            batchKey = key,
            usesSecondaryMaterialMaps = usesSecondary,
        )

        candidateCache.put(
            localId = 1L,
            value = makeCached(diffuseKey, usesSecondary = false),
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
            usesSecondaryMaterialMaps = false,
        )
        candidateCache.put(
            localId = 2L,
            value = makeCached(secondaryKey, usesSecondary = true),
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
            usesSecondaryMaterialMaps = true,
        )
        candidateCache.put(
            localId = 3L,
            value = makeCached(mixedKey, usesSecondary = true),
            fingerprint = baseFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
            usesSecondaryMaterialMaps = true,
        )

        val pacing = SharedFramePacingCoordinator(
            deviceTier = DeviceTier.STANDARD,
            frameGovernor = AdaptiveFrameGovernor(
                stepDownThresholdFrames = 2,
                stepUpThresholdFrames = 3,
                deviceTier = DeviceTier.STANDARD,
            ),
        )

        // 1. FULL -> CONSERVE via thermal throttling: HUD textures must NOT be invalidated;
        // secondary-map & mixed candidates are evicted while diffuse-only candidate stays resident.
        val conserveResult = pacing.recordRenderedFrame(
            frameTimeNanos = 1_000_000_000L,
            workNanos = 12_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
            targetFps = 60f,
        )
        assertEquals(BudgetTier.CONSERVE, conserveResult.budget.tier)
        assertFalse(conserveResult.budget.allowSecondaryMaterialMaps)

        renderer.applyPostFrameGovernorResult(conserveResult)

        assertFalse("CONSERVE entry must not invalidate HUD textures", hudSyncGate.texturesDirty)
        assertFalse(renderer.lastBudgetAllowSecondaryMaps)
        assertFalse(renderer.lastBudgetAllowAvatarSecondaryMaps)
        assertTrue(renderer.forceSync)
        assertNotNull("Diffuse-only candidate must survive CONSERVE entry", candidateCache.peek(1L))
        assertNull("Secondary-map candidate must be evicted on CONSERVE entry", candidateCache.peek(2L))
        assertNull("Mixed-face candidate must be evicted on CONSERVE entry", candidateCache.peek(3L))

        // Diffuse-only candidate remains a valid cache hit even with allowSecondaryMaps=false.
        val conserveFp = baseFp.copy(allowSecondaryMaps = false, secondaryTargetMaxDimension = 0)
        assertNotNull(candidateCache.getIfValid(1L, conserveFp))

        // 2. Simulate rebuild during CONSERVE: stripped secondary-map candidates still record usesSecondaryMaterialMaps=true.
        candidateCache.put(
            localId = 2L,
            value = makeCached(secondaryKey, usesSecondary = true),
            fingerprint = conserveFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
            usesSecondaryMaterialMaps = true,
        )
        candidateCache.put(
            localId = 3L,
            value = makeCached(mixedKey, usesSecondary = true),
            fingerprint = conserveFp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
            usesSecondaryMaterialMaps = true,
        )
        renderer.forceSync = false

        // 3. Recovery CONSERVE -> BALANCED: HUD textures still NOT invalidated; stripped secondary-map
        // candidates are evicted so secondary maps restore while diffuse-only candidate stays resident.
        var frameTs = 1_016_666_666L
        var steps = 0
        while (pacing.currentBudget.tier == BudgetTier.CONSERVE && steps < 20) {
            val res = pacing.recordRenderedFrame(
                frameTimeNanos = frameTs,
                workNanos = 6_000_000L,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
                targetFps = 60f,
            )
            renderer.applyPostFrameGovernorResult(res)
            frameTs += 16_666_666L
            steps++
        }

        assertEquals(BudgetTier.BALANCED, pacing.currentBudget.tier)
        assertTrue(renderer.lastBudgetAllowSecondaryMaps)
        assertFalse("CONSERVE recovery must not invalidate HUD textures", hudSyncGate.texturesDirty)
        assertTrue(renderer.forceSync)
        assertNotNull("Diffuse-only candidate must survive CONSERVE recovery", candidateCache.peek(1L))
        assertNotNull("Diffuse-only candidate must remain cache-valid on recovery", candidateCache.getIfValid(1L, baseFp))
        assertNull("Stripped secondary-map candidate must be evicted on recovery", candidateCache.peek(2L))
        assertNull("Stripped mixed-face candidate must be evicted on recovery", candidateCache.peek(3L))
    }

    @Test
    fun `StickyStaticInstancePool targeted secondary-map eviction keeps diffuse-only batches resident across CONSERVE entry and recovery`() {
        data class FakeCandidate(
            val id: Long,
            val key: StaticInstanceBatchKey,
            val faces: List<String>,
            val materials: List<String>,
            val textures: Set<UUID>,
            val usesSecondaryMaps: Boolean,
            val x: Float,
        )

        val pool = StickyStaticInstancePool<FakeCandidate, String, String, Int>()
        val dirtyCoordinator =
            StaticInstanceDirtyBatchCoordinator<StickyStaticInstanceBatch<String, String, Int>>()
        val candidateCache = PreparedStaticCandidateCache<FakeCandidate>()
        var nextHandle = 1
        val destroyedHandles = ArrayList<Int>()

        fun sync(items: List<FakeCandidate>) {
            val grouped = items.groupBy { it.key }.map { (k, v) -> k to v }
            val _ = pool.syncBatches(
                groups = grouped,
                localIdOf = { it.id },
                batchKeyOf = { it.key },
                facesOf = { it.faces },
                materialsOf = { it.materials },
                meshLodOf = { "high" },
                referencedTexturesOf = { it.textures },
                hasPreviewMipOf = { false },
                usesSecondaryMaterialMapsOf = { it.usesSecondaryMaps },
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
                buildBatch = { key, template, memberIds, transforms, inputs, radii, _, textures, hasPreview, activeCount ->
                    StickyStaticInstanceBatch(
                        key = key,
                        handle = nextHandle++,
                        faces = template.faces,
                        materialInstances = template.materials,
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
                destroyBatch = { destroyedHandles += it.handle },
                onUploadTransforms = {},
                onUpdateBounds = { _, _ -> },
            )
        }

        val primGeomKey = SharedGeometryKey.Prim(PrimParams(), 0)
        val diffuseKey = StaticInstanceBatchKey(primGeomKey, 1, true, 4, false)
        val unlitKey = StaticInstanceBatchKey(primGeomKey, 2, false, 4, false)
        val normalKey = StaticInstanceBatchKey(primGeomKey, 3, true, 4, false)
        val mixedFaceKey = StaticInstanceBatchKey(primGeomKey, 4, true, 4, false)

        val texDiffuse = UUID(1L, 1L)
        val texNormal = UUID(1L, 2L)
        val texClearcoat = UUID(1L, 3L)

        val fullFp = StaticCandidateInputFingerprint(
            sig = 1,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 512,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )
        val conserveFp = fullFp.copy(allowSecondaryMaps = false, secondaryTargetMaxDimension = 0)

        val initialItems = listOf(
            // Diffuse-only batch (2 members)
            FakeCandidate(10L, diffuseKey, listOf("f0"), listOf("diffuse"), setOf(texDiffuse), usesSecondaryMaps = false, x = 0f),
            FakeCandidate(11L, diffuseKey, listOf("f0"), listOf("diffuse"), setOf(texDiffuse), usesSecondaryMaps = false, x = 2f),
            // Unlit batch (2 members)
            FakeCandidate(20L, unlitKey, listOf("f0"), listOf("unlit"), setOf(texDiffuse), usesSecondaryMaps = false, x = 4f),
            FakeCandidate(21L, unlitKey, listOf("f0"), listOf("unlit"), setOf(texDiffuse), usesSecondaryMaps = false, x = 6f),
            // Secondary-map batch (2 members: normal + clearcoat)
            FakeCandidate(30L, normalKey, listOf("f0"), listOf("pbr_normal_clearcoat"), setOf(texDiffuse, texNormal, texClearcoat), usesSecondaryMaps = true, x = 8f),
            FakeCandidate(31L, normalKey, listOf("f0"), listOf("pbr_normal_clearcoat"), setOf(texDiffuse, texNormal, texClearcoat), usesSecondaryMaps = true, x = 10f),
            // Mixed-face batch (2 members: face 0 diffuse-only, face 1 normal-mapped -> affected)
            FakeCandidate(40L, mixedFaceKey, listOf("f0", "f1"), listOf("diffuse", "pbr_normal"), setOf(texDiffuse, texNormal), usesSecondaryMaps = true, x = 12f),
            FakeCandidate(41L, mixedFaceKey, listOf("f0", "f1"), listOf("diffuse", "pbr_normal"), setOf(texDiffuse, texNormal), usesSecondaryMaps = true, x = 14f),
        )
        sync(initialItems)
        for (item in initialItems) {
            candidateCache.put(
                localId = item.id,
                value = item,
                fingerprint = fullFp,
                referencedTextures = item.textures,
                hasPreviewMip = false,
                hasUnresolvedPbrMaterial = false,
                hasUnresolvedLegacyMaterial = false,
                usesSecondaryMaterialMaps = item.usesSecondaryMaps,
            )
        }

        assertEquals(4, pool.totalBatchCount)
        assertEquals(8, pool.totalInstanceCount)
        val diffuseBatchBefore = pool.slotOf(10L)!!.first
        val unlitBatchBefore = pool.slotOf(20L)!!.first
        val normalBatchBefore = pool.slotOf(30L)!!.first
        val mixedBatchBefore = pool.slotOf(40L)!!.first
        assertFalse(diffuseBatchBefore.usesSecondaryMaterialMaps)
        assertFalse(unlitBatchBefore.usesSecondaryMaterialMaps)
        assertTrue(normalBatchBefore.usesSecondaryMaterialMaps)
        assertTrue(mixedBatchBefore.usesSecondaryMaterialMaps)

        // Stage dirty transforms on both a diffuse-only batch and a secondary-map batch.
        dirtyCoordinator.markDirty(diffuseBatchBefore)
        dirtyCoordinator.markDirty(normalBatchBefore)
        assertEquals(2, dirtyCoordinator.dirtyBatchCount)

        // CONSERVE entry: evict only batches & candidates with usesSecondaryMaterialMaps == true.
        dirtyCoordinator.removeDirtyBatchesWhere { it.usesSecondaryMaterialMaps }
        val removedOnConserve = pool.removeBatchesWhere(
            predicate = { it.usesSecondaryMaterialMaps },
            destroyHandle = { destroyedHandles += it.handle },
        )
        val removedCandidatesOnConserve = candidateCache.removeWhere { it.usesSecondaryMaps }

        assertEquals(2, removedOnConserve)
        assertEquals(4, removedCandidatesOnConserve)
        assertEquals(listOf(normalBatchBefore.handle, mixedBatchBefore.handle), destroyedHandles)
        assertEquals(2, pool.totalBatchCount)
        assertEquals(4, pool.totalInstanceCount)
        assertTrue(pool.hasMember(10L))
        assertTrue(pool.hasMember(11L))
        assertTrue(pool.hasMember(20L))
        assertTrue(pool.hasMember(21L))
        assertFalse(pool.hasMember(30L))
        assertFalse(pool.hasMember(40L))
        assertEquals(diffuseBatchBefore.handle, pool.slotOf(10L)!!.first.handle)
        assertEquals(unlitBatchBefore.handle, pool.slotOf(20L)!!.first.handle)
        assertEquals(1, dirtyCoordinator.dirtyBatchCount)
        assertTrue(diffuseBatchBefore.transformsDirty)
        assertFalse(normalBatchBefore.transformsDirty)
        assertEquals(4, candidateCache.size)
        assertNotNull(candidateCache.getIfValid(10L, conserveFp))
        assertNotNull(candidateCache.getIfValid(20L, conserveFp))
        assertNull(candidateCache.peek(30L))
        assertNull(candidateCache.peek(40L))

        // During CONSERVE, evicted objects rebuild stripped of secondary maps, while still
        // preserving usesSecondaryMaps = true so recovery restores their secondary maps.
        val strippedNormalKey = normalKey.copy(materialSignature = 300)
        val strippedMixedKey = mixedFaceKey.copy(materialSignature = 400)
        val conserveItems = listOf(
            initialItems[0],
            initialItems[1],
            initialItems[2],
            initialItems[3],
            FakeCandidate(30L, strippedNormalKey, listOf("f0"), listOf("diffuse"), setOf(texDiffuse), usesSecondaryMaps = true, x = 8f),
            FakeCandidate(31L, strippedNormalKey, listOf("f0"), listOf("diffuse"), setOf(texDiffuse), usesSecondaryMaps = true, x = 10f),
            FakeCandidate(40L, strippedMixedKey, listOf("f0", "f1"), listOf("diffuse", "diffuse"), setOf(texDiffuse), usesSecondaryMaps = true, x = 12f),
            FakeCandidate(41L, strippedMixedKey, listOf("f0", "f1"), listOf("diffuse", "diffuse"), setOf(texDiffuse), usesSecondaryMaps = true, x = 14f),
        )
        sync(conserveItems)
        for (item in conserveItems.drop(4)) {
            candidateCache.put(
                localId = item.id,
                value = item,
                fingerprint = conserveFp,
                referencedTextures = item.textures,
                hasPreviewMip = false,
                hasUnresolvedPbrMaterial = false,
                hasUnresolvedLegacyMaterial = false,
                usesSecondaryMaterialMaps = item.usesSecondaryMaps,
            )
        }
        assertEquals(4, pool.totalBatchCount)
        assertEquals(diffuseBatchBefore.handle, pool.slotOf(10L)!!.first.handle)
        assertEquals(unlitBatchBefore.handle, pool.slotOf(20L)!!.first.handle)
        val strippedNormalBatch = pool.slotOf(30L)!!.first
        val strippedMixedBatch = pool.slotOf(40L)!!.first
        assertTrue(strippedNormalBatch.usesSecondaryMaterialMaps)
        assertTrue(strippedMixedBatch.usesSecondaryMaterialMaps)

        // Recovery out of CONSERVE: stripped batches and candidates are invalidated so secondary
        // maps restore cleanly, while diffuse-only and unlit batches remain resident untouched.
        destroyedHandles.clear()
        val removedOnRecovery = pool.removeBatchesWhere(
            predicate = { it.usesSecondaryMaterialMaps },
            destroyHandle = { destroyedHandles += it.handle },
        )
        val removedCandidatesOnRecovery = candidateCache.removeWhere { it.usesSecondaryMaps }

        assertEquals(2, removedOnRecovery)
        assertEquals(4, removedCandidatesOnRecovery)
        assertEquals(listOf(strippedNormalBatch.handle, strippedMixedBatch.handle), destroyedHandles)
        assertEquals(2, pool.totalBatchCount)
        assertEquals(4, pool.totalInstanceCount)
        assertEquals(diffuseBatchBefore.handle, pool.slotOf(10L)!!.first.handle)
        assertEquals(unlitBatchBefore.handle, pool.slotOf(20L)!!.first.handle)
        assertNotNull(candidateCache.getIfValid(10L, fullFp))
        assertNotNull(candidateCache.getIfValid(20L, fullFp))
        assertNull(candidateCache.peek(30L))
        assertNull(candidateCache.peek(40L))
    }
}
