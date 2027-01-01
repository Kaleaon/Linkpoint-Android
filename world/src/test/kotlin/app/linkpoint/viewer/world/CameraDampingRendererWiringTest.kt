package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.TerrainPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.PI

/**
 * Verifies [BaseWorldRenderEngine.terrainHeightSampler] caching and bilinear heightmap sampling,
 * along with third-person camera damping, terrain-clearance clamping, and region-handoff damping
 * reset through [BaseWorldRenderEngine.cameraRig].
 */
class CameraDampingRendererWiringTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val engineHarness = BaseWorldRenderEngineTest()

    @Test
    fun baseRendererCachesZeroAllocationBilinearHeightmapSampler() {
        engineHarness.withEngine { engine, session ->
            val heights = FloatArray(16 * 16) { idx ->
                val x = idx % 16
                val y = idx / 16
                10f + x.toFloat() + 2f * y.toFloat()
            }
            session.heightmap.put(TerrainPatch(x = 0, y = 0, heights = heights))

            val firstSamplerRef = engine.terrainHeightSampler
            val secondSamplerRef = engine.terrainHeightSampler
            assertSame(
                "BaseWorldRenderEngine.terrainHeightSampler must return a cached lambda instance without per-frame allocation",
                firstSamplerRef,
                secondSamplerRef,
            )

            val expectedBilinear = session.heightmap.sampleBilinear(3.5f, 4.25f)
            val sampled = engine.terrainHeightSampler(3.5f, 4.25f)
            assertEquals(10f + 3.5f + 2f * 4.25f, expectedBilinear!!, 1e-4f)
            assertEquals(
                "terrainHeightSampler must delegate to session.heightmap.sampleBilinear",
                expectedBilinear,
                sampled!!,
                1e-4f,
            )
            assertNull(
                "terrainHeightSampler must return null for unloaded terrain patches",
                engine.terrainHeightSampler(40f, 40f),
            )
        }
    }

    @Test
    fun cameraRigDampsThirdPersonMotionClampsAboveBilinearTerrainAndResetsOnRegionHandoff() {
        engineHarness.withEngine { engine, session ->
            val terrainElevation = 28f
            val heights = FloatArray(16 * 16) { terrainElevation }
            session.heightmap.put(TerrainPatch(x = 0, y = 0, heights = heights))

            val rig = engine.cameraRig
            assertEquals(CameraMode.ORBIT, rig.mode)
            rig.yaw = 0f
            rig.pitch = 0.6f
            rig.distance = 6f

            val avatarPos = Vec3(8f, 8f, 27f)
            val eyeHeight = 1.62f

            val initialPose = rig.resolveMono(
                avatarPos = avatarPos,
                avatarEyeHeight = eyeHeight,
                dtSeconds = 1f / 60f,
                terrainHeightAt = engine.terrainHeightSampler,
            )
            assertTrue(
                "Initial third-person camera eye (${initialPose.eye.z}) must stay clear of terrain ($terrainElevation)",
                initialPose.eye.z > terrainElevation,
            )

            // Move orbit target and confirm exponential damping does not snap instantaneously.
            rig.yaw = (PI / 2.0).toFloat()
            rig.distance = 9f
            val undampedTarget = rig.resolveMono(
                avatarPos = avatarPos,
                avatarEyeHeight = eyeHeight,
                terrainHeightAt = engine.terrainHeightSampler,
            )
            val dampedStep = rig.resolveMono(
                avatarPos = avatarPos,
                avatarEyeHeight = eyeHeight,
                dtSeconds = 1f / 60f,
                terrainHeightAt = engine.terrainHeightSampler,
            )
            val initialError = (undampedTarget.eye - initialPose.eye).length()
            val steppedError = (undampedTarget.eye - dampedStep.eye).length()
            assertTrue(
                "First damped frame must progress toward target without snapping (stepped=$steppedError, initial=$initialError)",
                steppedError > 0.1f && steppedError < initialError,
            )
            assertTrue(
                "Damped camera eye (${dampedStep.eye.z}) must remain above bilinear terrain ($terrainElevation)",
                dampedStep.eye.z > terrainElevation,
            )

            // Simulate region handoff by resetting motion damping; next resolveMono must snap to target.
            rig.resetMotionDamping()
            val postResetPose = rig.resolveMono(
                avatarPos = avatarPos,
                avatarEyeHeight = eyeHeight,
                dtSeconds = 1f / 60f,
                terrainHeightAt = engine.terrainHeightSampler,
            )
            val postResetError = (undampedTarget.eye - postResetPose.eye).length()
            assertTrue(
                "resetMotionDamping must clear prior damping state so region handoff snaps immediately (err=$postResetError)",
                postResetError < 1e-3f,
            )
        }
    }
}
