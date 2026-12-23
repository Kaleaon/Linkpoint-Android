package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral tests verifying secondary PCF shadow state invalidation for
 * [LocalProbeCapturePass] (via [LocalProbeTextureLifecycle.invalidateForShadowChange] and
 * [LocalProbeCaptureScheduler]) and [PlanarMirrorPass] (via [FilamentRenderPolicy.shouldRedrawPlanarMirrorPass]).
 */
class SecondaryShadowInvalidationTest {

    private class FakeTexture(val id: Int) {
        var destroyCount: Int = 0
    }

    @Test
    fun `shadow toggle invalidates static probes, defers retirement safely, and triggers amortized recapture`() {
        val destroyed = mutableListOf<FakeTexture>()
        val queue = DeferredTextureDestroyQueue<FakeTexture>(
            frameDelay = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
            isAlive = { it.destroyCount == 0 },
            destroy = {
                it.destroyCount++
                destroyed += it
            },
        )
        val scheduler = LocalProbeCaptureScheduler<FakeTexture>(
            maxCachedStaticProbes = 4,
            prefilterMipLevels = 2,
        )

        // Populate a cached static probe (room 101) and an in-flight staging capture (room 102).
        val cachedStaticProbe = FakeTexture(101)
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            val action = scheduler.step(
                probeLocalId = 101L,
                isDynamic = false,
                structuralVersion = 1L,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
            )
            assertTrue(action is LocalProbeCaptureScheduler.StepAction.CaptureFace)
            val _ = scheduler.onFaceRendered(
                probeLocalId = 101L,
                faceIndex = face,
                promotedTexture = if (face == LocalProbeCaptureScheduler.FACE_COUNT - 1) cachedStaticProbe else null,
            )
        }
        assertEquals(cachedStaticProbe, scheduler.readyTextureFor(101L))
        assertEquals(1, scheduler.cachedCount)

        // Start capturing room 102 (in-flight staging cubemap).
        val firstFaceAction = scheduler.step(
            probeLocalId = 102L,
            isDynamic = false,
            structuralVersion = 1L,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = true,
        )
        assertTrue(firstFaceAction is LocalProbeCaptureScheduler.StepAction.CaptureFace)
        val _ = scheduler.onFaceRendered(probeLocalId = 102L, faceIndex = 0, promotedTexture = null)
        val stagingCubemap = FakeTexture(102)
        val prefilterSource = FakeTexture(103)
        val prefilterDestUnrendered = FakeTexture(104)

        val events = mutableListOf<String>()
        var boundProbe: FakeTexture? = cachedStaticProbe

        // Simulate LocalProbeCapturePass.setShadowingEnabled toggling shadow state:
        // 1. Detach bound probe before retiring cached textures.
        events += "detach"
        boundProbe = null
        // 2. Invalidate cached probes and staging while preserving depthTexture.
        LocalProbeTextureLifecycle.invalidateForShadowChange(
            staging = stagingCubemap,
            cached = scheduler.clearAll(),
            prefilterSource = prefilterSource,
            prefilterDest = prefilterDestUnrendered,
            prefilterDestRenderSubmitted = false,
            retire = {
                assertNull("Bound probe must be detached before deferred retirement", boundProbe)
                events += "retire:${it.id}"
                val _ = queue.enqueue(it)
            },
            destroyImmediately = {
                events += "destroyImmediately:${it.id}"
                val _ = queue.destroyImmediately(it)
            },
        )

        // Detach ran first, unrendered prefilterDest was destroyed immediately, and cached/staging/
        // prefilterSource textures are deferred (still alive for in-flight frames).
        assertEquals("detach", events.first())
        assertEquals(0, scheduler.cachedCount)
        assertNull(scheduler.readyTextureFor(101L))
        assertNull(scheduler.stagingProbeLocalId)
        assertEquals(1, prefilterDestUnrendered.destroyCount)
        assertEquals(0, cachedStaticProbe.destroyCount)
        assertEquals(0, stagingCubemap.destroyCount)
        assertEquals(0, prefilterSource.destroyCount)
        assertTrue(queue.isPendingDestroy(cachedStaticProbe))
        assertTrue(queue.isPendingDestroy(stagingCubemap))
        assertTrue(queue.isPendingDestroy(prefilterSource))

