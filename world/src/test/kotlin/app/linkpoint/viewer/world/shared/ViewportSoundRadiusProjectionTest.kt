package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.ObjectSound
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundFlags
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ViewportSoundRadiusProjectionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val camera = CameraPose(
        eye = Vec3(0f, -35f, 5f),
        center = Vec3(0f, 0f, 2f),
        up = Vec3(0f, 0f, 1f),
    )

    @Test
    fun projectSoundRadiusBoundsEmitsOuterCutoffAndInnerFadeCubeEdges() {
        val bounds = ViewportGizmoProjector.projectSoundRadiusBounds(
            localId = 42L,
            centerWorld = Vec3(0f, 0f, 2f),
            radiusMeters = 5f,
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
        )
        assertNotNull(bounds)
        val projected = bounds!!
        assertEquals(42L, projected.localId)
        assertEquals(Vec3(0f, 0f, 2f), projected.centerWorld)
        assertEquals(5f, projected.radiusMeters, 1e-4f)
        assertEquals("A cube has 12 outer edges", 12, projected.outerCubeEdges.size)
        assertEquals("A cube has 12 inner fade-start edges", 12, projected.innerFadeCubeEdges.size)
        assertNotNull(projected.labelScreenX)
        assertNotNull(projected.labelScreenY)
    }

    @Test
    fun projectSoundRadiusBoundsReturnsNullForNonPositiveOrNonFiniteRadius() {
        assertNull(
            ViewportGizmoProjector.projectSoundRadiusBounds(
                localId = 1L,
                centerWorld = Vec3(0f, 0f, 2f),
                radiusMeters = 0f,
                pose = camera,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 256f,
                width = 1080,
                height = 1920,
            ),
        )
        assertNull(
            ViewportGizmoProjector.projectSoundRadiusBounds(
                localId = 1L,
                centerWorld = Vec3(0f, 0f, 2f),
                radiusMeters = -4f,
                pose = camera,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 256f,
                width = 1080,
                height = 1920,
            ),
        )
        assertNull(
            ViewportGizmoProjector.projectSoundRadiusBounds(
                localId = 1L,
                centerWorld = Vec3(0f, 0f, 2f),
                radiusMeters = Float.NaN,
                pose = camera,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 256f,
                width = 1080,
                height = 1920,
            ),
        )
    }

    @Test
    fun controllerProjectsSoundRadiusFromSimObjectAndLivePreviewOverride() {
        val scene = SceneStore()
        val soundId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        scene.putForTest(
            SimObject(
                localId = 77L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                sound = ObjectSound(
                    soundId = soundId,
                    gain = 0.65f,
                    flags = SoundFlags.LOOP,
                    radius = 6f,
                ),
            ),
        )

        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { null },
        )

        // Disabled by default when showSoundRadius = false and no preview override.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(77L),
                showSoundRadius = false,
            ),
        )
        controller.updateFrame(
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        assertTrue(controller.gizmoState.value.soundRadiusBounds.isEmpty())

        // Enabling showSoundRadius projects the prim's SimObject.sound radius.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(77L),
                showSoundRadius = true,
            ),
        )
        controller.updateFrame(
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 2_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        val fromPrim = controller.gizmoState.value.soundRadiusBounds.single()
        assertEquals(6f, fromPrim.radiusMeters, 1e-4f)
        assertEquals(12, fromPrim.outerCubeEdges.size)
        assertEquals(12, fromPrim.innerFadeCubeEdges.size)

        // Live slider override projects even when showSoundRadius toggle is false.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(77L),
                showSoundRadius = false,
                soundRadiusPreviewOverride = SoundRadiusPreviewOverride(
                    localId = 77L,
                    radiusMeters = 9f,
                ),
            ),
        )
        controller.updateFrame(
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 3_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
        val fromOverride = controller.gizmoState.value.soundRadiusBounds.single()
        assertEquals(9f, fromOverride.radiusMeters, 1e-4f)
        assertTrue(fromOverride.outerCubeEdges.isNotEmpty())
        assertTrue(fromOverride.innerFadeCubeEdges.isNotEmpty())
    }
}
