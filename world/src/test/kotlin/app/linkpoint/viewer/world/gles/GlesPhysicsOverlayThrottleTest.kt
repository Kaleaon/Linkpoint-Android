package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.PhysicsOverlayCollector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM unit and regression tests for [GlesPhysicsOverlayPlanCache] verifying 120 ms throttling,
 * same-timestamp stereo eye reuse, static-scene skipping, `SceneStore.version` and camera
 * invalidation, non-monotonic timestamp handling, and reset behavior.
 */
class GlesPhysicsOverlayThrottleTest {

    @Test
    fun throttlesWithin120MsAndReusesPlanOnSameTimestampStereoEyePass() {
        val scene = populateScene(outOfRangeCount = 20, inRangeCount = 5)
        val cache = GlesPhysicsOverlayPlanCache()
        val leftEye = Vec3(200f, 200f, 25f)
        val rightEye = Vec3(200.065f, 200f, 25f) // 6.5 cm IPD shift > camera epsilon
        var collectCalls = 0

        fun resolve(nowNanos: Long, cameraPos: Vec3, range: Float = 24f) = cache.resolve(
            nowNanos = nowNanos,
            sceneVersion = scene.version,
            cameraPos = cameraPos,
            effectiveRangeMeters = range,
        ) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, cameraPos, range)
        }

        // Frame 1 left eye: initial collection populates cache.
        val t0 = 1_000_000_000L
        val first = resolve(t0, leftEye)
        assertTrue(first.refreshed)
        assertEquals(1, collectCalls)
        assertEquals(5, first.plan.targets.size)

        // Frame 1 right eye (same timestamp, IPD offset): reuses cached plan with zero collections.
        val stereoSecondEye = resolve(t0, rightEye)
        assertFalse(stereoSecondEye.refreshed)
        assertSame(first.plan, stereoSecondEye.plan)
        assertEquals(1, collectCalls)

        // Scene mutates and camera moves, but only 60 ms elapsed (< 120 ms): still throttled.
        scene.putForTest(
            SimObject(
                localId = 999L,
                fullId = UUID(0L, 999L),
                position = Vec3(202f, 200f, 25f),
            ),
        )
        val withinWindow = resolve(t0 + 60_000_000L, Vec3(201f, 200f, 25f))
        assertFalse(withinWindow.refreshed)
        assertSame(first.plan, withinWindow.plan)
        assertEquals(1, collectCalls)

        // Once 120 ms elapses with changed inputs, collection refreshes.
        val afterWindow = resolve(t0 + GlesPhysicsOverlayRenderer.REFRESH_INTERVAL_NANOS, Vec3(201f, 200f, 25f))
        assertTrue(afterWindow.refreshed)
        assertEquals(2, collectCalls)
        assertEquals(6, afterWindow.plan.targets.size)
    }

    @Test
    fun skipsCollectionWhenSceneAndCameraAreUnchangedEvenAfter120Ms() {
        val scene = populateScene(outOfRangeCount = 10, inRangeCount = 3)
        val cache = GlesPhysicsOverlayPlanCache()
        val cameraPos = Vec3(200f, 200f, 25f)
        var collectCalls = 0

        val t0 = 5_000_000_000L
        val first = cache.resolve(t0, scene.version, cameraPos, 24f) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, cameraPos, 24f)
        }
        assertTrue(first.refreshed)
        assertEquals(1, collectCalls)

        // 500 ms later with unchanged scene version and sub-epsilon camera jitter: zero collections.
        val jitteredCam = Vec3(cameraPos.x + 0.01f, cameraPos.y, cameraPos.z)
        val staticPass = cache.resolve(t0 + 500_000_000L, scene.version, jitteredCam, 24f) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, jitteredCam, 24f)
        }
        assertFalse(staticPass.refreshed)
        assertSame(first.plan, staticPass.plan)
        assertEquals(1, collectCalls)

        // Moving camera beyond epsilon after >= 120 ms refreshes.
        val movedCam = Vec3(cameraPos.x + 1.0f, cameraPos.y, cameraPos.z)
        val movedPass = cache.resolve(t0 + 620_000_000L, scene.version, movedCam, 24f) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, movedCam, 24f)
        }
        assertTrue(movedPass.refreshed)
        assertEquals(2, collectCalls)
    }

    @Test
    fun sceneVersionUpdateRangeChangeNonMonotonicClockAndResetInvalidateCache() {
        val scene = populateScene(outOfRangeCount = 10, inRangeCount = 2)
        val cache = GlesPhysicsOverlayPlanCache()
        val cameraPos = Vec3(200f, 200f, 25f)
        var collectCalls = 0

        fun resolve(nowNanos: Long, range: Float = 24f) = cache.resolve(
            nowNanos = nowNanos,
            sceneVersion = scene.version,
            cameraPos = cameraPos,
            effectiveRangeMeters = range,
        ) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, cameraPos, range)
        }

        val t0 = 10_000_000_000L
        assertTrue(resolve(t0).refreshed)
        assertEquals(1, collectCalls)

        // Range change refreshes immediately even within 120 ms.
        val rangeChanged = resolve(t0 + 16_000_000L, range = 36f)
        assertTrue(rangeChanged.refreshed)
        assertEquals(2, collectCalls)

        // Newly arrived physicsData increments SceneStore.version and refreshes after 120 ms.
        val updatedObj = scene.get(1L)!!.copy(
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        scene.putForTest(updatedObj)
        val versionChanged = resolve(t0 + 200_000_000L, range = 36f)
        assertTrue(versionChanged.refreshed)
        assertEquals(3, collectCalls)
        assertEquals(
            ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
            versionChanged.plan.targets.first { it.localId == 1L }.physicsShapeType,
        )

        // Non-monotonic timestamp (e.g. freeze-frame toggle where nowNanos < lastSyncNanos):
        // unchanged inputs still reuse cache; changed inputs trigger refresh.
        val nonMonoUnchanged = resolve(t0 - 1_000_000L, range = 36f)
        assertFalse(nonMonoUnchanged.refreshed)
        assertEquals(3, collectCalls)

        scene.putForTest(
            scene.get(2L)!!.copy(position = Vec3(cameraPos.x + 2f, cameraPos.y, cameraPos.z)),
        )
        val nonMonoChanged = resolve(t0 - 1_000_000L, range = 36f)
        assertTrue(nonMonoChanged.refreshed)
        assertEquals(4, collectCalls)

        // Reset (overlay disabled / GPU resources cleared / context lost) clears cachedPlan.
        cache.reset()
        assertNull(cache.cachedPlan)
        val afterReset = resolve(t0 - 1_000_000L, range = 36f)
        assertTrue(afterReset.refreshed)
        assertEquals(5, collectCalls)
    }

    @Test
    fun denseSceneCachedPassesPerformZeroCollections() {
        val scene = populateScene(outOfRangeCount = 5_000, inRangeCount = 50)
        val cache = GlesPhysicsOverlayPlanCache()
        val cameraPos = Vec3(200f, 200f, 25f)
        val range = 24f
        var collectCalls = 0

        val t0 = 1_000_000_000L
        val initial = cache.resolve(t0, scene.version, cameraPos, range) {
            collectCalls++
            PhysicsOverlayCollector.collect(scene, cameraPos, range)
        }
        assertTrue(initial.refreshed)
        assertEquals(50, initial.plan.targets.size)
        assertEquals(1, collectCalls)

        // Simulate 120 stereo viewport passes (60 frames x 2 eyes at 60 fps = 1 second) on a static scene.
        val cachedStartNs = System.nanoTime()
        for (frame in 0 until 60) {
            val frameNanos = t0 + frame * 16_666_667L
            val left = cache.resolve(frameNanos, scene.version, cameraPos, range) {
                collectCalls++
                PhysicsOverlayCollector.collect(scene, cameraPos, range)
            }
            val right = cache.resolve(frameNanos, scene.version, Vec3(cameraPos.x + 0.03f, cameraPos.y, cameraPos.z), range) {
                collectCalls++
                PhysicsOverlayCollector.collect(scene, cameraPos, range)
            }
            assertFalse(left.refreshed)
            assertFalse(right.refreshed)
            assertSame(initial.plan, left.plan)
            assertSame(initial.plan, right.plan)
        }
        val cachedElapsedNs = System.nanoTime() - cachedStartNs

        assertEquals("Cached passes must perform zero extra collections", 1, collectCalls)
        assertTrue("Expected 120 cached passes to complete quickly, took ${cachedElapsedNs / 1_000_000.0} ms", cachedElapsedNs < 100_000_000L)
    }

    private fun populateScene(outOfRangeCount: Int, inRangeCount: Int): SceneStore {
        val scene = SceneStore()
        val cameraPos = Vec3(200f, 200f, 25f)
        for (i in 0 until outOfRangeCount) {
            val localId = 100_000L + i
            val x = 5f + (i % 100) * 1.2f
            val y = 5f + (i / 100) * 1.2f
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    position = Vec3(x, y, 25f),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                ),
            )
        }
        for (i in 1..inRangeCount) {
            val localId = i.toLong()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    position = Vec3(cameraPos.x + (i * 0.4f), cameraPos.y, cameraPos.z),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM),
                ),
            )
        }
        return scene
    }
}
