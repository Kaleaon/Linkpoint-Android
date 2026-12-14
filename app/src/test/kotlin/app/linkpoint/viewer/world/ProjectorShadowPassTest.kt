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

    @Test
    fun projectorShadowBindingLogicSkipsMissingUniformsWithoutThrowing() {
        val floats = mutableMapOf<String, Float>()
        val matrices = mutableMapOf<String, FloatArray>()
        val textures = mutableMapOf<String, String>()
        val declaredOnlyFallback = setOf(ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK)
        val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

        ProjectorShadowBindingLogic.applyShadowParams(
            shadowTexture = "depthTex",
            fallbackTexture = "whiteTex",
            lightSpaceMatrix = identity,
            hasParameter = { name -> name in declaredOnlyFallback },
            setFloat = { name, value ->
                assertTrue("Must not write undeclared float '$name'", name in declaredOnlyFallback)
                floats[name] = value
            },
            setMat4 = { name, matrix ->
                assertTrue("Must not write undeclared mat4 '$name'", name in declaredOnlyFallback)
                matrices[name] = matrix
            },
            setTexture = { name, tex ->
                assertTrue("Must not write undeclared texture '$name'", name in declaredOnlyFallback)
                textures[name] = tex
            },
        )

        assertEquals(mapOf(ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK to 1f), floats)
        assertTrue("No mat4 uniforms written when shadow-map uniforms are absent", matrices.isEmpty())
        assertTrue("No texture uniforms written when shadow-map uniforms are absent", textures.isEmpty())
    }

    @Test
    fun projectorShadowBindingLogicBindsAndUnbindsWhenAllUniformsDeclared() {
        val declared = setOf(
            ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX,
            ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK,
        )
        val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

        val enabledFloats = mutableMapOf<String, Float>()
        val enabledMatrices = mutableMapOf<String, FloatArray>()
        val enabledTextures = mutableMapOf<String, String>()
        ProjectorShadowBindingLogic.applyShadowParams(
            shadowTexture = "depthTex",
            fallbackTexture = "whiteTex",
            lightSpaceMatrix = identity,
            hasParameter = { it in declared },
            setFloat = { k, v -> enabledFloats[k] = v },
            setMat4 = { k, v -> enabledMatrices[k] = v },
            setTexture = { k, v -> enabledTextures[k] = v },
        )
        assertEquals(1f, enabledFloats[ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP])
        assertEquals(1f, enabledFloats[ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK])
        assertTrue(enabledMatrices.containsKey(ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX))
        assertEquals("depthTex", enabledTextures[ProjectorShadowBindingLogic.PARAM_SHADOW_MAP])

        val disabledFloats = mutableMapOf<String, Float>()
        val disabledMatrices = mutableMapOf<String, FloatArray>()
        val disabledTextures = mutableMapOf<String, String>()
        ProjectorShadowBindingLogic.applyShadowParams(
            shadowTexture = null,
            fallbackTexture = "whiteTex",
            lightSpaceMatrix = null,
            hasParameter = { it in declared },
            setFloat = { k, v -> disabledFloats[k] = v },
            setMat4 = { k, v -> disabledMatrices[k] = v },
            setTexture = { k, v -> disabledTextures[k] = v },
        )
        assertEquals(0f, disabledFloats[ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP])
        assertEquals(1f, disabledFloats[ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK])
        assertTrue("Disabling shadow map should not write mat4", disabledMatrices.isEmpty())
        assertEquals("whiteTex", disabledTextures[ProjectorShadowBindingLogic.PARAM_SHADOW_MAP])
    }

    @Test
    fun materialsGuardsProjectorShadowMapUniformsAndInitializesTerrainShadowSampler() {
        val src = worldFile("Materials.kt")
        assertTrue(
            "Materials.kt must check mat.hasParameter via ProjectorShadowBindingLogic",
            src.contains("ProjectorShadowBindingLogic.applyShadowParams(") && src.contains("mat.hasParameter(name)"),
        )
        val registerTerrainBody = src
            .substringAfter("fun registerTerrainInstance(")
            .substringBefore("fun unregisterTerrainInstance(")
        assertTrue(
            "registerTerrainInstance must initialize projector shadow-map uniforms before applyCachedLitGlobals",
            registerTerrainBody.contains("applyProjectorShadowToInstance(mi, null, null)"),
        )
    }

    @Test
    fun reprojectWithoutShadowArgsPreservesBoundShadowMapAndReturnsEarlyOnStationaryFrames() {
        val cache = ProjectorReprojectStateCache<String>()
        val projector = testProjector()
        val projTex = "projTex"
        val depthTex = "depthTex"
        val lightSpace = ProjectorShadowPass.buildLightSpaceMatrix(projector)

        // Frame 1: syncLights calls reproject(projector, projTex) without shadow args.
        assertTrue(
            "Initial reproject must apply projector uniforms",
            cache.updateReproject(
                projector = projector,
                validTexture = projTex,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = true,
            ),
        )
        assertFalse("Shadow not bound yet before shadow pass", cache.hasBoundShadow)

        // Frame 1 doFrame: shadow pass binds depthTex + lightSpaceMatrix.
        assertTrue(
            "bindProjectorShadowMap must bind shadow map when projector is active",
            cache.updateShadowMap(depthTex, lightSpace),
        )
        assertTrue("Shadow map should now be bound", cache.hasBoundShadow)
        assertEquals(depthTex, cache.shadowTexture)

        // Frame 2..N (stationary): syncLights calls reproject(projector, projTex) without shadow args.
        // Must return false (zero setParameter calls) and preserve existing shadow binding.
        var setParameterSweeps = 0
        for (frame in 0 until 10) {
            val changed = cache.updateReproject(
                projector = projector,
                validTexture = projTex,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = true,
            )
            if (changed) setParameterSweeps++
        }
        assertEquals(
            "Consecutive reproject(projector, projTex) calls while shadow map is bound must trigger zero sweeps",
            0,
            setParameterSweeps,
        )
        assertTrue("Existing shadow binding must be preserved", cache.hasBoundShadow)
        assertEquals(depthTex, cache.shadowTexture)

        // When projector color changes but shadow args are omitted, projector updates while shadow stays bound.
        val recolored = projector.copy(colorR = 0.25f)
        assertTrue(
            "Projector parameter change must trigger reproject sweep",
            cache.updateReproject(
                projector = recolored,
                validTexture = projTex,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = true,
            ),
        )
        assertTrue("Shadow binding must stay preserved across omitted-shadow reproject", cache.hasBoundShadow)
        assertEquals(depthTex, cache.shadowTexture)

        // Explicit 4-arg reproject with null shadow clears shadow binding while keeping projector active.
        assertTrue(
            "Explicit null shadow arguments must clear shadow binding",
            cache.updateReproject(
                projector = recolored,
                validTexture = projTex,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = false,
            ),
        )
        assertFalse("Explicit null shadow must unbind shadow map", cache.hasBoundShadow)
        assertEquals(recolored, cache.projector)

        // Re-bind shadow, then clear projector -> must clear shadow binding too.
        assertTrue(cache.updateShadowMap(depthTex, lightSpace))
        assertTrue(cache.hasBoundShadow)
        assertTrue(
            "Clearing projector to null must clear shadow binding",
            cache.updateReproject(
                projector = null,
                validTexture = null,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = true,
            ),
        )
        assertFalse("Shadow binding must be cleared when projector becomes null", cache.hasBoundShadow)
    }

    @Test
    fun reprojectClearsShadowBindingWhenProjectorTextureBecomesNull() {
        val cache = ProjectorReprojectStateCache<String>()
        val projector = testProjector()
        val lightSpace = ProjectorShadowPass.buildLightSpaceMatrix(projector)

        assertTrue(
            cache.updateReproject(
                projector = projector,
                validTexture = "projTex",
                validShadowTexture = "depthTex",
                lightSpaceMatrix = lightSpace,
                preserveExistingShadow = false,
            ),
        )
        assertTrue(cache.hasBoundShadow)

        assertTrue(
            "Null projector texture must unbind projector and clear shadow binding",
            cache.updateReproject(
                projector = projector,
                validTexture = null,
                validShadowTexture = null,
                lightSpaceMatrix = null,
                preserveExistingShadow = true,
            ),
        )
        assertFalse("Shadow binding must be cleared when projector texture becomes null", cache.hasBoundShadow)
    }

    @Test
    fun worldRendererDirtyGatesProjectorShadowPassAndInvalidatesWhenDisabled() {
        val src = worldFile("WorldRenderer.kt")
        val doFrameBody = src.substringAfter("override fun doFrame(").substringBefore("val cubemap = cubemapPoseOverride")
        assertTrue(
            "doFrame must gate ProjectorShadowPass via FilamentRenderPolicy.shouldRedrawProjectorShadowPass",
            doFrameBody.contains("FilamentRenderPolicy.shouldRedrawProjectorShadowPass("),
        )
        val unbindIdx = doFrameBody.indexOf("materials.bindProjectorShadowMap(null, null)")
        val renderIdx = doFrameBody.indexOf("projectorShadowPass.render(renderer, boundProjector)")
        val rebindIdx = doFrameBody.indexOf("materials.bindProjectorShadowMap(projectorShadowPass.depthTexture, lightSpaceMatrix)")
        assertTrue(
            "Redraw sequence must unbind -> render -> rebind",
            unbindIdx in 0 until renderIdx && renderIdx < rebindIdx,
        )
        assertTrue(
            "Clean frames must increment projectorShadowFramesSinceRedraw",
            doFrameBody.contains("projectorShadowFramesSinceRedraw++"),
        )
        assertTrue(
            "Disabling shadows or unbinding projector must invalidate projectorShadowTargetValid",
            doFrameBody.contains("projectorShadowTargetValid = false"),
        )
    }
}
