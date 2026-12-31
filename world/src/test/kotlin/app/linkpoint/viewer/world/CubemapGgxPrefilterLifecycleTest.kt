package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CubemapGgxPrefilterLifecycleTest {
    private data class FakePrefilterResources(
        val id: String,
        val quadEntity: Int,
    )

    private data class FakeMaterial(
        val name: String,
        val nativeHandle: Long,
        val defaultInstanceHandle: Long,
    )

    private data class FakeMaterialInstance(
        val name: String,
        val nativeHandle: Long,
        val material: FakeMaterial,
    )

    @Test
    fun deferredQueueKeepsResourcesAliveUntilOnFrameCompleted() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("face0")
        queue.enqueueRenderTarget("face1")
        queue.enqueueMaterialInstance("face0-mi")
        queue.enqueueMaterialInstance("face1-mi")

        assertTrue("Resources must stay alive while frame is still active", destroyedEvents.isEmpty())
        assertEquals(2, queue.pendingRenderTargetCount)
        assertEquals(2, queue.pendingMaterialInstanceCount)

        queue.onFrameCompleted()

        assertEquals(
            listOf("rt:face0", "rt:face1", "mi:face0-mi", "mi:face1-mi"),
            destroyedEvents,
        )
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
    }

    @Test
    fun onFrameCompletedIsIdempotentAcrossSubsequentFrames() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("mip0-face0")
        queue.enqueueMaterialInstance("mip0-mi0")
        queue.onFrameCompleted()
        queue.onFrameCompleted()

        assertEquals(listOf("rt:mip0-face0", "mi:mip0-mi0"), destroyedEvents)
    }

    @Test
    fun flushAllDrainsQueuedHandlesDuringTeardown() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("pending-rt")
        queue.enqueueMaterialInstance("pending-mi")

        queue.flushAll()

        assertEquals(listOf("rt:pending-rt", "mi:pending-mi"), destroyedEvents)
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
    }

    @Test
    fun renderTargetOnlyQueueDefersFaceAndReadbackTargetsAcrossFramesUntilPostFrameRetirement() {
        val destroyedTargets = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, Unit>(
            destroyRenderTarget = { destroyedTargets += it },
            destroyMaterialInstance = {},
        )

        queue.enqueueRenderTarget("probe-face-0")
        queue.enqueueRenderTarget("sh-readback-face-0")
        queue.enqueueRenderTarget("sh-readback-face-1")

        assertTrue("Submitted face and SH readback targets must remain alive until endFrame", destroyedTargets.isEmpty())
        assertEquals(3, queue.pendingRenderTargetCount)

        queue.onFrameCompleted()

        assertEquals(
            listOf("probe-face-0", "sh-readback-face-0", "sh-readback-face-1"),
            destroyedTargets,
        )
        assertEquals(0, queue.pendingRenderTargetCount)

        // Next frame enqueues and flushes cleanly during teardown.
        queue.enqueueRenderTarget("probe-face-1")
        assertEquals(1, queue.pendingRenderTargetCount)
        queue.flushAll()
        assertEquals(
            listOf("probe-face-0", "sh-readback-face-0", "sh-readback-face-1", "probe-face-1"),
            destroyedTargets,
        )
        assertEquals(0, queue.pendingRenderTargetCount)
    }

    @Test
    fun prefilterResourceLifecycleDefersRetiredResourcesUntilOnFrameCompletedAndHandlesSameFrameReallocation() {
        val destroyed = mutableListOf<String>()
        val lifecycle = PrefilterResourceLifecycle<FakePrefilterResources>()
        val resA = FakePrefilterResources(id = "res-a", quadEntity = 101)
        val resB = FakePrefilterResources(id = "res-b", quadEntity = 102)

        lifecycle.setLive(resA)
        assertEquals(1, lifecycle.residentCount)
        assertEquals(0, lifecycle.retiredCount)

        // Simulate device-tier downgrade calling releaseResources() mid-frame.
        lifecycle.retireLive()
        assertNull("retireLive must detach live resources immediately", lifecycle.live)
        assertEquals(1, lifecycle.retiredCount)
        assertEquals(1, lifecycle.residentCount)
        assertTrue("Retired PrefilterResources must not be destroyed before onFrameCompleted", destroyed.isEmpty())

        // Idempotent second releaseResources() call does not duplicate queued entries.
        lifecycle.retireLive()
        assertEquals(1, lifecycle.retiredCount)

        // Simulate device-tier upgrade within the same frame allocating fresh PrefilterResources.
        lifecycle.setLive(resB)
        assertEquals(resB, lifecycle.live)
        assertEquals(1, lifecycle.retiredCount)
        assertEquals(2, lifecycle.residentCount)

        // Post-frame completion destroys only the retired instance while keeping the fresh one live.
        lifecycle.drainRetired { destroyed += it.id }
        assertEquals(listOf("res-a"), destroyed)
        assertEquals(resB, lifecycle.live)
        assertEquals(0, lifecycle.retiredCount)
        assertEquals(1, lifecycle.residentCount)

        // Second post-frame call is a no-op.
        lifecycle.drainRetired { destroyed += it.id }
        assertEquals(listOf("res-a"), destroyed)
    }

    @Test
    fun destroyAllFlushesBothLiveAndQueuedRetiredPrefilterResources() {
        val destroyed = mutableListOf<String>()
        val lifecycle = PrefilterResourceLifecycle<FakePrefilterResources>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyed += "rt:$it" },
            destroyMaterialInstance = { destroyed += "mi:$it" },
        )
        val resOld = FakePrefilterResources(id = "res-old", quadEntity = 201)
        val resLive = FakePrefilterResources(id = "res-live", quadEntity = 202)

        lifecycle.setLive(resOld)
        lifecycle.retireLive()
        lifecycle.setLive(resLive)
        queue.enqueueRenderTarget("mip2-face0")
        queue.enqueueMaterialInstance("mip2-mi0")

        lifecycle.destroyAll { destroyed += "res:${it.id}" }
        queue.flushAll()

        assertNull(lifecycle.live)
        assertEquals(0, lifecycle.retiredCount)
        assertEquals(0, lifecycle.residentCount)
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
        assertEquals(
            listOf("res:res-live", "res:res-old", "rt:mip2-face0", "mi:mip2-mi0"),
            destroyed,
        )
    }

    @Test
    fun collectPrefilterActiveMaterialHandlesPinsRetiredMaterialUntilDeferredResourcesDrain() {
        val prefilterMat = FakeMaterial(
            name = "probe_ggx_prefilter",
            nativeHandle = 0x1000L,
            defaultInstanceHandle = 0x1001L,
        )
        val defaultMi = FakeMaterialInstance(
            name = "probe_ggx_prefilter.default",
            nativeHandle = prefilterMat.defaultInstanceHandle,
            material = prefilterMat,
        )
        val faceMi = FakeMaterialInstance(
            name = "probe_ggx_prefilter.face0",
            nativeHandle = 0x1002L,
            material = prefilterMat,
        )

        val lifecycle = PrefilterResourceLifecycle<FakePrefilterResources>()
        val deferredQueue = PreViewPassDeferredResourceQueue<String, FakeMaterialInstance>(
            destroyRenderTarget = {},
            destroyMaterialInstance = {},
        )
        val res = FakePrefilterResources(id = "res-1", quadEntity = 301)
        lifecycle.setLive(res)
        // Simulate releaseResources() detaching PrefilterResources and enqueuing submitted face MI.
        lifecycle.retireLive()
        deferredQueue.enqueueMaterialInstance(faceMi)

        val retiredMaterials = mutableListOf(prefilterMat)
        val destroyedMaterials = mutableListOf<String>()
        val quadBindings = mapOf(301 to defaultMi)

        fun runReclaim(): Int {
            val activeHandles = HashSet<Long>()
            collectPrefilterActiveMaterialHandles(
                resourceLifecycle = lifecycle,
                activeSessionMaterialInstances = emptyList(),
                activeSessionDefaultInstanceHandles = emptyList(),
                deferredQueue = deferredQueue,
                out = activeHandles,
                quadEntityOf = { it.quadEntity },
                instanceOf = { ent -> if (ent in quadBindings) ent else 0 },
                primitiveCountOf = { 1 },
                materialInstanceAt = { ri, _ -> quadBindings[ri] },
                materialNativeObjectOf = { it.nativeHandle },
                defaultInstanceNativeObjectOf = { it.material.defaultInstanceHandle },
            )
            return MaterialRetirementLogic.reclaimUnusedMaterials(
                retiredMaterials = retiredMaterials,
                activeNativeObjects = activeHandles,
                liveAndRetiredInstances = emptyList<FakeMaterialInstance>(),
                materialNativeObjectOf = { it.nativeHandle },
                defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
                instanceNativeObjectOf = { it.nativeHandle },
                materialOfInstance = { it.material },
                onDestroy = { mat ->
                    destroyedMaterials += mat.name
                    true
                },
            )
        }

        // While retired PrefilterResources and deferred faceMi are pending, material stays pinned.
        assertEquals(0, runReclaim())
        assertEquals(1, retiredMaterials.size)
        assertTrue(destroyedMaterials.isEmpty())

        // Even if retired PrefilterResources drained first, pending deferred faceMi still pins the material.
        lifecycle.drainRetired {}
        assertEquals(0, runReclaim())
        assertEquals(1, retiredMaterials.size)
        assertTrue(destroyedMaterials.isEmpty())

        // Once deferredResources drains onFrameCompleted(), the retired material is safely reclaimed.
        deferredQueue.onFrameCompleted()
        assertEquals(1, runReclaim())
        assertTrue(retiredMaterials.isEmpty())
        assertEquals(listOf("probe_ggx_prefilter"), destroyedMaterials)
    }

    @Test
    fun stoppedTrimFlushesDeferredPrefilterResourcesStrictlyAfterBoundedFlushAndRetainsOnTimeout() {
        val events = mutableListOf<String>()
        val lifecycle = PrefilterResourceLifecycle<FakePrefilterResources>()
        val deferredQueue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { events += "rt:$it" },
            destroyMaterialInstance = { events += "mi:$it" },
        )
        lifecycle.setLive(FakePrefilterResources(id = "stopped-res", quadEntity = 401))
        lifecycle.retireLive()
        deferredQueue.enqueueRenderTarget("stopped-rt")
        deferredQueue.enqueueMaterialInstance("stopped-mi")

        val timedOut = flushStoppedTrimTexturesBounded(
            timeoutNanos = WORLD_STOPPED_TRIM_FLUSH_TIMEOUT_NS,
            flushAndWait = {
                events += "flushAndWait:timeout"
                false
            },
            flushAllTextures = {
                events += "flushTextures"
                lifecycle.drainRetired { events += "res:${it.id}" }
                deferredQueue.onFrameCompleted()
            },
            onTimeout = { events += "onTimeout" },
        )
        assertFalse(timedOut)
        assertEquals(1, lifecycle.retiredCount)
        assertEquals(1, deferredQueue.pendingRenderTargetCount)
        assertEquals(1, deferredQueue.pendingMaterialInstanceCount)
        assertEquals(listOf("flushAndWait:timeout", "onTimeout"), events)

        events.clear()
        val flushed = flushStoppedTrimTexturesBounded(
            timeoutNanos = WORLD_STOPPED_TRIM_FLUSH_TIMEOUT_NS,
            flushAndWait = {
                events += "flushAndWait:ok"
                true
            },
            flushAllTextures = {
                events += "flushTextures"
                lifecycle.drainRetired { events += "res:${it.id}" }
                deferredQueue.onFrameCompleted()
            },
            onTimeout = { events += "onTimeout" },
        )
        assertTrue(flushed)
        assertEquals(0, lifecycle.retiredCount)
        assertEquals(0, deferredQueue.pendingRenderTargetCount)
        assertEquals(0, deferredQueue.pendingMaterialInstanceCount)
        assertEquals(
            listOf("flushAndWait:ok", "flushTextures", "res:stopped-res", "rt:stopped-rt", "mi:stopped-mi"),
            events,
        )
    }

    @Test
    fun aggressiveOffscreenPassTeardownReleasesLocalProbeTargetsBeforeDeferringPrefilterResources() {
        val events = mutableListOf<String>()
        val lifecycle = PrefilterResourceLifecycle<FakePrefilterResources>()
        val deferredQueue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { events += "destroy-rt:$it" },
            destroyMaterialInstance = { events += "destroy-mi:$it" },
        )
        lifecycle.setLive(FakePrefilterResources(id = "prefilter-res", quadEntity = 501))

        // Normal (non-aggressive) trim does not invoke runAggressiveOffscreenPassTeardown,
        // keeping live PrefilterResources active so LocalProbeCapturePass prefiltering continues.
        assertEquals(1, lifecycle.residentCount)
        assertEquals(0, lifecycle.retiredCount)
        assertTrue(events.isEmpty())

        // Aggressive trim runs local probe target release before retiring prefilter resources,
        // deferring GPU destruction until onFrameCompleted() or post-flushAndWait().
        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = {},
            unbindAndReleaseRefraction = {},
            unbindPlanarMirror = {},
            releasePlanarMirrorTarget = {},
            hasActiveLocalProbe = true,
            restoreOutdoorReflections = { events += "restore-outdoor" },
            hasAllocatedLocalProbeTargets = true,
            releaseLocalProbeTargets = { events += "release-local-probe-targets" },
            releaseCubemapGgxPrefilter = {
                events += "release-prefilter"
                deferredQueue.enqueueRenderTarget("active-face-rt")
                deferredQueue.enqueueMaterialInstance("active-face-mi")
                lifecycle.retireLive()
            },
        )

        assertEquals(
            listOf("restore-outdoor", "release-local-probe-targets", "release-prefilter"),
            events,
        )
        assertNull("PrefilterResources must be detached during aggressive trim", lifecycle.live)
        assertEquals(1, lifecycle.retiredCount)
        assertEquals(1, deferredQueue.pendingRenderTargetCount)
        assertEquals(1, deferredQueue.pendingMaterialInstanceCount)

        // Post-frame completion destroys retired PrefilterResources and deferred handles in order.
        lifecycle.drainRetired { events += "destroy-res:${it.id}" }
        deferredQueue.onFrameCompleted()

        assertEquals(
            listOf(
                "restore-outdoor",
                "release-local-probe-targets",
                "release-prefilter",
                "destroy-res:prefilter-res",
                "destroy-rt:active-face-rt",
                "destroy-mi:active-face-mi",
            ),
            events,
        )
        assertEquals(0, lifecycle.residentCount)
    }
}
