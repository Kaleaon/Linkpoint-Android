package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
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
        assertTrue(
            "Materials.kt must cache per-Material ShadowParamCaps in an IdentityHashMap",
            src.contains("IdentityHashMap<Material, ProjectorShadowBindingLogic.ShadowParamCaps>()"),
        )
        val destroyBody = src.substringAfter("fun destroy()")
        assertTrue(
            "Materials.destroy() must clear shadowParamCapsCache",
            destroyBody.contains("shadowParamCapsCache.clear()"),
        )
    }

    @Test
    fun projectorUniformStateDecouplesReprojectFromShadowBindings() {
        val state = ProjectorUniformState<String>()
        val projector = testProjector()
        val movedProjector = testProjector(origin = Vec3(1f, 0f, 2f))
        val projTexture = "projTex"
        val depthTexture = "depthTex"
        val lightSpace = ProjectorShadowPass.buildLightSpaceMatrix(projector)

        // Initial projector bind applies projector uniforms only.
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY,
            state.updateProjector(projector, projTexture),
        )
        // Binding the depth shadow map succeeds and records the shadow texture + matrix.
        assertTrue(state.updateShadowMap(depthTexture, lightSpace))
        assertEquals(depthTexture, state.currentProjectorShadowTexture)
        assertTrue(state.hasProjectorShadowMatrix)

        // Consecutive stationary reproject(projector, texture) calls preserve shadow state and skip broadcasts.
        assertEquals(
            ProjectorUniformState.ReprojectAction.NONE,
            state.updateProjector(projector, projTexture),
        )
        assertEquals(depthTexture, state.currentProjectorShadowTexture)
        assertTrue(state.hasProjectorShadowMatrix)
        assertFalse(
            "Rebinding the identical shadow texture and matrix must be a no-op",
            state.updateShadowMap(depthTexture, lightSpace),
        )

        // Moving the projector updates frustum uniforms while preserving the bound shadow texture
        // so doFrame still knows to unbind uProjShadowMap before rendering the new depth pass.
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY,
            state.updateProjector(movedProjector, projTexture),
        )
        assertEquals(depthTexture, state.currentProjectorShadowTexture)
        assertTrue(state.hasProjectorShadowMatrix)

        // Clearing the projector clears both projector and shadow bindings.
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW,
            state.updateProjector(null, null),
        )
        assertEquals(null, state.currentProjectorShadowTexture)
        assertFalse(state.hasProjectorShadowMatrix)
        assertEquals(
            "Repeated clear while already inactive must skip broadcast",
            ProjectorUniformState.ReprojectAction.NONE,
            state.updateProjector(null, null),
        )

        // Explicit shadow update reconciles both projector and shadow state.
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW,
            state.updateProjector(
                projector = projector,
                validTexture = projTexture,
                updateShadow = true,
                validShadowTexture = depthTexture,
                lightSpaceMatrix = lightSpace,
            ),
        )
        assertEquals(depthTexture, state.currentProjectorShadowTexture)
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY,
            state.updateProjector(
                projector = projector,
                validTexture = projTexture,
                updateShadow = true,
                validShadowTexture = null,
                lightSpaceMatrix = null,
            ),
        )
        assertEquals(null, state.currentProjectorShadowTexture)
        assertFalse(state.hasProjectorShadowMatrix)
    }

    @Test
    fun shadowParamCapsCacheQueriesHasParameterOncePerMaterialSchema() {
        val fullParams = setOf(
            ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX,
            ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK,
        )
        val schemas = listOf("primLit", "primLitMask", "primLitBlend", "terrain")
        var hasParameterCalls = 0
        val cache = java.util.IdentityHashMap<String, ProjectorShadowBindingLogic.ShadowParamCaps>()
        val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

        // Simulate 1,024 instances distributed across the 4 lit Material schemas over 5 shadow broadcasts.
        val instances = List(1024) { idx ->
            when {
                idx < 512 -> schemas[0]
                idx < 768 -> schemas[1]
                idx < 1023 -> schemas[2]
                else -> schemas[3]
            }
        }
        repeat(5) { frame ->
            val tex = if (frame % 2 == 0) "depthTex" else null
            val mat = if (tex != null) identity else null
            for (schema in instances) {
                val caps = cache.getOrPut(schema) {
                    ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name ->
                        hasParameterCalls++
                        name in fullParams
                    }
                }
                ProjectorShadowBindingLogic.applyShadowParams(
                    shadowTexture = tex,
                    fallbackTexture = "white",
                    lightSpaceMatrix = mat,
                    caps = caps,
                    setFloat = { _, _ -> },
                    setMat4 = { _, _ -> },
                    setTexture = { _, _ -> },
                )
            }
        }
        assertEquals(
            "mat.hasParameter must run at most once per parameter per Material schema (4 schemas x 4 params = 16)",
            16,
            hasParameterCalls,
        )
    }

    @Test
    fun stationaryAndDynamicFrameJniCallRegressionAcross1024Instances() {
        val instanceCount = 1024
        val fullParams = setOf(
            ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX,
            ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK,
        )
        val schemas = listOf("primLit", "primLitMask", "primLitBlend", "terrain")
        val instances = List(instanceCount) { idx ->
            when {
                idx < 512 -> schemas[0]
                idx < 768 -> schemas[1]
                idx < 1023 -> schemas[2]
                else -> schemas[3]
            }
        }
        val projector = testProjector()
        val projTex = "projTex"
        val depthTex = "depthTex"
        val lightSpace = ProjectorShadowPass.buildLightSpaceMatrix(projector)

        // Baseline (before fix): every frame reproject cleared shadow state (17 projector uniforms +
        // 4 hasParameter + 3 shadow unbind = 24 JNI/instance) + unbind/rebind shadow map
        // (4 hasParameter + 4 shadow bind = 8 JNI/instance, plus 3 unbind if separate) = ~32-35 JNI/instance.
        val baselineStationaryJniPerFrame = instanceCount * (17 + 4 + 3 + 4 + 4 + 3) // 35,840

        val state = ProjectorUniformState<String>()
        var wasActive = false
        var framesSinceRedraw = 0
        var lastProjector: SpotProjector? = null
        val capsCache = java.util.IdentityHashMap<String, ProjectorShadowBindingLogic.ShadowParamCaps>()

        var reprojectBroadcasts = 0
        var shadowBindBroadcasts = 0
        var shadowPassRenders = 0
        var hasParamJniCalls = 0
        var setParamJniCalls = 0

        fun applyShadow(tex: String?, mat: FloatArray?) {
            shadowBindBroadcasts++
            for (schema in instances) {
                val caps = capsCache.getOrPut(schema) {
                    ProjectorShadowBindingLogic.ShadowParamCaps.resolve { name ->
                        hasParamJniCalls++
                        name in fullParams
                    }
                }
                ProjectorShadowBindingLogic.applyShadowParams(
                    shadowTexture = tex,
                    fallbackTexture = "white",
                    lightSpaceMatrix = mat,
                    caps = caps,
                    setFloat = { _, _ -> setParamJniCalls++ },
                    setMat4 = { _, _ -> setParamJniCalls++ },
                    setTexture = { _, _ -> setParamJniCalls++ },
                )
            }
        }

        fun runFrame(geometryMutated: Boolean, hasDepthTexture: Boolean) {
            when (state.updateProjector(projector, projTex)) {
                ProjectorUniformState.ReprojectAction.NONE -> Unit

                ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY -> {
                    reprojectBroadcasts++
                    setParamJniCalls += instanceCount * 17
                }

                ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW -> {
                    reprojectBroadcasts++
                    setParamJniCalls += instanceCount * 17
                    applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull())
                }

                ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY -> {
                    applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull())
                }
            }
            val shouldRedraw = FilamentRenderPolicy.shouldRedrawProjectorShadowPass(
                hasValidTarget = hasDepthTexture && state.hasBoundShadow,
                wasActivePreviousFrame = wasActive,
                framesSinceLastRedraw = framesSinceRedraw,
                previousProjector = lastProjector,
                currentProjector = projector,
                structuralVersionChanged = geometryMutated,
                hasSceneMotion = false,
                avatarMoved = false,
            )
            if (shouldRedraw) {
                if (state.updateShadowMap(null, null)) {
                    applyShadow(null, null)
                }
                shadowPassRenders++
                if (state.updateShadowMap(depthTex, lightSpace)) {
                    applyShadow(depthTex, lightSpace)
                }
                lastProjector = projector
                framesSinceRedraw = 0
            } else {
                framesSinceRedraw++
            }
            wasActive = true
        }

        // Warmup frame 1: binds projector, populates ShadowParamCaps cache (16 hasParameter calls), renders initial shadow pass.
        runFrame(geometryMutated = false, hasDepthTexture = false)
        assertEquals(1, reprojectBroadcasts)
        assertEquals(1, shadowPassRenders)
        assertEquals(16, hasParamJniCalls)

        // Reset counters and run a stationary frame (frame 2).
        reprojectBroadcasts = 0
        shadowBindBroadcasts = 0
        shadowPassRenders = 0
        hasParamJniCalls = 0
        setParamJniCalls = 0
        runFrame(geometryMutated = false, hasDepthTexture = true)

        assertEquals("Stationary frame must execute zero reproject broadcasts", 0, reprojectBroadcasts)
        assertEquals("Stationary frame must execute zero bindProjectorShadowMap broadcasts", 0, shadowBindBroadcasts)
        assertEquals("Stationary frame must execute zero ProjectorShadowPass.render draws", 0, shadowPassRenders)
        assertEquals("Stationary frame must execute zero mat.hasParameter JNI calls", 0, hasParamJniCalls)
        assertEquals("Stationary frame must execute zero total JNI calls", 0, setParamJniCalls)

        // Run a dynamic frame (moving avatar/prim, projector pose unchanged).
        runFrame(geometryMutated = true, hasDepthTexture = true)
        val dynamicTotalJni = hasParamJniCalls + setParamJniCalls
        assertEquals("Dynamic frame with stationary projector must execute zero reproject broadcasts", 0, reprojectBroadcasts)
        assertEquals("Dynamic frame must execute zero mat.hasParameter JNI calls in steady state", 0, hasParamJniCalls)
        assertEquals("Dynamic frame must execute one shadow pass render", 1, shadowPassRenders)
        assertEquals("Dynamic frame must execute unbind + rebind shadow broadcasts", 2, shadowBindBroadcasts)
        assertEquals(
            "Dynamic frame JNI calls should be 7 per instance (3 unbind + 4 rebind = 7,168 across 1,024 instances)",
            instanceCount * 7,
            dynamicTotalJni,
        )
        assertTrue(
            "Dynamic frame JNI calls ($dynamicTotalJni) must be at least 75% lower than baseline ($baselineStationaryJniPerFrame)",
            dynamicTotalJni * 4 <= baselineStationaryJniPerFrame,
        )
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
        assertTrue(
            "doFrame must pass moderateLoad from currentBudget.tier to shouldRedrawProjectorShadowPass",
            doFrameBody.contains("moderateLoad = currentBudget.tier != AdaptiveFrameGovernor.BudgetTier.FULL"),
        )
        assertTrue(
            "syncLights must cache projector FrustumCuller via FrustumCuller.fromSpotProjector",
            src.contains("FrustumCuller.fromSpotProjector("),
        )
    }
}