        // Next frame for the same static room 101 (unchanged structuralVersion = 1L) immediately
        // starts amortized recapture from face 0.
        val recaptureAction = scheduler.step(
            probeLocalId = 101L,
            isDynamic = false,
            structuralVersion = 1L,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = true,
        )
        assertTrue(recaptureAction is LocalProbeCaptureScheduler.StepAction.CaptureFace)
        val captureFace = recaptureAction as LocalProbeCaptureScheduler.StepAction.CaptureFace
        assertEquals(101L, captureFace.probeLocalId)
        assertEquals(0, captureFace.faceIndex)
        assertTrue(captureFace.isFirstFace)
        assertNull(captureFace.currentReadyTexture)

        // Deferred textures stay alive for 2 frames and are destroyed on frame 3.
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(3, queue.onFrameCompleted())
        assertEquals(1, cachedStaticProbe.destroyCount)
        assertEquals(1, stagingCubemap.destroyCount)
        assertEquals(1, prefilterSource.destroyCount)
    }

    @Test
    fun `shadow toggle defers prefilterDest when prefilter render was already submitted`() {
        val destroyed = mutableListOf<FakeTexture>()
        val queue = DeferredTextureDestroyQueue<FakeTexture>(
            frameDelay = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
            isAlive = { it.destroyCount == 0 },
            destroy = {
                it.destroyCount++
                destroyed += it
            },
        )
        val prefilterSource = FakeTexture(201)
        val prefilterDestRendered = FakeTexture(202)

        LocalProbeTextureLifecycle.invalidateForShadowChange(
            staging = null,
            cached = emptyList(),
            prefilterSource = prefilterSource,
            prefilterDest = prefilterDestRendered,
            prefilterDestRenderSubmitted = true,
            retire = { val _ = queue.enqueue(it) },
            destroyImmediately = { val _ = queue.destroyImmediately(it) },
        )

        assertEquals(0, prefilterSource.destroyCount)
        assertEquals(0, prefilterDestRendered.destroyCount)
        assertTrue(queue.isPendingDestroy(prefilterSource))
        assertTrue(queue.isPendingDestroy(prefilterDestRendered))
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(2, queue.onFrameCompleted())
        assertEquals(listOf(prefilterSource, prefilterDestRendered), destroyed)
    }

    @Test
    fun `marking planar mirror target dirty on shadow toggle forces redraw on stationary visible frame`() {
        val stationaryPose = CameraPose(
            eye = Vec3(128f, 124f, 26f),
            center = Vec3(128f, 130f, 26f),
            up = Vec3(0f, 0f, 1f),
        )
        var planarMirrorTargetValid = true

        // With a valid target and stationary camera, mirror pass reuses the cached reflection.
        assertFalse(
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = planarMirrorTargetValid,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousMirrorLocalId = 5001L,
                currentMirrorLocalId = 5001L,
                previousPose = stationaryPose,
                currentPose = stationaryPose,
                structuralVersionChanged = false,
                moderateLoad = false,
            ),
        )

        // Mirror shadow toggle marks the cached planar mirror target dirty.
        planarMirrorTargetValid = false

        // Next visible frame forces an immediate redraw even with identical camera pose and scene.
        assertTrue(
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = planarMirrorTargetValid,
                wasActivePreviousFrame = true,
                framesSinceLastRedraw = 0,
                previousMirrorLocalId = 5001L,
                currentMirrorLocalId = 5001L,
                previousPose = stationaryPose,
                currentPose = stationaryPose,
                structuralVersionChanged = false,
                moderateLoad = false,
            ),
        )
    }
}
