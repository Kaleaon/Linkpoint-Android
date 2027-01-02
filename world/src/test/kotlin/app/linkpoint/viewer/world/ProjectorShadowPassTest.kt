package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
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

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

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
        val lightSpace = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(projector)

        // Opaque wall at y = 5m, far-side receiver behind the wall at y = 8m, near-side at y = 3m.
        val nearPoint = Vec3(0f, 3f, 2f)
        val wallPoint = Vec3(0f, 5f, 2f)
        val farPoint = Vec3(0f, 8f, 2f)
        val facingLight = Vec3(0f, -1f, 0f)

        val nearProj = ProjectorShadowMathTestSupport.projectWorldPoint(lightSpace, nearPoint)
        val wallProj = ProjectorShadowMathTestSupport.projectWorldPoint(lightSpace, wallPoint)
        val farProj = ProjectorShadowMathTestSupport.projectWorldPoint(lightSpace, farPoint)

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
            ProjectorShadowMathTestSupport.evaluateShadowVisibility(lightSpace, wallPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface in front of the wall stays lit",
            1f,
            ProjectorShadowMathTestSupport.evaluateShadowVisibility(lightSpace, nearPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface behind the opaque wall is fully shadowed (no light bleed)",
            0f,
            ProjectorShadowMathTestSupport.evaluateShadowVisibility(lightSpace, farPoint, facingLight, projector.origin, wallDepth),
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
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        // syncLights builds the shadow-candidate scratch list excluding
        // all bound projectors, then selects winners from that list.
        assertTrue(
            "syncLights excludes bound projectors from selectSpotShadowLights",
            Regex(
                "val boundProjectorIds = boundProjectorIdsScratch[\\s\\S]*?" +
                    "if \\(spec\\.localId !in boundProjectorIds\\) \\{[\\s\\S]*?" +
                    "selectSpotShadowLights\\(shadowCandidateSpecs,",
            ).containsMatchIn(src),
        )
        assertTrue(
            "syncLights keeps bound projector Filament light entities suppressed",
            src.contains("if (spec.localId in boundProjectorIds) continue"),
        )
        assertTrue(
            "syncLights gates projector shadow pass via ProjectorShadowPass.shouldRenderShadowMap",
            src.contains("ProjectorShadowPass.shouldRenderShadowMap("),
        )
        assertTrue(
            "doFrame renders ProjectorShadowPass and unbinds in inactive branch",
            src.contains("materials.bindProjectorShadowMap(null, null)") &&
                src.contains("projectorShadowPass.render(renderer, boundProjectors, targetSlotSize)"),
        )
        val destroyBody = src.substring(src.indexOf("fun destroy()"))
        val matsDestroy = destroyBody.indexOf("materials.destroy()")
        val shadowDestroy = destroyBody.indexOf("projectorShadowPass.destroy()")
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
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        assertTrue(
            "Materials.kt must check mat.hasParameter via ProjectorShadowBindingLogic",
            src.contains("ProjectorShadowBindingLogic.applyShadowParams(") && src.contains("mat.hasParameter(name)"),
        )
        val registerTerrainBody = src
            .substringAfter("fun Materials.registerTerrainInstanceImpl(")
            .substringBefore("internal fun Materials.createUnlitTerrainInstanceImpl(")
        assertTrue(
            "registerTerrainInstance must initialize projector shadow-map uniforms before applyCachedLitGlobals",
            registerTerrainBody.contains("applyProjectorShadowToInstance(mi, null, null)"),
        )
        assertTrue(
            "Materials.kt must cache per-Material ShadowParamCaps in an IdentityHashMap",
            src.contains("IdentityHashMap<Material, ProjectorShadowBindingLogic.ShadowParamCaps>()"),
        )
        val destroyBody = src.substringAfter("fun Materials.destroyImpl()")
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
        val lightSpace = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(projector)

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
            "mat.hasParameter must run at most once per parameter per Material schema (4 schemas x 6 params = 24)",
            24,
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
        val movedProjector = testProjector(origin = Vec3(2f, 0f, 2f))
        val projTex = "projTex"
        val depthTex0 = "depthTex0"
        val depthTex1 = "depthTex1"
        val lightSpace = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(projector)
        val movedLightSpace = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(movedProjector)

        // Baseline (before fix): every frame reproject cleared shadow state (17 projector uniforms +
        // 4 hasParameter + 3 shadow unbind = 24 JNI/instance) + unbind/rebind shadow map
        // (4 hasParameter + 4 shadow bind = 8 JNI/instance, plus 3 unbind if separate) = ~32-35 JNI/instance.
        val baselineStationaryJniPerFrame = instanceCount * (17 + 4 + 3 + 4 + 4 + 3) // 35,840

        val state = ProjectorUniformState<String>()
        var wasActive = false
        var framesSinceRedraw = 0
        var lastProjector: SpotProjector? = null
        val capsCache = java.util.IdentityHashMap<String, ProjectorShadowBindingLogic.ShadowParamCaps>()
        var nextPingPongIndex = 0

        var reprojectBroadcasts = 0
        var shadowBindBroadcasts = 0
        var shadowPassRenders = 0
        var hasParamJniCalls = 0
        var setParamJniCalls = 0

        fun applyShadow(
            tex: String?,
            mat: FloatArray?,
            delta: ProjectorShadowBindingLogic.ShadowUpdateDelta,
        ) {
            if (!delta.hasChanges) return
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
                    delta = delta,
                    setFloat = { _, _ -> setParamJniCalls++ },
                    setMat4 = { _, _ -> setParamJniCalls++ },
                    setTexture = { _, _ -> setParamJniCalls++ },
                )
            }
        }

        fun runFrame(
            activeProjector: SpotProjector,
            activeMatrix: FloatArray,
            geometryMutated: Boolean,
            hasDepthTexture: Boolean,
        ) {
            when (state.updateProjector(activeProjector, projTex)) {
                ProjectorUniformState.ReprojectAction.NONE -> Unit

                ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY -> {
                    reprojectBroadcasts++
                    setParamJniCalls += instanceCount * 17
                }

                ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW -> {
                    reprojectBroadcasts++
                    setParamJniCalls += instanceCount * 17
                    applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), state.lastShadowDelta)
                }

                ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY -> {
                    applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), state.lastShadowDelta)
                }
            }
            val shouldRedraw = FilamentRenderPolicy.shouldRedrawProjectorShadowPass(
                hasValidTarget = hasDepthTexture && state.hasBoundShadow,
                wasActivePreviousFrame = wasActive,
                framesSinceLastRedraw = framesSinceRedraw,
                previousProjector = lastProjector,
                currentProjector = activeProjector,
                structuralVersionChanged = geometryMutated,
                hasSceneMotion = false,
                avatarMoved = false,
            )
            if (shouldRedraw) {
                // Ping-pong renders directly into the inactive back depth target — no pre-render unbind.
                shadowPassRenders++
                val renderedTex = if (nextPingPongIndex == 0) depthTex0 else depthTex1
                nextPingPongIndex = 1 - nextPingPongIndex
                val delta = state.updateShadowMapDelta(renderedTex, activeMatrix)
                applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), delta)
                lastProjector = activeProjector
                framesSinceRedraw = 0
            } else {
                framesSinceRedraw++
            }
            wasActive = true
        }

        // Warmup frame 1: binds projector, populates ShadowParamCaps cache (24 hasParameter calls), renders initial shadow pass.
        runFrame(projector, lightSpace, geometryMutated = false, hasDepthTexture = false)
        assertEquals(1, reprojectBroadcasts)
        assertEquals(1, shadowPassRenders)
        assertEquals(24, hasParamJniCalls)

        // Reset counters and run a stationary frame (frame 2).
        reprojectBroadcasts = 0
        shadowBindBroadcasts = 0
        shadowPassRenders = 0
        hasParamJniCalls = 0
        setParamJniCalls = 0
        runFrame(projector, lightSpace, geometryMutated = false, hasDepthTexture = true)

        assertEquals("Stationary frame must execute zero reproject broadcasts", 0, reprojectBroadcasts)
        assertEquals("Stationary frame must execute zero bindProjectorShadowMap broadcasts", 0, shadowBindBroadcasts)
        assertEquals("Stationary frame must execute zero ProjectorShadowPass.render draws", 0, shadowPassRenders)
        assertEquals("Stationary frame must execute zero mat.hasParameter JNI calls", 0, hasParamJniCalls)
        assertEquals("Stationary frame must execute zero total JNI calls", 0, setParamJniCalls)

        // Run a dynamic frame (moving avatar/prim, stationary spotlight): 1 JNI call per instance (uProjShadowMap only).
        runFrame(projector, lightSpace, geometryMutated = true, hasDepthTexture = true)
        val dynamicTotalJni = hasParamJniCalls + setParamJniCalls
        assertEquals("Dynamic frame with stationary projector must execute zero reproject broadcasts", 0, reprojectBroadcasts)
        assertEquals("Dynamic frame must execute zero mat.hasParameter JNI calls in steady state", 0, hasParamJniCalls)
        assertEquals("Dynamic frame must execute one shadow pass render", 1, shadowPassRenders)
        assertEquals("Dynamic frame must execute one ping-pong rebind broadcast (no pre-render unbind)", 1, shadowBindBroadcasts)
        assertEquals(
            "Stationary-spotlight dynamic redraw must issue 1 JNI call per instance (1,024 across 1,024 instances)",
            instanceCount,
            dynamicTotalJni,
        )
        assertTrue(
            "Dynamic frame JNI calls ($dynamicTotalJni) must be far below baseline ($baselineStationaryJniPerFrame)",
            dynamicTotalJni * 30 <= baselineStationaryJniPerFrame,
        )

        // Moving spotlight redraw: shadow rebind writes uProjLightSpaceMatrix + uProjShadowMap (2 JNI calls/instance).
        shadowBindBroadcasts = 0
        setParamJniCalls = 0
        val movedDelta = state.updateShadowMapDelta(depthTex0, movedLightSpace)
        applyShadow(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), movedDelta)
        assertEquals(1, shadowBindBroadcasts)
        assertEquals(
            "Moving-spotlight shadow rebind must issue 2 JNI calls per instance (2,048 across 1,024 instances)",
            instanceCount * 2,
            setParamJniCalls,
        )
    }

    @Test
    fun worldRendererDirtyGatesProjectorShadowPassAndInvalidatesWhenDisabled() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        val doFrameBody = src
            .substringAfter("internal fun WorldRendererFrameLoopDelegate.runPreViewFramePasses(")
            .substringBefore("internal fun WorldRendererFrameLoopDelegate.syncMonoOffscreenTargetSizeImpl(")
        assertTrue(
            "doFrame must gate ProjectorShadowPass via FilamentRenderPolicy.shouldRedrawProjectorShadowPass",
            doFrameBody.contains("FilamentRenderPolicy.shouldRedrawProjectorShadowPass("),
        )
        val renderIdx = doFrameBody.indexOf("projectorShadowPass.render(renderer, boundProjectors, targetSlotSize)")
        val rebindIdx = doFrameBody.indexOf("shadowTexture = projectorShadowPass.depthTexture,", startIndex = renderIdx.coerceAtLeast(0))
        val unbindIdx = doFrameBody.lastIndexOf("materials.bindProjectorShadowMap(null, null)")
        assertTrue(
            "Active redraw must render -> rebind without a preceding unbind; inactive branch retains unbind",
            renderIdx in 0 until rebindIdx && unbindIdx > rebindIdx,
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

    @Test
    fun pingPongAlternationNeverReturnsActiveBoundTextureAsWriteTarget() {
        val pingPong = ProjectorShadowPingPong<String, String, String>()
        var depthCounter = 0
        var targetCounter = 0
        val destroyedTargets = mutableListOf<String>()
        val destroyedDepths = mutableListOf<String>()
        val destroyedColors = mutableListOf<String>()

        assertFalse("Lazy allocation: not allocated before first render", pingPong.isAllocated)
        assertEquals(null, pingPong.frontDepthTexture)

        val allocated = pingPong.ensureAllocated(
            createDepthTexture = { "depth_${depthCounter++}" },
            createFallbackColorTexture = { throw AssertionError("Color fallback must not be allocated when depth-only succeeds") },
            buildDepthOnlyTarget = { depth -> "rt_depthOnly_${targetCounter++}_$depth" },
            buildColorDepthTarget = { _, _ -> throw AssertionError("Color+depth target must not be built when depth-only succeeds") },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
            destroyRenderTarget = { destroyedTargets += it },
        )
        assertTrue(allocated)
        assertTrue(pingPong.isAllocated)
        assertFalse(pingPong.usesColorFallback)
        assertEquals(null, pingPong.fallbackColorTexture)
        assertEquals(null, pingPong.frontDepthTexture)

        // Second ensureAllocated is a no-op.
        assertFalse(
            pingPong.ensureAllocated(
                createDepthTexture = { throw AssertionError("Must not re-allocate depth") },
                createFallbackColorTexture = { throw AssertionError("Must not re-allocate color") },
                buildDepthOnlyTarget = { throw AssertionError("Must not rebuild target") },
                buildColorDepthTarget = { _, _ -> throw AssertionError("Must not rebuild target") },
                destroyDepthTexture = {},
                destroyColorTexture = {},
                destroyRenderTarget = {},
            ),
        )

        var activeBoundTexture: String? = null
        val seenIndices = mutableListOf<Int>()
        repeat(8) {
            val writeSlot = pingPong.acquireWriteSlot()
            assertTrue(
                "Write target (${writeSlot.depthTexture}) must never equal active bound texture ($activeBoundTexture)",
                writeSlot.depthTexture !== activeBoundTexture,
            )
            assertTrue(
                "Write target (${writeSlot.depthTexture}) must never equal frontDepthTexture (${pingPong.frontDepthTexture})",
                writeSlot.depthTexture !== pingPong.frontDepthTexture,
            )
            seenIndices += writeSlot.index
            pingPong.commitWriteSlot(writeSlot)
            activeBoundTexture = pingPong.frontDepthTexture
            assertEquals(writeSlot.depthTexture, activeBoundTexture)
        }
        assertEquals(listOf(0, 1, 0, 1, 0, 1, 0, 1), seenIndices)

        pingPong.destroy(
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
        )
        assertFalse(pingPong.isAllocated)
        assertEquals(null, pingPong.frontDepthTexture)
        assertEquals(2, destroyedTargets.size)
        assertEquals(2, destroyedDepths.size)
        assertTrue(destroyedColors.isEmpty())
    }

    @Test
    fun pingPongFallsBackOnceToSharedR8ColorAttachmentWhenDepthOnlyFails() {
        val pingPong = ProjectorShadowPingPong<String, String, String>()
        var depthCounter = 0
        var colorAllocations = 0
        val destroyedTargets = mutableListOf<String>()
        val destroyedDepths = mutableListOf<String>()
        val destroyedColors = mutableListOf<String>()

        val allocated = pingPong.ensureAllocated(
            createDepthTexture = { "depth_${depthCounter++}" },
            createFallbackColorTexture = {
                colorAllocations++
                "r8_shared_color"
            },
            buildDepthOnlyTarget = { throw IllegalStateException("Backend rejects color-less RenderTarget") },
            buildColorDepthTarget = { color, depth -> "rt_${color}_$depth" },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
            destroyRenderTarget = { destroyedTargets += it },
        )
        assertTrue(allocated)
        assertTrue(pingPong.isAllocated)
        assertTrue(pingPong.usesColorFallback)
        assertEquals("r8_shared_color", pingPong.fallbackColorTexture)
        assertEquals("Must allocate exactly one shared R8 fallback texture", 1, colorAllocations)
        assertTrue(destroyedTargets.isEmpty())
        assertTrue(destroyedDepths.isEmpty())

        val slot0 = pingPong.acquireWriteSlot()
        assertEquals("rt_r8_shared_color_depth_0", slot0.renderTarget)
        pingPong.commitWriteSlot(slot0)

        val slot1 = pingPong.acquireWriteSlot()
        assertEquals("rt_r8_shared_color_depth_1", slot1.renderTarget)
        assertTrue(slot1.depthTexture !== pingPong.frontDepthTexture)
        pingPong.commitWriteSlot(slot1)

        pingPong.destroy(
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = { destroyedColors += it },
        )
        assertEquals(2, destroyedTargets.size)
        assertEquals(2, destroyedDepths.size)
        assertEquals(listOf("r8_shared_color"), destroyedColors)
    }

    @Test
    fun deltaShadowUniformWritesMatchExpectedJniCallCounts() {
        val state = ProjectorUniformState<String>()
        val projector = testProjector()
        val movedProjector = testProjector(origin = Vec3(3f, 0f, 2f))
        val matA = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(projector)
        val matB = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(movedProjector)
        val caps = ProjectorShadowBindingLogic.ShadowParamCaps(
            hasUseShadowMap = true,
            hasLightSpaceMatrix = true,
            hasShadowMap = true,
            hasShadowFallback = true,
        )

        fun applyAndRecord(
            tex: String?,
            mat: FloatArray?,
            delta: ProjectorShadowBindingLogic.ShadowUpdateDelta,
        ): List<String> {
            val written = mutableListOf<String>()
            ProjectorShadowBindingLogic.applyShadowParams(
                shadowTexture = tex,
                fallbackTexture = "white",
                lightSpaceMatrix = mat,
                caps = caps,
                delta = delta,
                setFloat = { name, _ -> written += name },
                setMat4 = { name, _ -> written += name },
                setTexture = { name, _ -> written += name },
            )
            return written
        }

        // Instance creation writes uProjShadow = 1f once alongside initial disabled shadow state.
        val initWrites = applyAndRecord(null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.INITIALIZE)
        assertEquals(
            listOf(
                ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
                ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
                ProjectorShadowBindingLogic.PARAM_SHADOW_FALLBACK,
            ),
            initWrites,
        )

        // Activate projector.
        assertEquals(ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY, state.updateProjector(projector, "projTex"))

        // Initial shadow enable transition: 3 writes (uUseProjShadowMap, uProjLightSpaceMatrix, uProjShadowMap), no uProjShadow.
        val enableDelta = state.updateShadowMapDelta("depth0", matA)
        assertEquals(
            listOf(
                ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
                ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX,
                ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), enableDelta),
        )

        // Unchanged shadow state: 0 writes.
        val unchangedDelta = state.updateShadowMapDelta("depth0", matA)
        assertFalse(unchangedDelta.hasChanges)
        assertEquals(
            emptyList<String>(),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), unchangedDelta),
        )

        // Stationary-spotlight ping-pong redraw (depth0 -> depth1, same matrix): 1 JNI call (uProjShadowMap only).
        val stationaryDelta = state.updateShadowMapDelta("depth1", matA)
        assertEquals(
            listOf(ProjectorShadowBindingLogic.PARAM_SHADOW_MAP),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), stationaryDelta),
        )

        // Moving-spotlight ping-pong redraw (depth1 -> depth0, new matrix): 2 JNI calls (uProjLightSpaceMatrix + uProjShadowMap).
        val movingDelta = state.updateShadowMapDelta("depth0", matB)
        assertEquals(
            listOf(
                ProjectorShadowBindingLogic.PARAM_LIGHT_SPACE_MATRIX,
                ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), movingDelta),
        )

        // Disable transition: 2 JNI calls (uUseProjShadowMap=0f + uProjShadowMap=white), no mat4, no uProjShadow.
        val disableDelta = state.updateShadowMapDelta(null, null)
        assertEquals(
            listOf(
                ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP,
                ProjectorShadowBindingLogic.PARAM_SHADOW_MAP,
            ),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), disableDelta),
        )

        // Repeated disable: 0 JNI calls.
        val repeatDisableDelta = state.updateShadowMapDelta(null, null)
        assertFalse(repeatDisableDelta.hasChanges)
        assertEquals(
            emptyList<String>(),
            applyAndRecord(state.currentProjectorShadowTexture, state.boundLightSpaceMatrixOrNull(), repeatDisableDelta),
        )
    }

    @Test
    fun pingPongNeedsResizeDetectsSlotSizeChangesAndRequiresDestroyBeforeReallocating() {
        val pingPong = ProjectorShadowPingPong<String, String, String>()
        val createdSizes = mutableListOf<Int>()
        val destroyedDepths = mutableListOf<String>()
        val destroyedTargets = mutableListOf<String>()

        assertFalse(pingPong.needsResize(512))
        assertEquals(0, pingPong.allocatedSlotSize)

        assertTrue(
            pingPong.ensureAllocated(
                slotSize = 512,
                createDepthTexture = {
                    createdSizes += 512
                    "depth_512_${createdSizes.size}"
                },
                createFallbackColorTexture = { "r8_512" },
                buildDepthOnlyTarget = { d -> "rt_$d" },
                buildColorDepthTarget = { _, d -> "rt_c_$d" },
                destroyDepthTexture = { destroyedDepths += it },
                destroyColorTexture = {},
                destroyRenderTarget = { destroyedTargets += it },
            ),
        )
        assertEquals(512, pingPong.allocatedSlotSize)
        assertFalse(pingPong.needsResize(512))
        assertTrue(pingPong.needsResize(256))
        assertTrue(pingPong.needsResize(1024))
        assertEquals(1024, ProjectorShadowPass.atlasWidthForSlotSize(512))
        assertEquals(2048, ProjectorShadowPass.atlasWidthForSlotSize(1024))
        assertEquals(512, ProjectorShadowPass.atlasWidthForSlotSize(256))

        // Caller unbinds uProjShadowMap, destroys old targets, then reallocates at 1024.
        pingPong.destroy(
            destroyRenderTarget = { destroyedTargets += it },
            destroyDepthTexture = { destroyedDepths += it },
            destroyColorTexture = {},
        )
        assertEquals(0, pingPong.allocatedSlotSize)
        assertEquals(2, destroyedDepths.size)
        assertEquals(2, destroyedTargets.size)

        assertTrue(
            pingPong.ensureAllocated(
                slotSize = 1024,
                createDepthTexture = {
                    createdSizes += 1024
                    "depth_1024_${createdSizes.size}"
                },
                createFallbackColorTexture = { "r8_1024" },
                buildDepthOnlyTarget = { d -> "rt_$d" },
                buildColorDepthTarget = { _, d -> "rt_c_$d" },
                destroyDepthTexture = { destroyedDepths += it },
                destroyColorTexture = {},
                destroyRenderTarget = { destroyedTargets += it },
            ),
        )
        assertEquals(1024, pingPong.allocatedSlotSize)
        assertFalse(pingPong.needsResize(1024))
    }

    @Test
    fun bilinearPcfProducesSmoothEdgeVisibilityAndClampsStrictAtlasTileBounds() {
        val projector = testProjector()
        val lightSpace = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(projector)
        val facingLight = Vec3(0f, -1f, 0f)
        val slotSize = 512

        // Receiver at y = 8m slightly offset in X so its projected atlas texel straddles a
        // shadow edge between an occluding wall (depth = 1.0) on x >= 0 and open sky (depth = 0.0) on x < 0.
        val receiver = Vec3(0.002f, 8f, 2f)
        val proj = ProjectorShadowMathTestSupport.projectWorldPoint(lightSpace, receiver)
        val splitU = ProjectorShadowMathTestSupport.mapAndClampAtlasUv(proj[0], proj[1], slotIndex = 0, slotSize = slotSize)[0]
        val sampledSlot0Us = mutableListOf<Float>()
        val vis = ProjectorShadowMathTestSupport.evaluateAtlasShadowVisibilityBilinearPcf(
            lightSpaceMatrix = lightSpace,
            worldPos = receiver,
            surfaceNormal = facingLight,
            projectorOrigin = projector.origin,
            slotIndex = 0,
            slotSize = slotSize,
            sampleDepthAtUv = { u, _ ->
                sampledSlot0Us += u
                if (u >= splitU) 1f else 0f
            },
        )
        assertTrue("Bilinear PCF must produce smooth intermediate visibility (0 < $vis < 1) across a shadow edge", vis > 0f && vis < 1f)

        // Verify strict tile clamping at extreme left/right local UVs so slot 0 never samples
        // into slot 1 (>= 0.5) and slot 1 never samples into slot 0 (< 0.5).
        val bounds0 = ProjectorShadowMathTestSupport.atlasTileUvBounds(slotIndex = 0, slotSize = slotSize)
        val bounds1 = ProjectorShadowMathTestSupport.atlasTileUvBounds(slotIndex = 1, slotSize = slotSize)
        assertTrue(bounds0.maxU < 0.5f)
        assertTrue(bounds1.minU > 0.5f)

        val edgeRightSlot0 = ProjectorShadowMathTestSupport.mapAndClampAtlasUv(1.0f, 0.5f, slotIndex = 0, slotSize = slotSize)
        val edgeLeftSlot1 = ProjectorShadowMathTestSupport.mapAndClampAtlasUv(0.0f, 0.5f, slotIndex = 1, slotSize = slotSize)
        assertTrue("Slot 0 right edge must remain strictly inside [minU, maxU] < 0.5", edgeRightSlot0[0] <= bounds0.maxU && edgeRightSlot0[0] < 0.5f)
        assertTrue("Slot 1 left edge must remain strictly inside [minU, maxU] > 0.5", edgeLeftSlot1[0] >= bounds1.minU && edgeLeftSlot1[0] > 0.5f)

        // Ensure every bilinear tap sampled for slot 0 stayed strictly inside slot 0 bounds.
        assertEquals(4, sampledSlot0Us.size)
        for (u in sampledSlot0Us) {
            assertTrue("Slot 0 bilinear tap $u must stay within [${bounds0.minU}, ${bounds0.maxU}]", u in bounds0.minU..bounds0.maxU)
        }
    }

    @Test
    fun dualProjectorUniformStateTracksTwoSlotsAndTexelSizeDelta() {
        val state = ProjectorUniformState<String>()
        val proj0 = testProjector(origin = Vec3(0f, 0f, 2f))
        val proj1 = testProjector(origin = Vec3(5f, 0f, 2f))
        val mat0 = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(proj0)
        val mat1 = ProjectorShadowMathTestSupport.buildLightSpaceMatrix(proj1)

        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY,
            state.updateProjectors(
                projector0 = proj0,
                validTexture0 = "gobo0",
                projector1 = proj1,
                validTexture1 = "gobo1",
            ),
        )
        val initialDelta = state.updateShadowMapDelta(
            validShadowTexture = "atlas0",
            lightSpaceMatrix = mat0,
            lightSpaceMatrix1 = mat1,
            activeSlotCount = 2,
            atlasSlotSize = 512,
        )
        assertTrue(initialDelta.writeUseShadowMap)
        assertTrue(initialDelta.writeLightSpaceMatrix)
        assertTrue(initialDelta.writeLightSpaceMatrix1)
        assertTrue(initialDelta.writeShadowTexelSize)
        assertTrue(initialDelta.writeShadowMap)
        assertEquals(2, state.currentShadowActiveSlotCount)
        assertEquals(512, state.currentShadowAtlasSlotSize)

        // Stationary dual-projector ping-pong swap writes ONLY uProjShadowMap.
        val swapDelta = state.updateShadowMapDelta(
            validShadowTexture = "atlas1",
            lightSpaceMatrix = mat0,
            lightSpaceMatrix1 = mat1,
            activeSlotCount = 2,
            atlasSlotSize = 512,
        )
        assertFalse(swapDelta.writeUseShadowMap)
        assertFalse(swapDelta.writeLightSpaceMatrix)
        assertFalse(swapDelta.writeLightSpaceMatrix1)
        assertFalse(swapDelta.writeShadowTexelSize)
        assertTrue(swapDelta.writeShadowMap)

        // Resizing atlas from 512 -> 1024 triggers writeShadowTexelSize.
        val resizeDelta = state.updateShadowMapDelta(
            validShadowTexture = "atlas1024",
            lightSpaceMatrix = mat0,
            lightSpaceMatrix1 = mat1,
            activeSlotCount = 2,
            atlasSlotSize = 1024,
        )
        assertTrue(resizeDelta.writeShadowTexelSize)
        assertEquals(1024, state.currentShadowAtlasSlotSize)
    }

    @Test
    fun projectorShadowScopeExcludesRetiredPoolsOnActiveSwapAndSweepsThemOnUnbind() {
        val scope = ProjectorShadowScopeLogic<String>()
        val activeInRange = "active_in_range"
        val activeOutOfRange = "active_out_of_range"
        val activeEnteringLater = "active_entering_later"
        val retiredPool = listOf("retired_lit_0", "retired_masked_1", "retired_blend_2")
        val allActive = listOf(activeInRange, activeOutOfRange, activeEnteringLater)
        val retiredSet = retiredPool.toSet()

        val appliedLog = mutableListOf<Pair<String, ProjectorShadowBindingLogic.ShadowUpdateDelta>>()

        // Frame 1: initial active shadow bind scoped to activeInRange only.
        val swapDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta(writeShadowMap = true)
        val frame1Count = scope.onActiveShadowUpdated(
            scopedActiveInstances = listOf(activeInRange) + retiredPool,
            delta = swapDelta,
            isActivePoolInstance = { it !in retiredSet },
            applyShadow = { inst, d -> appliedLog += inst to d },
            applyDisable = { inst -> appliedLog += inst to ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE },
        )
        assertEquals(1, frame1Count)
        assertEquals(listOf(activeInRange to ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC), appliedLog)

        // Frame 2: ping-pong swap updates activeInRange with minimal delta; retired & out-of-range untouched.
        appliedLog.clear()
        val frame2Count = scope.onActiveShadowUpdated(
            scopedActiveInstances = listOf(activeInRange) + retiredPool,
            delta = swapDelta,
            isActivePoolInstance = { it !in retiredSet },
            applyShadow = { inst, d -> appliedLog += inst to d },
            applyDisable = { inst -> appliedLog += inst to ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE },
        )
        assertEquals(1, frame2Count)
        assertEquals(listOf(activeInRange to swapDelta), appliedLog)

        // Frame 3 (no redraw): activeEnteringLater enters influence sphere -> lazily synced once; activeInRange skipped.
        appliedLog.clear()
        val lazyCount = scope.syncNewlyEntered(
            scopedActiveInstances = listOf(activeInRange, activeEnteringLater) + retiredPool,
            isActivePoolInstance = { it !in retiredSet },
            applyFullSync = { inst -> appliedLog += inst to ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC },
        )
        assertEquals(1, lazyCount)
        assertEquals(listOf(activeEnteringLater to ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC), appliedLog)

        // Frame 4: activeInRange leaves scope while activeEnteringLater stays in scope.
        // activeInRange must be unbound (DISABLE) and evicted from synced tracking to prevent ping-pong feedback.
        appliedLog.clear()
        val disabled = mutableListOf<String>()
        val frame4Count = scope.onActiveShadowUpdated(
            scopedActiveInstances = allActive + retiredPool,
            delta = swapDelta,
            isActivePoolInstance = { it !in retiredSet },
            isInScope = { it == activeEnteringLater },
            applyShadow = { inst, d -> appliedLog += inst to d },
            applyDisable = { inst -> disabled += inst },
        )
        assertEquals(1, frame4Count)
        assertEquals(listOf(activeEnteringLater to swapDelta), appliedLog)
        assertEquals(listOf(activeInRange), disabled)
        assertTrue(scope.isInstanceSynced(activeEnteringLater))
        assertFalse(scope.isInstanceSynced(activeInRange))
        assertFalse(scope.isInstanceSynced(activeOutOfRange))
        assertEquals(1, scope.trackedInstanceCount)

        // Frame 5: activeInRange re-enters scope -> receives FULL_SYNC because it was evicted on exit.
        appliedLog.clear()
        disabled.clear()
        val frame5Count = scope.onActiveShadowUpdated(
            scopedActiveInstances = allActive + retiredPool,
            delta = swapDelta,
            isActivePoolInstance = { it !in retiredSet },
            isInScope = { it == activeInRange || it == activeEnteringLater },
            applyShadow = { inst, d -> appliedLog += inst to d },
            applyDisable = { inst -> disabled += inst },
        )
        assertEquals(2, frame5Count)
        assertTrue(disabled.isEmpty())
        assertEquals(
            listOf(
                activeInRange to ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
                activeEnteringLater to swapDelta,
            ),
            appliedLog,
        )
        assertTrue(scope.isInstanceSynced(activeInRange))
        assertTrue(scope.isInstanceSynced(activeEnteringLater))

        // Retiring an instance removes it from synced tracking.
        scope.onInstanceRetired(activeInRange)
        assertFalse(scope.isInstanceSynced(activeInRange))
        assertTrue(scope.isInstanceSynced(activeEnteringLater))

        // Frame 6: unbind sweeps BOTH active AND retired pools so no dangling texture handles remain.
        val unbound = mutableListOf<String>()
        val unbindCount = scope.unbindAllIncludingRetired(
            activeInstances = allActive,
            retiredInstances = retiredPool,
            applyDisable = { unbound += it },
        )
        assertEquals(allActive.size + retiredPool.size, unbindCount)
        assertTrue(unbound.containsAll(allActive))
        assertTrue(unbound.containsAll(retiredPool))
        assertEquals(0, scope.trackedInstanceCount)
        assertFalse(scope.isInstanceSynced(activeEnteringLater))
    }

    @Test
    fun pingPongReportsExactAllocatedTargetBytesAcrossSlotSizesWithAndWithoutR8Fallback() {
        val cases = listOf(
            // slotSize, expectedDepthOnlyBytes, expectedWithR8FallbackBytes
            Triple(256, 1_048_576L, 1_179_648L),
            Triple(512, 4_194_304L, 4_718_592L),
            Triple(1024, 16_777_216L, 18_874_368L),
        )
        for ((slotSize, expectedDepthOnly, expectedWithR8) in cases) {
            val depthOnly = ProjectorShadowPingPong<String, String, String>()
            assertEquals(0L, depthOnly.allocatedTargetBytes)
            val _ = depthOnly.ensureAllocated(
                slotSize = slotSize,
                createDepthTexture = { "depth_$slotSize" },
                createFallbackColorTexture = { throw AssertionError("Unexpected fallback") },
                buildDepthOnlyTarget = { d -> "rt_$d" },
                buildColorDepthTarget = { _, _ -> throw AssertionError("Unexpected fallback") },
                destroyDepthTexture = {},
                destroyColorTexture = {},
                destroyRenderTarget = {},
            )
            assertFalse(depthOnly.usesColorFallback)
            assertEquals("Depth-only bytes for slotSize=$slotSize", expectedDepthOnly, depthOnly.allocatedTargetBytes)
            depthOnly.destroy(destroyRenderTarget = {}, destroyDepthTexture = {}, destroyColorTexture = {})
            assertEquals(0L, depthOnly.allocatedTargetBytes)

            val withFallback = ProjectorShadowPingPong<String, String, String>()
            assertEquals(0L, withFallback.allocatedTargetBytes)
            val _ = withFallback.ensureAllocated(
                slotSize = slotSize,
                createDepthTexture = { "depth_$slotSize" },
                createFallbackColorTexture = { "r8_$slotSize" },
                buildDepthOnlyTarget = { throw IllegalStateException("depth-only unsupported") },
                buildColorDepthTarget = { c, d -> "rt_${c}_$d" },
                destroyDepthTexture = {},
                destroyColorTexture = {},
                destroyRenderTarget = {},
            )
            assertTrue(withFallback.usesColorFallback)
            assertEquals("Depth+R8 bytes for slotSize=$slotSize", expectedWithR8, withFallback.allocatedTargetBytes)
            withFallback.destroy(destroyRenderTarget = {}, destroyDepthTexture = {}, destroyColorTexture = {})
            assertEquals(0L, withFallback.allocatedTargetBytes)
        }
    }

    @Test
    fun projectorShadowDepthOnlyOverrideSwapsSingleSidedOpaqueSkipsDoubleSidedAndRestoresBeforeBind() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = linkedMapOf(
            (10 to 0) to "prim_lit_single_sided",
            (10 to 1) to "prim_lit_double_sided",
            (10 to 2) to "prim_lit_mask",
            (20 to 0) to "terrain_chunk",
            (30 to 0) to "instanced_opaque_single_sided",
            (30 to 1) to "instanced_opaque_double_sided",
            (40 to 0) to "avatar_skin_sss_single_sided",
            (50 to 0) to "prim_lit_blend",
        )
        val primitives = listOf(
            Triple(10 to 0, Materials.MATERIAL_PRIM_LIT, false),
            Triple(10 to 1, Materials.MATERIAL_PRIM_LIT, true),
            Triple(10 to 2, Materials.MATERIAL_PRIM_LIT_MASK, false),
            Triple(20 to 0, Materials.MATERIAL_TERRAIN, false),
            Triple(30 to 0, Materials.MATERIAL_PRIM_LIT_INSTANCED, false),
            Triple(30 to 1, Materials.MATERIAL_PRIM_LIT_INSTANCED, true),
            Triple(40 to 0, RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS, false),
            Triple(50 to 0, "prim_lit_blend", false),
        )
        val expectedResult = ProjectorShadowPass.AtlasRenderResult(
            slotSize = 512,
            atlasWidth = 1024,
            atlasHeight = 512,
            lightSpaceMatrix0 = FloatArray(16) { it.toFloat() },
            lightSpaceMatrix1 = null,
            activeSlotCount = 1,
        )
        val snapshotDuringRender = linkedMapOf<Pair<Int, Int>, String>()
        val events = mutableListOf<String>()

        val actualResult = scope.withDepthOnlyOverrideResult(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
            swapPrimitives = {
                for ((key, shaderPath, isDoubleSided) in primitives) {
                    val (ri, primIdx) = key
                    trySwap(
                        renderableInstance = ri,
                        primitiveIndex = primIdx,
                        currentMaterial = bound[key],
                        isOpaqueSwappable = isDepthOnlySwappablePrimitive(shaderPath, isDoubleSided),
                        setMaterial = { r, p, mi -> bound[r to p] = mi },
                    )
                }
            },
            render = {
                events += "projectorShadowPass.render"
                snapshotDuringRender.putAll(bound)
                expectedResult
            },
        )
        events += "materials.bindProjectorShadowMap"

        assertSame(expectedResult, actualResult)
        assertEquals(listOf("projectorShadowPass.render", "materials.bindProjectorShadowMap"), events)
        assertEquals(0, scope.activeSwapCount)

        // During projector shadow render: single-sided opaque casters use depth_only;
        // double-sided opaque casters, alpha-masked cutouts, and blended materials keep originals.
        assertEquals(depthOnly, snapshotDuringRender[10 to 0])
        assertEquals("prim_lit_double_sided", snapshotDuringRender[10 to 1])
        assertEquals("prim_lit_mask", snapshotDuringRender[10 to 2])
        assertEquals(depthOnly, snapshotDuringRender[20 to 0])
        assertEquals(depthOnly, snapshotDuringRender[30 to 0])
        assertEquals("instanced_opaque_double_sided", snapshotDuringRender[30 to 1])
        assertEquals(depthOnly, snapshotDuringRender[40 to 0])
        assertEquals("prim_lit_blend", snapshotDuringRender[50 to 0])

        // After scope exits (before bindProjectorShadowMap): all original materials are restored.
        assertEquals("prim_lit_single_sided", bound[10 to 0])
        assertEquals("prim_lit_double_sided", bound[10 to 1])
        assertEquals("prim_lit_mask", bound[10 to 2])
        assertEquals("terrain_chunk", bound[20 to 0])
        assertEquals("instanced_opaque_single_sided", bound[30 to 0])
        assertEquals("instanced_opaque_double_sided", bound[30 to 1])
        assertEquals("avatar_skin_sss_single_sided", bound[40 to 0])
        assertEquals("prim_lit_blend", bound[50 to 0])
    }

    @Test
    fun projectorShadowDepthOnlyOverrideRestoresOriginalsOnRenderException() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = linkedMapOf(
            (1 to 0) to "opaque_single_sided",
            (2 to 0) to "opaque_double_sided",
            (3 to 0) to "terrain_chunk",
        )
        var caught: IllegalStateException? = null

        try {
            val _ = scope.withDepthOnlyOverrideResult(
                depthOnlyMaterial = depthOnly,
                setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
                swapPrimitives = {
                    trySwap(
                        renderableInstance = 1,
                        primitiveIndex = 0,
                        currentMaterial = bound[1 to 0],
                        isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_PRIM_LIT, isDoubleSided = false),
                        setMaterial = { r, p, mi -> bound[r to p] = mi },
                    )
                    trySwap(
                        renderableInstance = 2,
                        primitiveIndex = 0,
                        currentMaterial = bound[2 to 0],
                        isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_PRIM_LIT, isDoubleSided = true),
                        setMaterial = { r, p, mi -> bound[r to p] = mi },
                    )
                    trySwap(
                        renderableInstance = 3,
                        primitiveIndex = 0,
                        currentMaterial = bound[3 to 0],
                        isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_TERRAIN, isDoubleSided = false),
                        setMaterial = { r, p, mi -> bound[r to p] = mi },
                    )
                },
                render = {
                    assertEquals(depthOnly, bound[1 to 0])
                    assertEquals("opaque_double_sided", bound[2 to 0])
                    assertEquals(depthOnly, bound[3 to 0])
                    throw IllegalStateException("Simulated projector shadow render failure")
                },
            )
        } catch (e: IllegalStateException) {
            caught = e
        }

        assertEquals("Simulated projector shadow render failure", caught.message)
        assertEquals(0, scope.activeSwapCount)
        assertEquals("opaque_single_sided", bound[1 to 0])
        assertEquals("opaque_double_sided", bound[2 to 0])
        assertEquals("terrain_chunk", bound[3 to 0])
    }

    @Test
    fun projectorShadowDepthOnlyOverrideFallsBackCleanlyWhenDepthOnlyMissing() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        var setCalls = 0
        var renderCalls = 0
        val expectedResult = ProjectorShadowPass.AtlasRenderResult(
            slotSize = 256,
            atlasWidth = 512,
            atlasHeight = 256,
            lightSpaceMatrix0 = FloatArray(16),
            lightSpaceMatrix1 = null,
            activeSlotCount = 1,
        )

        val actualResult = scope.withDepthOnlyOverrideResult(
            depthOnlyMaterial = null,
            setMaterial = { _, _, _ -> setCalls++ },
            swapPrimitives = {
                trySwap(1, 0, "opaque_a", isOpaqueSwappable = true) { _, _, _ -> setCalls++ }
            },
            render = {
                renderCalls++
                expectedResult
            },
        )

        assertSame(expectedResult, actualResult)
        assertEquals(0, setCalls)
        assertEquals(1, renderCalls)
        assertEquals(0, scope.activeSwapCount)
    }

    @Test
    fun projectorShadowAndSceneDepthPassesReuseSwapScopeSequentiallyWithoutStaleState() {
        val scope = SceneDepthMaterialSwapScope<String>(initialCapacity = 16)
        val depthOnly = "depth_only_mi"
        val bound = linkedMapOf(
            (100 to 0) to "wall_opaque",
            (200 to 0) to "curtain_double_sided",
        )

        // Pass 1: ProjectorShadowPass
        val slotCount = scope.withDepthOnlyOverrideResult(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
            swapPrimitives = {
                trySwap(
                    100,
                    0,
                    bound[100 to 0],
                    isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_PRIM_LIT, isDoubleSided = false),
                ) { r, p, mi -> bound[r to p] = mi }
                trySwap(
                    200,
                    0,
                    bound[200 to 0],
                    isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_PRIM_LIT, isDoubleSided = true),
                ) { r, p, mi -> bound[r to p] = mi }
            },
            render = {
                assertEquals(depthOnly, bound[100 to 0])
                assertEquals("curtain_double_sided", bound[200 to 0])
                2
            },
        )
        assertEquals(2, slotCount)
        assertEquals(0, scope.activeSwapCount)
        assertEquals("wall_opaque", bound[100 to 0])
        assertEquals("curtain_double_sided", bound[200 to 0])

        // Pass 2: SceneDepthPass reusing the same scope sequentially in the same frame
        val swappedInSceneDepth = scope.withDepthOnlyOverride(
            depthOnlyMaterial = depthOnly,
            setMaterial = { ri, primIdx, mi -> bound[ri to primIdx] = mi },
            swapPrimitives = {
                trySwap(
                    100,
                    0,
                    bound[100 to 0],
                    isOpaqueSwappable = isDepthOnlySwappablePrimitive(Materials.MATERIAL_PRIM_LIT, isDoubleSided = false),
                ) { r, p, mi -> bound[r to p] = mi }
            },
            render = {
                assertEquals(depthOnly, bound[100 to 0])
                assertEquals("curtain_double_sided", bound[200 to 0])
            },
        )
        assertEquals(1, swappedInSceneDepth)
        assertEquals(0, scope.activeSwapCount)
        assertEquals("wall_opaque", bound[100 to 0])
        assertEquals("curtain_double_sided", bound[200 to 0])
    }

    @Test
    fun configureViewLayersDisablesScreenOverlayAndNonCasterLayers() {
        val layerStates = linkedMapOf<Int, Boolean>()
        // Start with all 6 used layers enabled (default, water, mirror, non-caster, screen overlay, mouselook self).
        var visibleLayerMask = WaterRenderLayers.DEFAULT_LAYER_MASK or
            WaterRenderLayers.WATER_LAYER_MASK or
            WaterRenderLayers.NON_CASTER_LAYER_MASK or
            WaterRenderLayers.SCREEN_OVERLAY_LAYER_MASK or
            WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_MASK

        ProjectorShadowPass.configureViewLayers { layer, enabled ->
            layerStates[layer] = enabled
            val bit = 1 shl layer
            visibleLayerMask = if (enabled) {
                visibleLayerMask or bit
            } else {
                visibleLayerMask and bit.inv()
            }
        }

        assertEquals(false, layerStates[WaterRenderLayers.WATER_LAYER])
        assertEquals(false, layerStates[WaterRenderLayers.NON_CASTER_LAYER])
        assertEquals(false, layerStates[WaterRenderLayers.SCREEN_OVERLAY_LAYER])
        assertEquals(false, layerStates[WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER])
        assertFalse(
            "Screen overlay domes must not rasterize into projector shadow maps",
            WaterRenderLayers.screenOverlayVisible(visibleLayerMask),
        )
        assertEquals(WaterRenderLayers.PROJECTOR_SHADOW_VIEW_LAYERS, visibleLayerMask)
    }
}
