package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesOverlayBufferOps
import app.linkpoint.viewer.world.gles.GlesRenderMetadataOverlayRenderer
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.RenderMetadataColorRgba
import app.linkpoint.viewer.world.shared.RenderMetadataLineBatch
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayBudget
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayCollector
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayPlanCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.UUID

class RenderMetadataOverlayBudgetAndBufferReuseTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(501, ByteArray(0))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(501, ByteArray(0))
    }

    private fun withSession(block: (ViewerSession) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(stubHttp, scope)
        try {
            block(session)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun tierAndPressureInputsReduceCapsAndSlowAnimatedRefreshComparedToStandard() {
        val standard = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalThrottling = false,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        val highEnd = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            thermalThrottling = false,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(RenderMetadataOverlayBudget.STANDARD, standard)
        assertEquals(standard, highEnd)

        val constrained = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val batterySaver = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        val thermal = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.STANDARD,
            thermalThrottling = true,
        )
        val conserve = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        val constrainedThermal = RenderMetadataOverlayBudget.resolve(
            deviceTier = DeviceTier.CONSTRAINED,
            thermalThrottling = true,
        )

        for (reduced in listOf(constrained, batterySaver, thermal, conserve, constrainedThermal)) {
            assertTrue("Expected reduced maxObjects", reduced.maxObjects < standard.maxObjects)
            assertTrue("Expected reduced maxNormalSamplesPerObject", reduced.maxNormalSamplesPerObject < standard.maxNormalSamplesPerObject)
            assertTrue("Expected reduced maxTotalNormalNeedles", reduced.maxTotalNormalNeedles < standard.maxTotalNormalNeedles)
            assertTrue("Expected reduced maxAvatars", reduced.maxAvatars < standard.maxAvatars)
            assertTrue("Expected reduced maxLights", reduced.maxLights < standard.maxLights)
            assertTrue("Expected reduced maxProbes", reduced.maxProbes < standard.maxProbes)
            assertTrue("Expected slower static refresh", reduced.staticRefreshIntervalNanos > standard.staticRefreshIntervalNanos)
            assertTrue("Expected slower animated refresh", reduced.animatedRefreshIntervalNanos > standard.animatedRefreshIntervalNanos)
        }

        // Constrained + pressure steps down even further than plain constrained, while staying usable (>= 1).
        assertTrue(constrainedThermal.maxObjects < constrained.maxObjects)
        assertTrue(constrainedThermal.maxAvatars < constrained.maxAvatars)
        assertTrue(constrainedThermal.animatedRefreshIntervalNanos > constrained.animatedRefreshIntervalNanos)
        assertTrue(constrainedThermal.maxProbes >= 1)
        assertTrue(constrainedThermal.maxAvatars >= 1)
    }

    @Test
    fun collectorEnforcesConstrainedBudgetAcrossAllOverlayCategories() {
        val scene = SceneStore()
        for (i in 1..40) {
            scene.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(0L, i.toLong()),
                    position = Vec3(i.toFloat(), 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }
        val pose = AvatarRig.computePose(1.8f)
        for (i in 1..12) {
            val id = 1_000L + i
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID(0L, id),
                    pcode = PCode.AVATAR,
                    position = Vec3(i.toFloat(), 1f, 0f),
                    scale = Vec3(0.5f, 0.5f, 1.8f),
                ),
            )
        }
        for (i in 1..20) {
            val id = 2_000L + i
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID(0L, id),
                    position = Vec3(i.toFloat(), 2f, 0f),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    light = LightParams(1f, 1f, 1f, 1f, 4f, 1f, 0.01f),
                ),
            )
        }
        for (i in 1..16) {
            val id = 3_000L + i
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID(0L, id),
                    position = Vec3(i.toFloat(), -2f, 0f),
                    scale = Vec3(3f, 3f, 3f),
                    reflectionProbe = ReflectionProbeParams(0.5f, 0.1f, isBox = true),
                ),
            )
        }

        val constrainedBudget = RenderMetadataOverlayBudget.resolve(deviceTier = DeviceTier.CONSTRAINED)
        val plan = RenderMetadataOverlayCollector.collect(
            scene = scene,
            cameraPos = Vec3.ZERO,
            cameraForward = Vec3(1f, 0f, 0f),
            effectiveMask = RenderMetadataOverlay.GEOMETRY_3D_MASK,
            maxRangeMeters = 64f,
            avatarPoseProvider = { pose },
            budget = constrainedBudget,
        )

        assertTrue(plan.collectedObjectCount <= constrainedBudget.maxObjects)
        assertTrue(plan.collectedNormalNeedleCount <= constrainedBudget.maxTotalNormalNeedles)
        assertTrue(plan.collectedAvatarCount <= constrainedBudget.maxAvatars)
        assertTrue(plan.collectedLightCount <= constrainedBudget.maxLights)
        assertTrue(plan.collectedProbeCount <= constrainedBudget.maxProbes)
    }

    @Test
    fun sharedPlanCacheSkipsStationaryFramesAndInvalidatesOnInputChanges() {
        val cache = RenderMetadataOverlayPlanCache()
        var collectCount = 0
        fun dummyCollect(sig: Long): RenderMetadataOverlayFramePlan {
            collectCount++
            return RenderMetadataOverlayFramePlan(
                batches = emptyList(),
                signature = sig,
                totalSegmentCount = 0,
                collectedObjectCount = 0,
                collectedNormalNeedleCount = 0,
                collectedAvatarCount = 0,
                collectedLightCount = 0,
                collectedProbeCount = 0,
            )
        }

        val mask = RenderMetadataOverlay.BOUNDING_BOXES.bit
        val standard = RenderMetadataOverlayBudget.STANDARD
        val constrained = RenderMetadataOverlayBudget.CONSTRAINED

        val p1 = cache.resolve(
            nowNanos = 1_000_000_000L,
            sceneVersion = 10L,
            effectiveMask = mask,
            cameraPos = Vec3(10f, 10f, 10f),
            effectiveRangeMeters = 48f,
            budget = standard,
        ) { dummyCollect(1L) }
        assertEquals(1, collectCount)

        // Stationary camera & scene even 10 seconds later must NOT re-collect.
        val p2 = cache.resolve(
            nowNanos = 11_000_000_000L,
            sceneVersion = 10L,
            effectiveMask = mask,
            cameraPos = Vec3(10.01f, 10f, 10f), // within 0.05m epsilon
            effectiveRangeMeters = 48f,
            budget = standard,
        ) { dummyCollect(2L) }
        assertSame(p1, p2)
        assertEquals(1, collectCount)

        // Budget change invalidates immediately.
        val _ = cache.resolve(
            nowNanos = 11_001_000_000L,
            sceneVersion = 10L,
            effectiveMask = mask,
            cameraPos = Vec3(10.01f, 10f, 10f),
            effectiveRangeMeters = 48f,
            budget = constrained,
        ) { dummyCollect(3L) }
        assertEquals(2, collectCount)

        // Range change invalidates immediately.
        val _ = cache.resolve(
            nowNanos = 11_002_000_000L,
            sceneVersion = 10L,
            effectiveMask = mask,
            cameraPos = Vec3(10.01f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(4L) }
        assertEquals(3, collectCount)

        // Mask change invalidates immediately.
        val _ = cache.resolve(
            nowNanos = 11_003_000_000L,
            sceneVersion = 10L,
            effectiveMask = RenderMetadataOverlay.LIGHTS.bit,
            cameraPos = Vec3(10.01f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(5L) }
        assertEquals(4, collectCount)

        // Scene version change triggers once staticRefreshIntervalNanos has elapsed.
        val _ = cache.resolve(
            nowNanos = 11_050_000_000L, // < 250ms constrained static interval
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.LIGHTS.bit,
            cameraPos = Vec3(10.01f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(6L) }
        assertEquals(4, collectCount)

        val _ = cache.resolve(
            nowNanos = 11_300_000_000L, // >= 250ms constrained static interval
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.LIGHTS.bit,
            cameraPos = Vec3(10.01f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(7L) }
        assertEquals(5, collectCount)

        // Camera move beyond epsilon triggers once staticRefreshIntervalNanos has elapsed.
        val _ = cache.resolve(
            nowNanos = 11_600_000_000L,
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.LIGHTS.bit,
            cameraPos = Vec3(10.5f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(8L) }
        assertEquals(6, collectCount)

        // Animated rig overlay respects constrained animated interval (66ms vs 33ms standard).
        val _ = cache.resolve(
            nowNanos = 12_000_000_000L,
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.AVATAR_JOINTS.bit,
            cameraPos = Vec3(10.5f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(9L) }
        assertEquals(7, collectCount)

        // At +40ms (< 66ms constrained animated interval), must reuse cached plan.
        val _ = cache.resolve(
            nowNanos = 12_040_000_000L,
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.AVATAR_JOINTS.bit,
            cameraPos = Vec3(10.5f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(10L) }
        assertEquals(7, collectCount)

        // At +70ms (>= 66ms constrained animated interval), refreshes.
        val _ = cache.resolve(
            nowNanos = 12_070_000_000L,
            sceneVersion = 11L,
            effectiveMask = RenderMetadataOverlay.AVATAR_JOINTS.bit,
            cameraPos = Vec3(10.5f, 10f, 10f),
            effectiveRangeMeters = 32f,
            budget = constrained,
        ) { dummyCollect(11L) }
        assertEquals(8, collectCount)

        // Both Filament and GLES renderers share RenderMetadataOverlayPlanCache.
        withSession { session ->
            val filamentRenderer = FilamentRenderMetadataOverlayRenderer(session)
            val glesRenderer = GlesRenderMetadataOverlayRenderer(session)
            assertNotNull(filamentRenderer.planCache)
            assertNotNull(glesRenderer.planCache)
        }
    }

    @Test
    fun avatarJointsCollectionSizesInitialSegmentBufferWithoutReallocationFor1To12Avatars() {
        assertEquals(531, RenderMetadataOverlayCollector.AVATAR_JOINT_SEGMENTS_PER_AVATAR)
        val pose = AvatarRig.computePose(1.8f)

        for (avatarCount in 1..12) {
            val scene = SceneStore()
            for (i in 1..avatarCount) {
                scene.putForTest(
                    SimObject(
                        localId = i.toLong(),
                        fullId = UUID(0L, i.toLong()),
                        pcode = PCode.AVATAR,
                        position = Vec3(i * 1.5f, 0f, 0f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                    ),
                )
            }
            val plan = RenderMetadataOverlayCollector.collect(
                scene = scene,
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                effectiveMask = RenderMetadataOverlay.AVATAR_JOINTS.bit,
                maxRangeMeters = 64f,
                avatarPoseProvider = { pose },
                maxAvatars = 12,
            )
            assertEquals(avatarCount, plan.collectedAvatarCount)
            assertEquals(1, plan.batches.size)
            assertEquals(avatarCount * 531, plan.batches[0].segmentCount)
            assertEquals(
                "Expected zero SegmentBuffer reallocations for $avatarCount avatar(s)",
                0,
                RenderMetadataOverlayCollector.lastAvatarJointBufferReallocations,
            )
        }
    }

    @Test
    fun glesRendererReusesScratchBufferAndUsesBufferSubDataUntilGrowthAndResetsOnClearOrContextLoss() = withSession { session ->
        val glOps = RecordingGlesOverlayBufferOps()
        val renderer = GlesRenderMetadataOverlayRenderer(session, glOps = glOps)

        // 1. Initial upload allocates VBO and direct scratch buffer once.
        val plan10 = syntheticPlan(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 10, signature = 1L)
        renderer.uploadPlan(plan10)
        val expectedBytes10 = 10 * 2 * GlesRenderMetadataOverlayRenderer.VERTEX_STRIDE_BYTES
        assertEquals(1, glOps.genBufferCalls)
        assertEquals(1, glOps.bufferDataCalls)
        assertEquals(0, glOps.bufferSubDataCalls)
        assertEquals(expectedBytes10, renderer.currentVboCapacityBytes)
        assertEquals(expectedBytes10, renderer.currentScratchCapacityBytes)
        assertEquals(expectedBytes10.toLong(), renderer.estimatedGeometryBytes)
        val initialScratch = renderer.currentScratchByteBuffer
        assertNotNull(initialScratch)

        // 2. Steady-state upload within capacity reuses scratch ByteBuffer and calls glBufferSubData.
        val plan8 = syntheticPlan(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 8, signature = 2L)
        renderer.uploadPlan(plan8)
        assertEquals(1, glOps.genBufferCalls)
        assertEquals(1, glOps.bufferDataCalls)
        assertEquals(1, glOps.bufferSubDataCalls)
        assertEquals(8 * 2 * GlesRenderMetadataOverlayRenderer.VERTEX_STRIDE_BYTES, glOps.lastSubDataSizeBytes)
        assertSame(initialScratch, renderer.currentScratchByteBuffer)

        // 3. Overflow grows VBO & scratch geometrically (2x) and uploads via glBufferSubData.
        val plan15 = syntheticPlan(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 15, signature = 3L)
        renderer.uploadPlan(plan15)
        assertEquals(1, glOps.genBufferCalls)
        assertEquals(2, glOps.bufferDataCalls)
        assertEquals(2, glOps.bufferSubDataCalls)
        assertEquals(expectedBytes10 * 2, renderer.currentVboCapacityBytes)
        assertEquals(expectedBytes10 * 2, renderer.currentScratchCapacityBytes)
        assertEquals((expectedBytes10 * 2).toLong(), renderer.estimatedGeometryBytes)
        val grownScratch = renderer.currentScratchByteBuffer
        assertNotNull(grownScratch)
        assertNotSame(initialScratch, grownScratch)

        // 4. Subsequent upload within grown capacity uses glBufferSubData with zero glBufferData calls.
        val plan18 = syntheticPlan(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 18, signature = 4L)
        renderer.uploadPlan(plan18)
        assertEquals(2, glOps.bufferDataCalls)
        assertEquals(3, glOps.bufferSubDataCalls)
        assertSame(grownScratch, renderer.currentScratchByteBuffer)

        // 5. clearGpuResources() deletes VBO and releases scratch buffer + capacities immediately.
        renderer.clearGpuResources()
        assertEquals(1, glOps.deleteBufferCalls)
        assertEquals(0, renderer.currentVboCapacityBytes)
        assertEquals(0, renderer.currentScratchCapacityBytes)
        assertNull(renderer.currentScratchByteBuffer)
        assertEquals(0L, renderer.estimatedGeometryBytes)

        // 6. Re-upload then resetAfterContextLoss() resets capacities without calling glDeleteBuffers.
        renderer.uploadPlan(plan10)
        assertEquals(2, glOps.genBufferCalls)
        assertEquals(expectedBytes10, renderer.currentVboCapacityBytes)
        renderer.resetAfterContextLoss()
        assertEquals(1, glOps.deleteBufferCalls)
        assertEquals(0, renderer.currentVboCapacityBytes)
        assertEquals(0, renderer.currentScratchCapacityBytes)
        assertNull(renderer.currentScratchByteBuffer)
        assertEquals(0L, renderer.estimatedGeometryBytes)
    }

    @Test
    fun filamentSlotPoolReusesEntitiesAndBuffersViaDirectRingHandlesUshortThresholdAndReleasesToZero() {
        val ops = RecordingFilamentOverlaySlotOps()
        val pool = FilamentRenderMetadataOverlaySlotPool(ops)

        val maskBoth = RenderMetadataOverlay.BOUNDING_BOXES.bit or RenderMetadataOverlay.AVATAR_JOINTS.bit
        val jointsBuffers = ArrayList<ByteBuffer>()

        // 1. Run 6 animated ticks within capacity: entities/buffers created once, zero destructions,
        // and DirectVertexBufferRing rotates across 3 distinct direct ByteBuffer slots.
        for (tick in 0 until 6) {
            val plan = RenderMetadataOverlayFramePlan(
                batches = listOf(
                    syntheticBatch(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 12),
                    syntheticBatch(RenderMetadataOverlay.AVATAR_JOINTS, segmentCount = 531),
                ),
                signature = tick.toLong() + 1L,
                totalSegmentCount = 12 + 531,
                collectedObjectCount = 1,
                collectedNormalNeedleCount = 0,
                collectedAvatarCount = 1,
                collectedLightCount = 0,
                collectedProbeCount = 0,
            )
            pool.applyPlan(maskBoth, plan)
            jointsBuffers.add(ops.lastUploadedBufferFor(RenderMetadataOverlay.AVATAR_JOINTS)!!)
        }

        assertEquals(2, ops.createCount)
        assertEquals(0, ops.destroyCount)
        assertEquals(12, ops.uploadCount)
        assertEquals(2, pool.activeSlotCount)
        assertTrue(pool.estimatedGeometryBytes > 0L)

        // Verify 3-slot DirectVertexBufferRing rotation: ticks 0, 1, 2 are distinct; tick 3 reuses tick 0.
        assertNotSame(jointsBuffers[0], jointsBuffers[1])
        assertNotSame(jointsBuffers[1], jointsBuffers[2])
        assertNotSame(jointsBuffers[0], jointsBuffers[2])
        assertSame(jointsBuffers[0], jointsBuffers[3])
        assertSame(jointsBuffers[1], jointsBuffers[4])
        assertSame(jointsBuffers[2], jointsBuffers[5])

        val jointsSlotBeforeGrowth = pool.slotFor(RenderMetadataOverlay.AVATAR_JOINTS)!!
        assertFalse(jointsSlotBeforeGrowth.usesUintIndices)

        // 2. Crossing the 65,535-vertex USHORT threshold cleanly rebuilds only that slot with UINT indices.
        val overUshortSegments = 33_000 // 66,000 vertices > 65,535
        val bigPlan = RenderMetadataOverlayFramePlan(
            batches = listOf(
                syntheticBatch(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 12),
                syntheticBatch(RenderMetadataOverlay.AVATAR_JOINTS, segmentCount = overUshortSegments),
            ),
            signature = 100L,
            totalSegmentCount = 12 + overUshortSegments,
            collectedObjectCount = 1,
            collectedNormalNeedleCount = 0,
            collectedAvatarCount = 1,
            collectedLightCount = 0,
            collectedProbeCount = 0,
        )
        pool.applyPlan(maskBoth, bigPlan)
        assertEquals(3, ops.createCount)
        assertEquals(1, ops.destroyCount)
        val rebuiltSlot = pool.slotFor(RenderMetadataOverlay.AVATAR_JOINTS)!!
        assertTrue(rebuiltSlot.usesUintIndices)
        assertEquals(overUshortSegments * 2, rebuiltSlot.vertexCapacity)

        // 3. Toggling off BOUNDING_BOXES destroys only BOUNDING_BOXES slot.
        val jointsOnlyMask = RenderMetadataOverlay.AVATAR_JOINTS.bit
        val jointsOnlyPlan = syntheticPlan(RenderMetadataOverlay.AVATAR_JOINTS, segmentCount = 531, signature = 101L)
        pool.applyPlan(jointsOnlyMask, jointsOnlyPlan)
        assertEquals(2, ops.destroyCount)
        assertNull(pool.slotFor(RenderMetadataOverlay.BOUNDING_BOXES))
        assertNotNull(pool.slotFor(RenderMetadataOverlay.AVATAR_JOINTS))

        // 4. Empty plan while overlay stays enabled sets active vertex count to 0 without destroying slot.
        pool.applyPlan(jointsOnlyMask, RenderMetadataOverlayFramePlan.EMPTY)
        assertEquals(2, ops.destroyCount)
        assertEquals(0, pool.slotFor(RenderMetadataOverlay.AVATAR_JOINTS)!!.activeVertexCount)
        assertEquals(1, ops.setCountOnlyCalls)

        // 5. clear() destroys remaining slots, releases DirectVertexBufferRing, and zeroes GPU bytes.
        val retainedRing = pool.slotFor(RenderMetadataOverlay.AVATAR_JOINTS)!!.dataRing
        pool.clear()
        assertEquals(3, ops.destroyCount)
        assertEquals(0, pool.activeSlotCount)
        assertEquals(0L, pool.estimatedGeometryBytes)
        try {
            val _ = retainedRing.acquire()
            fail("Expected DirectVertexBufferRing to be released on clear()")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    private fun syntheticBatch(overlay: RenderMetadataOverlay, segmentCount: Int): RenderMetadataLineBatch {
        val endpoints = FloatArray(segmentCount * 6) { idx -> (idx % 17).toFloat() * 0.25f }
        return RenderMetadataLineBatch(
            overlay = overlay,
            color = RenderMetadataColorRgba(0.5f, 0.7f, 0.9f, 1.0f),
            endpoints = endpoints,
            segmentCount = segmentCount,
        )
    }

    private fun syntheticPlan(
        overlay: RenderMetadataOverlay,
        segmentCount: Int,
        signature: Long,
    ): RenderMetadataOverlayFramePlan = RenderMetadataOverlayFramePlan(
        batches = listOf(syntheticBatch(overlay, segmentCount)),
        signature = signature,
        totalSegmentCount = segmentCount,
        collectedObjectCount = 1,
        collectedNormalNeedleCount = 0,
        collectedAvatarCount = 0,
        collectedLightCount = 0,
        collectedProbeCount = 0,
    )

    private class RecordingGlesOverlayBufferOps : GlesOverlayBufferOps {
        private var nextId = 1
        var genBufferCalls: Int = 0
        var deleteBufferCalls: Int = 0
        var bufferDataCalls: Int = 0
        var bufferSubDataCalls: Int = 0
        var lastSubDataSizeBytes: Int = 0

        override fun genBuffer(): Int {
            genBufferCalls++
            return nextId++
        }

        override fun deleteBuffer(vbo: Int) {
            deleteBufferCalls++
        }

        override fun bindArrayBuffer(vbo: Int) = Unit

        override fun bufferData(sizeBytes: Int, data: Buffer?, usage: Int) {
            bufferDataCalls++
        }

        override fun bufferSubData(offsetBytes: Int, sizeBytes: Int, data: Buffer) {
            bufferSubDataCalls++
            lastSubDataSizeBytes = sizeBytes
        }
    }

    private class FakeFilamentSlot(
        val id: Int,
        val vertexCapacity: Int,
        val usesUintIndices: Boolean,
    ) {
        var lastBuffer: ByteBuffer? = null
        var lastActiveVertices: Int = 0
    }

    private class RecordingFilamentOverlaySlotOps : FilamentOverlaySlotOps<FakeFilamentSlot> {
        private var nextId = 1
        private val createdByOrder = ArrayList<FakeFilamentSlot>()
        var createCount: Int = 0
        var destroyCount: Int = 0
        var uploadCount: Int = 0
        var setCountOnlyCalls: Int = 0
        private var lastOverlayForUpload: ByteBuffer? = null

        override fun createSlot(
            vertexCapacity: Int,
            usesUintIndices: Boolean,
            color: RenderMetadataColorRgba,
        ): FakeFilamentSlot {
            createCount++
            return FakeFilamentSlot(nextId++, vertexCapacity, usesUintIndices).also {
                createdByOrder.add(it)
            }
        }

        override fun uploadVerticesAndSetCount(
            slot: FakeFilamentSlot,
            vertexData: ByteBuffer,
            activeVertexCount: Int,
        ) {
            uploadCount++
            slot.lastBuffer = vertexData
            slot.lastActiveVertices = activeVertexCount
            lastOverlayForUpload = vertexData
        }

        override fun setActiveVertexCount(
            slot: FakeFilamentSlot,
            activeVertexCount: Int,
        ) {
            setCountOnlyCalls++
            slot.lastActiveVertices = activeVertexCount
        }

        override fun destroySlot(slot: FakeFilamentSlot) {
            destroyCount++
        }

        fun lastUploadedBufferFor(overlay: RenderMetadataOverlay): ByteBuffer? {
            // In our test, AVATAR_JOINTS is always the 2nd created slot (index 1) and last uploaded batch.
            return if (overlay == RenderMetadataOverlay.AVATAR_JOINTS) {
                lastOverlayForUpload
            } else {
                createdByOrder.firstOrNull()?.lastBuffer
            }
        }
    }
}
