package app.linkpoint.viewer.world

import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.math.tan

/**
 * Unit tests for [ProjectorShadowPass]:
 * - Shadow pass skip policy under Battery Saver, low shadow detail, GPU overload, and missing projector.
 * - Reversed-Z light-space projection and occlusion math (an opaque wall between the spotlight and a
 *   far-side receiver shadows the far side while leaving the near side lit).
 * - Wiring contracts in [WorldRenderer] and [Materials] (suppressed Filament light entity, no
 *   read/write feedback loop, teardown ordering before texture destruction).
 */
class ProjectorShadowPassTest {

    private fun testProjector(
        origin: Vec3 = Vec3(0f, 0f, 2f),
        axis: Vec3 = Vec3(0f, 1f, 0f),
        right: Vec3 = Vec3(1f, 0f, 0f),
        up: Vec3 = Vec3(0f, 0f, 1f),
        fovRad: Float = Math.toRadians(60.0).toFloat(),
        aspect: Float = 1f,
        near: Float = 0.5f,
        far: Float = 20f,
    ): SpotProjector = SpotProjector(
        localId = 42L,
        texture = UUID(1L, 2L),
        origin = origin,
        axis = axis,
        right = right,
        up = up,
        tanHalfFov = tan(fovRad / 2f),
        aspect = aspect,
        near = near,
        far = far,
        range = far - near,
        focus = 0f,
        ambiance = 0f,
        projLod = 8f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        falloff = 0.5f,
        size = 20f,
        center = origin + axis * near,
    )

    private fun worldFile(name: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/world/$name"),
            File("app/src/main/kotlin/app/linkpoint/viewer/world/$name"),
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$name not found; tried: ${candidates.joinToString()}")
        return f.readText()
    }

    @Test
    fun shouldRenderShadowMapRequiresDetailAtLeastTwoAndNoBatterySaverOrOverload() {
        assertTrue(
            "Enabled when bound projector active, shadow detail >= 2, no battery saver, not overloaded",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 2,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertTrue(
            "Enabled at shadow detail 3",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Skipped when Battery Saver is active",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 3,
                batterySaverEnabled = true,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Skipped when shadow detail is 0 (off)",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 0,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Skipped when shadow detail is 1 (sun-only, below spot shadow threshold)",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 1,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Skipped when GPU is stepped down for load",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = true,
                effectiveSpotShadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "Skipped when no bound projector is active",
            ProjectorShadowPass.shouldRenderShadowMap(
                hasBoundProjector = false,
                effectiveSpotShadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
    }

    @Test
    fun opaqueWallOccludesFarSideReceiverInReversedZDepthComparison() {
        val projector = testProjector(
            origin = Vec3(0f, 0f, 2f),
            axis = Vec3(0f, 1f, 0f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            near = 0.5f,
            far = 20f,
        )
        val lightSpace = ProjectorShadowPass.buildLightSpaceMatrix(projector)

        // Opaque wall at y = 5m, far-side receiver behind the wall at y = 8m, near-side at y = 3m.
        val nearPoint = Vec3(0f, 3f, 2f)
        val wallPoint = Vec3(0f, 5f, 2f)
        val farPoint = Vec3(0f, 8f, 2f)
        val facingLight = Vec3(0f, -1f, 0f)

        val nearProj = ProjectorShadowPass.projectWorldPoint(lightSpace, nearPoint)
        val wallProj = ProjectorShadowPass.projectWorldPoint(lightSpace, wallPoint)
        val farProj = ProjectorShadowPass.projectWorldPoint(lightSpace, farPoint)

        // All three points lie along the projector optical axis -> centered at (0.5, 0.5).
        assertEquals(0.5f, wallProj[0], 1e-4f)
        assertEquals(0.5f, wallProj[1], 1e-4f)
        assertEquals(0.5f, farProj[0], 1e-4f)
        assertEquals(0.5f, farProj[1], 1e-4f)

        // Reversed-Z: closer surfaces have strictly larger depth (near / z).
        assertTrue("nearPoint depth > wallPoint depth", nearProj[2] > wallProj[2])
        assertTrue("wallPoint depth > farPoint depth", wallProj[2] > farProj[2])

        val wallDepth = wallProj[2]
        assertEquals(
            "Wall front face itself stays lit with reversed-Z bias",
            1f,
            ProjectorShadowPass.evaluateShadowVisibility(lightSpace, wallPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface in front of the wall stays lit",
            1f,
            ProjectorShadowPass.evaluateShadowVisibility(lightSpace, nearPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface behind the opaque wall is fully shadowed (no light bleed)",
            0f,
            ProjectorShadowPass.evaluateShadowVisibility(lightSpace, farPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
    }

    @Test
    fun multiplyMatrices4x4MatchesColumnMajorProduct() {
        val proj = doubleArrayOf(
            2.0, 0.0, 0.0, 0.0,
            0.0, 3.0, 0.0, 0.0,
            0.0, 0.0, 0.0, -1.0,
            0.0, 0.0, 0.5, 0.0,
        )
        val view = doubleArrayOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, -4.0, 1.0,
        )
        val product = ProjectorShadowPass.multiplyMatrices4x4(proj, view)
        // Column 3: proj * (0, 0, -4, 1)^T = (0, 0, 0.5, 4)^T.
        assertEquals(0f, product[12], 1e-5f)
        assertEquals(0f, product[13], 1e-5f)
        assertEquals(0.5f, product[14], 1e-5f)
        assertEquals(4f, product[15], 1e-5f)
    }

    @Test
    fun worldRendererKeepsProjectorEntitySuppressedAndDestroysMaterialsBeforeShadowPass() {
        val src = worldFile("WorldRenderer.kt")
        assertTrue(
            "syncLights excludes bound projector from selectSpotShadowLights",
            src.contains("selectSpotShadowLights(specs.filter { it.localId != projector?.localId }"),
        )
        assertTrue(
            "syncLights keeps bound projector Filament light entity suppressed",
            src.contains("if (spec.localId == projector?.localId) continue"),
        )
        assertTrue(
            "syncLights gates projector shadow pass via ProjectorShadowPass.shouldRenderShadowMap",
            src.contains("ProjectorShadowPass.shouldRenderShadowMap("),
        )
        assertTrue(
            "doFrame unbinds shadow map before rendering ProjectorShadowPass to prevent feedback loop",
            src.contains("materials.bindProjectorShadowMap(null, null)") &&
                src.contains("projectorShadowPass.render(renderer, boundProjector)"),
        )
        val destroyBody = src.substring(src.indexOf("fun destroy()"))
        val matsDestroy = destroyBody.indexOf("\n        materials.destroy()")
        val shadowDestroy = destroyBody.indexOf("\n        projectorShadowPass.destroy()")
        assertTrue(
            "materials.destroy() must precede projectorShadowPass.destroy()",
            matsDestroy in 0 until shadowDestroy,
        )
    }
}
