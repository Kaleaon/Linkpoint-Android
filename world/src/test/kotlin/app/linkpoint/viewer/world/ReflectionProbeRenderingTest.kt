package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.REFLECTION_PROBE_MAX_AMBIANCE
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Verifies reflection probe visibility suppression in [SharedSceneCuller] (both indexed and
 * list-scan overloads) and indoor IBL attenuation via [IndirectLightManager.resolveEffectiveIblIntensity].
 */
class ReflectionProbeRenderingTest {
    private fun prim(
        localId: Long,
        pos: Vec3 = Vec3(128f, 128f, 25f),
        scale: Vec3 = Vec3(4f, 4f, 4f),
        reflectionProbe: ReflectionProbeParams? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        params = PrimParams(),
        reflectionProbe = reflectionProbe,
    )

    @Test
    fun reflectionProbePrimsAreHiddenByDefaultAndOrdinaryPrimsRemainVisible() {
        val boxProbe = prim(
            localId = 1001L,
            pos = Vec3(128f, 128f, 25f),
            scale = Vec3(16f, 16f, 8f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.1f, isBox = true),
        )
        val sphereProbe = prim(
            localId = 1002L,
            pos = Vec3(132f, 128f, 25f),
            scale = Vec3(6f, 6f, 6f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.0f, isBox = false),
        )
        val solidWall = prim(
            localId = 1003L,
            pos = Vec3(130f, 128f, 25f),
            scale = Vec3(4f, 0.5f, 4f),
            reflectionProbe = null,
        )

        val scene = SceneStore().apply {
            putForTest(boxProbe)
            putForTest(sphereProbe)
            putForTest(solidWall)
        }
        val defaultFilter = RenderDebugFilter()
        assertFalse(defaultFilter.showReflectionProbes)

        // Indexed octree overload
        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = defaultFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val indexedIds = indexed.candidates.map { it.obj.localId }.toSet()
        assertFalse("Box reflection probe must be suppressed in normal mode", boxProbe.localId in indexedIds)
        assertFalse("Sphere reflection probe must be suppressed in normal mode", sphereProbe.localId in indexedIds)
        assertTrue("Ordinary prim without 0x90 must never be hidden", solidWall.localId in indexedIds)

        // List-scan overload
        val scanned = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = defaultFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val scannedIds = scanned.candidates.map { it.obj.localId }.toSet()
        assertFalse("Box reflection probe must be suppressed in list-scan mode", boxProbe.localId in scannedIds)
        assertFalse("Sphere reflection probe must be suppressed in list-scan mode", sphereProbe.localId in scannedIds)
        assertTrue("Ordinary prim without 0x90 must remain visible in list-scan mode", solidWall.localId in scannedIds)

        // Debug/build-mode overlay reveals reflection probes on demand.
        val debugFilter = defaultFilter.copy(showReflectionProbes = true)
        assertTrue(debugFilter.hasActiveOverrides)
        val revealed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = debugFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val revealedIds = revealed.candidates.map { it.obj.localId }.toSet()
        assertTrue("Debug overlay should reveal box probe", boxProbe.localId in revealedIds)
        assertTrue("Debug overlay should reveal sphere probe", sphereProbe.localId in revealedIds)
        assertTrue("Ordinary prim stays visible with debug overlay", solidWall.localId in revealedIds)
    }

    @Test
    fun indoorEnclosingProbeAttenuatesOutdoorSkyIblIntensityByAmbiance() {
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorBaseline = DynamicSH.iblIntensity(ambient, probeScale = 1.0)
        assertTrue("Outdoor baseline IBL should be positive", outdoorBaseline > 0.5f)

        val scene = SceneStore().apply {
            putForTest(
                prim(
                    localId = 2001L,
                    pos = Vec3(100f, 100f, 30f),
                    scale = Vec3(20f, 20f, 10f),
                    reflectionProbe = ReflectionProbeParams(ambiance = 0.4f, isBox = true),
                ),
            )
            putForTest(
                prim(
                    localId = 2002L,
                    pos = Vec3(100f, 100f, 30f),
                    scale = Vec3(6f, 6f, 4f),
                    reflectionProbe = ReflectionProbeParams(ambiance = 0.0f, isBox = true),
                ),
            )
        }

        val tracker = LocalReflectionProbeAmbiance(tauSeconds = 0.2f)

        // 1. Outdoors -> full sky IBL intensity.
        val outdoorProbe = ReflectionProbeEvaluator.findEnclosingProbe(scene, 50f, 50f, 30f)
        val _ = tracker.update(outdoorProbe, dtSeconds = 1f)
        val outdoorIntensity = IndirectLightManager.resolveEffectiveIblIntensity(
            ambient = ambient,
            probeScale = 1.0,
            localProbeAmbiance = tracker.currentAmbiance,
        )
        assertEquals(outdoorBaseline, outdoorIntensity, 1e-4f)

        // 2. Inside outer indoor hall (ambiance = 0.4) -> attenuated to 40%.
        val hallProbe = ReflectionProbeEvaluator.findEnclosingProbe(scene, 108f, 100f, 30f)
        repeat(40) { val _ = tracker.update(hallProbe, dtSeconds = 0.05f) }
        val hallIntensity = IndirectLightManager.resolveEffectiveIblIntensity(
            ambient = ambient,
            probeScale = 1.0,
            localProbeAmbiance = tracker.currentAmbiance,
        )
        assertEquals(outdoorBaseline * 0.4f, hallIntensity, 1e-3f)

        // 3. Inside smaller dark room (ambiance = 0.0) -> outdoor sky IBL fully attenuated to 0.
        val darkRoomProbe = ReflectionProbeEvaluator.findEnclosingProbe(scene, 100f, 100f, 30f)
        repeat(40) { val _ = tracker.update(darkRoomProbe, dtSeconds = 0.05f) }
        val darkIntensity = IndirectLightManager.resolveEffectiveIblIntensity(
            ambient = ambient,
            probeScale = 1.0,
            localProbeAmbiance = tracker.currentAmbiance,
        )
        assertEquals(0f, darkIntensity, 1e-4f)
    }

    @Test
    fun planarMirrorPrimsRemainVisibleWhileNonMirrorProbesStayHidden() {
        val mirrorPrim = prim(
            localId = 3001L,
            pos = Vec3(128f, 130f, 25f),
            scale = Vec3(0.05f, 2f, 2f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0f, isBox = true, isMirror = true),
        )
        val roomProbe = prim(
            localId = 3002L,
            pos = Vec3(128f, 128f, 25f),
            scale = Vec3(12f, 12f, 6f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.1f, isBox = true, isMirror = false),
        )
        val scene = SceneStore().apply {
            putForTest(mirrorPrim)
            putForTest(roomProbe)
        }
        val defaultFilter = RenderDebugFilter()
        val indexedIds = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = defaultFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        ).candidates.map { it.obj.localId }.toSet()

        assertTrue("Planar mirror prim must remain visible in normal mode", mirrorPrim.localId in indexedIds)
        assertFalse("Non-mirror reflection probe must stay hidden in normal mode", roomProbe.localId in indexedIds)

        val scannedIds = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = defaultFilter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        ).candidates.map { it.obj.localId }.toSet()

        assertTrue("Planar mirror prim must remain visible in list-scan mode", mirrorPrim.localId in scannedIds)
        assertFalse("Non-mirror reflection probe must stay hidden in list-scan mode", roomProbe.localId in scannedIds)
    }

    @Test
    fun mirrorBindingLogicGuardsMissingParametersAndUnbindsSafely() {
        val floats = mutableMapOf<String, Float>()
        val matrices = mutableMapOf<String, FloatArray>()
        val textures = mutableMapOf<String, String>()
        val identity = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }

        // Fallback material without mirror parameters -> zero writes, no crash.
        MirrorBindingLogic.applyMirrorParams(
            mirrorTexture = "mirrorTex",
            fallbackTexture = "white",
            mirrorMatrix = identity,
            strength = 1f,
            hasParameter = { false },
            setFloat = { k, v -> floats[k] = v },
            setMat4 = { k, v -> matrices[k] = v },
            setTexture = { k, v -> textures[k] = v },
        )
        assertTrue(floats.isEmpty())
        assertTrue(matrices.isEmpty())
        assertTrue(textures.isEmpty())

        // Full mirror material -> binds texture + matrix + uUseMirrorMap = 1f + uMirrorMaxLod.
        MirrorBindingLogic.applyMirrorParams(
            mirrorTexture = "mirrorTex",
            fallbackTexture = "white",
            mirrorMatrix = identity,
            strength = 0.9f,
            hasParameter = { true },
            setFloat = { k, v -> floats[k] = v },
            setMat4 = { k, v -> matrices[k] = v },
            setTexture = { k, v -> textures[k] = v },
            maxLod = 8f,
        )
        assertEquals(1f, floats[MirrorBindingLogic.PARAM_USE_MIRROR_MAP]!!, 1e-5f)
        assertEquals(0.9f, floats[MirrorBindingLogic.PARAM_MIRROR_STRENGTH]!!, 1e-5f)
        assertEquals(8f, floats[MirrorBindingLogic.PARAM_MIRROR_MAX_LOD]!!, 1e-5f)
        assertEquals("mirrorTex", textures[MirrorBindingLogic.PARAM_MIRROR_MAP])
        assertTrue(MirrorBindingLogic.PARAM_MIRROR_MATRIX in matrices)

        // Unbind before render -> resets uUseMirrorMap = 0f, uMirrorMaxLod = 0f, and binds white placeholder.
        floats.clear()
        matrices.clear()
        textures.clear()
        MirrorBindingLogic.applyMirrorParams(
            mirrorTexture = null,
            fallbackTexture = "white",
            mirrorMatrix = null,
            strength = 1f,
            hasParameter = { true },
            setFloat = { k, v -> floats[k] = v },
            setMat4 = { k, v -> matrices[k] = v },
            setTexture = { k, v -> textures[k] = v },
            maxLod = 8f,
        )
        assertEquals(0f, floats[MirrorBindingLogic.PARAM_USE_MIRROR_MAP]!!, 1e-5f)
        assertEquals(0f, floats[MirrorBindingLogic.PARAM_MIRROR_MAX_LOD]!!, 1e-5f)
        assertEquals("white", textures[MirrorBindingLogic.PARAM_MIRROR_MAP])
        assertTrue(matrices.isEmpty())
    }

    @Test
    fun computeOffscreenMipLevelsHandlesStandardAndEdgeDimensions() {
        assertEquals(1, computeOffscreenMipLevels(0, 0))
        assertEquals(1, computeOffscreenMipLevels(-16, 64))
        assertEquals(1, computeOffscreenMipLevels(1, 1))
        assertEquals(2, computeOffscreenMipLevels(2, 1))
        assertEquals(9, computeOffscreenMipLevels(256, 256))
        assertEquals(10, computeOffscreenMipLevels(512, 256))
        assertEquals(10, computeOffscreenMipLevels(512, 512))
    }

    @Test
    fun planarMirrorBindingStateTracksAndResetsMaxLod() {
        val state = PlanarMirrorBindingState<String>()
        val identity = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }
        assertTrue(state.update("mirrorTex", identity, activeMirrorLocalId = 77L, strength = 1f, maxLod = 9f))
        assertEquals(9f, state.currentMaxLod, 1e-5f)
        // Unchanged maxLod is a no-op.
        assertFalse(state.update("mirrorTex", identity, activeMirrorLocalId = 77L, strength = 1f, maxLod = 9f))
        // Changing maxLod (e.g. after resize or software fallback) triggers an update.
        assertTrue(state.update("mirrorTex", identity, activeMirrorLocalId = 77L, strength = 1f, maxLod = 7f))
        assertEquals(7f, state.currentMaxLod, 1e-5f)
        // Negative maxLod clamps to 0f.
        assertTrue(state.update("mirrorTex", identity, activeMirrorLocalId = 77L, strength = 1f, maxLod = -2f))
        assertEquals(0f, state.currentMaxLod, 1e-5f)
        // Retiring active mirror resets currentMaxLod.
        assertTrue(state.update("mirrorTex", identity, activeMirrorLocalId = 77L, strength = 1f, maxLod = 9f))
        state.onMirrorRetired(77L)
        assertEquals(0f, state.currentMaxLod, 1e-5f)
    }

    @Test
    fun primMirrorMatSupportsPbrFresnelMipmapsNormalsAndWaterFogWithoutPollutingPrimLit() {
        val repoRoot = java.io.File(System.getProperty("user.dir") ?: ".").let { cwd ->
            if (java.io.File(cwd, "materials/prim_mirror.mat").isFile) cwd else cwd.parentFile
        }
        val materialsDir = java.io.File(repoRoot, "materials")
        val rawMirrorMat = java.io.File(materialsDir, "prim_mirror.mat").readText()
        assertTrue("prim_mirror.mat must include pbr_water_fog_params.glsl", "pbr_water_fog_params.glsl" in rawMirrorMat)
        assertTrue("prim_mirror.mat must include pbr_water_fog_helpers.glsl", "pbr_water_fog_helpers.glsl" in rawMirrorMat)
        assertTrue("prim_mirror.mat must include pbr_water_fog.glsl", "pbr_water_fog.glsl" in rawMirrorMat)
        assertTrue("prim_mirror.mat must require tangents", "requires : [ uv0, tangents ]" in rawMirrorMat)
        assertTrue("prim_mirror.mat must use transparent postLightingBlending", "postLightingBlending : transparent" in rawMirrorMat)
        assertTrue("prim_mirror.mat must sample reflection with textureLod", "textureLod(materialParams_uMirrorMap, mirrorRtUv, mirrorLod)" in rawMirrorMat)
        assertTrue("prim_mirror.mat must declare uMirrorMaxLod", "uMirrorMaxLod" in rawMirrorMat)
        assertTrue(
            "prim_mirror.mat must guard unclamped mirrorBaseUv within [0, 1]",
            "mirrorBaseUv.x >= 0.0 && mirrorBaseUv.x <= 1.0 && mirrorBaseUv.y >= 0.0 && mirrorBaseUv.y <= 1.0" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must compute world-space normal delta against geometric normal",
            "vec3 worldNormalDelta = worldNormal - getWorldGeometricNormalVector();" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must project normal delta onto epsilon-normalized uMirrorMatrix XY rows",
            "mirrorRowX / max(length(mirrorRowX), 1e-4)" in rawMirrorMat &&
                "mirrorRowY / max(length(mirrorRowY), 1e-4)" in rawMirrorMat &&
                "clamp(vec2(dot(worldNormalDelta, mirrorAxisX), dot(worldNormalDelta, mirrorAxisY)) * 0.04, vec2(-0.04), vec2(0.04))" in rawMirrorMat,
        )
        assertFalse(
            "prim_mirror.mat must not add raw tangentNormal.xy directly to render-target UVs",
            "tangentNormal.xy" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must clamp perturbed reflection UVs to [0.002, 0.998] before uvToRenderTargetUV",
            "clamp(mirrorBaseUv + normalOffset, vec2(0.002), vec2(0.998))" in rawMirrorMat &&
                "highp vec2 mirrorRtUv = uvToRenderTargetUV(perturbedUv);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must fade mirror strength and blend smoothly at frustum borders",
            "float edgeFade = smoothstep(0.0, 0.06, edgeDist);" in rawMirrorMat &&
                "float mirrorStrength = clamp(materialParams.uMirrorStrength, 0.0, 2.0) * edgeFade;" in rawMirrorMat &&
                "float mirrorBlend = clamp(materialParams.uMirrorStrength, 0.0, 1.0) * edgeFade;" in rawMirrorMat,
        )
        assertTrue("prim_mirror.mat must compute Schlick-roughness Fresnel", "pow(1.0 - mirrorNdotV, 5.0)" in rawMirrorMat)
        assertTrue("prim_mirror.mat must preserve dielectric diffuse baseColor", "material.baseColor = vec4(baseRgb, 1.0);" in rawMirrorMat)
        assertFalse("prim_mirror.mat must not hardcode tint * 0.04 baseColor", "tint * 0.04" in rawMirrorMat)
        assertFalse("prim_mirror.mat must not attenuate material.reflectance", "material.reflectance *=" in rawMirrorMat)
        assertTrue(
            "prim_mirror.mat must attenuate infinite-distance IBL via ambientOcclusion",
            "material.ambientOcclusion *= max(1.0 - mirrorBlend, 0.0);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must apply Lagarde specular AO and Jimenez multi-bounce AO",
            "pbrSpecularAo(mirrorNdotV, surfaceAo, mirrorRoughness * mirrorRoughness)" in rawMirrorMat &&
                "pbrGtaoMultiBounce(mirrorSpecAo, mirrorF0)" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must decouple legacy gloss from specPeak so dark tints keep crisp mirror LOD",
            "float gloss = clamp(materialParams.uSpecExp * normalAlpha, 0.0, 1.0);" in rawMirrorMat,
        )
        assertFalse(
            "prim_mirror.mat must not multiply legacy gloss by specPeak",
            "materialParams.uSpecExp * normalAlpha * specPeak" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must keep specPeak in legacy reflectance",
            "material.reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must normalize legacy specular chromaticity with specPeak guard",
            "vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must wire linearized specChroma into material.specularColorFactor in legacy branch and vec3(1.0) in glTF branch",
            "material.specularColorFactor = srgbToLinear(clamp(specChroma, 0.0, 1.0));" in rawMirrorMat &&
                "material.specularColorFactor = vec3(1.0);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must apply material.specularColorFactor to dielectricF0 before computing mirrorF0",
            "vec3 mirrorDielectricF0 = min(vec3(dielectricF0) * material.specularColorFactor, vec3(1.0));" in rawMirrorMat &&
                "vec3 mirrorF0 = mix(mirrorDielectricF0, material.baseColor.rgb, material.metallic);" in rawMirrorMat,
        )
        assertTrue(
            "prim_mirror.mat must restore dielectric diffuse IBL via 2-band SH",
            "uIblDiffuseSh0" in rawMirrorMat &&
                "uIblDiffuseSh3" in rawMirrorMat &&
                "(mirrorDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, mirrorDiffuseColor) * mirrorBlend" in rawMirrorMat,
        )

        for (nonMirror in listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat")) {
            val content = java.io.File(materialsDir, nonMirror).readText()
            assertFalse("$nonMirror must not declare uMirrorMap", "uMirrorMap" in content)
            assertFalse("$nonMirror must not declare uMirrorMatrix", "uMirrorMatrix" in content)
        }
    }

    @Test
    fun indirectLightStateSwitchesBetweenLocalProbeShAndOutdoorSkyShCleanly() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val skyShNoon = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) floatArrayOf(0.08f, 0.14f, 0.35f)[it] else 0f }
        val skyShSunset = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) floatArrayOf(0.32f, 0.16f, 0.09f)[it] else 0f }
        val indoorWarmSh = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) floatArrayOf(0.45f, 0.25f, 0.08f)[it] else 0.01f }

        // 1. Initial outdoor environment sync installs outdoor sky cubemap + outdoor sky SH.
        val initDecision = state.planEnvironmentUpdate(
            sh = skyShNoon,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        )
        assertTrue(initDecision is IndirectLightState.UpdateDecision.Rebuild)
        val initRebuild = initDecision as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("skyCube", initRebuild.reflections)
        assertEquals(skyShNoon[2], initRebuild.sh[2], 1e-6f)
        assertFalse(state.isUsingLocalProbeSh)
        state.onLightBuilt(initRebuild.shFingerprint, initRebuild.reflections, initRebuild.intensity)

        // 2. Entering a ready local probe switches to local probe cubemap + indoor warm SH.
        val enterDecision = state.planReflectionsUpdate(
            reflections = "localProbeCube",
            shOverride = indoorWarmSh,
        )
        assertTrue(enterDecision is IndirectLightState.UpdateDecision.Rebuild)
        val enterRebuild = enterDecision as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("localProbeCube", enterRebuild.reflections)
        assertEquals(indoorWarmSh[0], enterRebuild.sh[0], 1e-6f)
        assertEquals(indoorWarmSh[2], enterRebuild.sh[2], 1e-6f)
        assertTrue(state.isUsingLocalProbeSh)
        state.onLightBuilt(enterRebuild.shFingerprint, enterRebuild.reflections, enterRebuild.intensity)

        // 3. 1 Hz environment sync updates stored outdoor sky SH (to sunset) WITHOUT clobbering indoor SH.
        val syncWhileIndoors = state.planEnvironmentUpdate(
            sh = skyShSunset,
            ambient = ambient,
            reflections = "localProbeCube",
            probeScale = 1.0,
            localProbeAmbiance = 0.5f,
        )
        // SH and reflections are unchanged; only intensity updates in place for localProbeAmbiance = 0.5.
        assertTrue(syncWhileIndoors is IndirectLightState.UpdateDecision.UpdateIntensityOnly)
        val indoorIntensity = (syncWhileIndoors as IndirectLightState.UpdateDecision.UpdateIntensityOnly).intensity
        assertEquals(
            IndirectLightManager.resolveEffectiveIblIntensity(ambient, 1.0, 0.5f),
            indoorIntensity,
            1e-5f,
        )
        assertTrue(state.isUsingLocalProbeSh)
        state.onIntensityUpdated(indoorIntensity)

        // 4. Exiting the local probe restores the latest outdoor sky SH (sunset) immediately without waiting for 1 Hz sync.
        val exitDecision = state.planReflectionsUpdate(
            reflections = "skyCube",
            shOverride = null,
        )
        assertTrue(exitDecision is IndirectLightState.UpdateDecision.Rebuild)
        val exitRebuild = exitDecision as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("skyCube", exitRebuild.reflections)
        assertEquals(skyShSunset[0], exitRebuild.sh[0], 1e-6f)
        assertEquals(skyShSunset[1], exitRebuild.sh[1], 1e-6f)
        assertEquals(skyShSunset[2], exitRebuild.sh[2], 1e-6f)
        assertFalse(state.isUsingLocalProbeSh)
        state.onLightBuilt(exitRebuild.shFingerprint, exitRebuild.reflections, exitRebuild.intensity)

        // 5. Local probe without ready SH (shOverride = null) binds local cubemap and falls back to outdoor SH cleanly.
        val fallbackDecision = state.planReflectionsUpdate(
            reflections = "localProbeNoSh",
            shOverride = null,
        )
        assertTrue(fallbackDecision is IndirectLightState.UpdateDecision.Rebuild)
        val fallbackRebuild = fallbackDecision as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("localProbeNoSh", fallbackRebuild.reflections)
        assertEquals(skyShSunset[0], fallbackRebuild.sh[0], 1e-6f)
        assertFalse(state.isUsingLocalProbeSh)
    }

    @Test
    fun planarMirrorPassScopeUnbindsBeforePanoramaAndStereoRenderCallbacks() {
        val panoramaEvents = mutableListOf<String>()
        PlanarReflectionPassScope.renderPanoramaPass(
            unbindPlanarReflection = { panoramaEvents += "unbindPlanarMirror" },
            renderPanoramaView = { panoramaEvents += "renderPanoramaView" },
        )
        assertEquals(
            listOf("unbindPlanarMirror", "renderPanoramaView"),
            panoramaEvents,
        )

        val stereoEvents = mutableListOf<String>()
        PlanarReflectionPassScope.renderStereoPass(
            unbindPlanarReflection = { stereoEvents += "unbindPlanarMirror" },
            renderStereoEyes = {
                stereoEvents += "renderLeftEye"
                stereoEvents += "renderRightEye"
            },
        )
        assertEquals(
            listOf("unbindPlanarMirror", "renderLeftEye", "renderRightEye"),
            stereoEvents,
        )
    }

    @Test
    fun planarMirrorUnbindIsIdempotentAndResetsTrackingToTriggerFreshMonoRedraw() {
        val bindingState = PlanarMirrorBindingState<String>()
        val identity = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }
        val mirrorLocalId = 4001L
        val pose = CameraPose(
            eye = Vec3(128f, 124f, 26f),
            center = Vec3(128f, 130f, 26f),
            up = Vec3(0f, 0f, 1f),
        )

        // Bind a mono planar mirror frame.
        assertTrue(
            "Initial mono mirror bind should report a state change",
            bindingState.update(
                texture = "mirrorTex",
                mirrorMatrix = identity,
                activeMirrorLocalId = mirrorLocalId,
            ),
        )
        assertTrue(bindingState.hasBoundMirror)

        var planarMirrorWasActive = true
        var planarMirrorLastLocalId: Long? = mirrorLocalId
        var planarMirrorFramesSinceRedraw = 1
        var gpuUnbindWrites = 0

        fun unbindForNonMonoPass() {
            if (bindingState.update(texture = null, mirrorMatrix = null, activeMirrorLocalId = null)) {
                gpuUnbindWrites++
            }
            planarMirrorWasActive = false
            planarMirrorLastLocalId = null
            planarMirrorFramesSinceRedraw = 0
        }

        // First panorama/stereo unbind clears binding and writes once; repeated unbinds are no-ops.
        PlanarReflectionPassScope.renderPanoramaPass(
            unbindPlanarReflection = { unbindForNonMonoPass() },
            renderPanoramaView = { assertFalse(bindingState.hasBoundMirror) },
        )
        assertEquals(1, gpuUnbindWrites)
        assertFalse(bindingState.hasBoundMirror)
        assertFalse(planarMirrorWasActive)
        assertNull(planarMirrorLastLocalId)
        assertEquals(0, planarMirrorFramesSinceRedraw)

        // Subsequent panorama faces / stereo frames skip redundant GPU writes.
        repeat(5) {
            PlanarReflectionPassScope.renderStereoPass(
                unbindPlanarReflection = { unbindForNonMonoPass() },
                renderStereoEyes = { assertFalse(bindingState.hasBoundMirror) },
            )
        }
        assertEquals("Repeated unbind calls must be idempotent", 1, gpuUnbindWrites)

        // Returning to mono mode with the same stationary pose and an intact target must redraw
        // immediately because planarMirrorWasActive was reset to false.
        assertTrue(
            "Resetting planarMirrorWasActive to false must force a fresh mono redraw even when target stays allocated",
            FilamentRenderPolicy.shouldRedrawPlanarMirrorPass(
                hasValidTarget = true,
                wasActivePreviousFrame = planarMirrorWasActive,
                framesSinceLastRedraw = planarMirrorFramesSinceRedraw,
                previousMirrorLocalId = planarMirrorLastLocalId,
                currentMirrorLocalId = mirrorLocalId,
                previousPose = pose,
                currentPose = pose,
                structuralVersionChanged = false,
                moderateLoad = false,
            ),
        )
    }

    @Test
    fun monoOffscreenTargetSizeCoordinatorResizesAcrossExternalOnlyTransitionsAndIgnoresInvalidDimensions() {
        val coordinator = MonoOffscreenTargetSizeCoordinator()
        val resized = mutableListOf<Pair<Int, Int>>()

        // Non-positive dimensions are ignored safely.
        assertFalse(
            coordinator.syncIfNeeded(0, 1080, targetsHaveViewportSize = false) { w, h ->
                resized += w to h
            },
        )
        assertTrue(resized.isEmpty())

        // Primary surfaceChanged records primary viewport size.
        coordinator.recordSize(1080, 2400)
        assertEquals(1080, coordinator.width)
        assertEquals(2400, coordinator.height)

        // Primary mono frame at matching size with valid targets is a no-op.
        assertFalse(
            coordinator.syncIfNeeded(1080, 2400, targetsHaveViewportSize = true) { w, h ->
                resized += w to h
            },
        )
        assertTrue(resized.isEmpty())

        // Entering external-display-only mode resizes offscreen targets to external dimensions.
        assertTrue(
            coordinator.syncIfNeeded(1920, 1080, targetsHaveViewportSize = true) { w, h ->
                resized += w to h
            },
        )
        assertEquals(listOf(1920 to 1080), resized)
        assertEquals(1920, coordinator.width)
        assertEquals(1080, coordinator.height)

        // Steady external-only frame with matching dimensions does not resize redundantly.
        assertFalse(
            coordinator.syncIfNeeded(1920, 1080, targetsHaveViewportSize = true) { w, h ->
                resized += w to h
            },
        )
        assertEquals(1, resized.size)

        // Resizing the external display resizes offscreen targets to the new dimensions.
        assertTrue(
            coordinator.syncIfNeeded(2560, 1440, targetsHaveViewportSize = true) { w, h ->
                resized += w to h
            },
        )
        assertEquals(listOf(1920 to 1080, 2560 to 1440), resized)

        // Returning to primary surface resizes offscreen targets back to primary dimensions.
        assertTrue(
            coordinator.syncIfNeeded(1080, 2400, targetsHaveViewportSize = true) { w, h ->
                resized += w to h
            },
        )
        assertEquals(listOf(1920 to 1080, 2560 to 1440, 1080 to 2400), resized)

        // Even with matching dimensions, missing target viewport size forces a resize.
        assertTrue(
            coordinator.syncIfNeeded(1080, 2400, targetsHaveViewportSize = false) { w, h ->
                resized += w to h
            },
        )
        assertEquals(4, resized.size)
    }

    @Test
    fun detachLocalProbeBeforeReleaseRestoresOutdoorSkyOrDestroysIblAccordingToDynamicSkyIbl() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val skySh = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[it] else 0f }
        val localSh = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) floatArrayOf(0.45f, 0.25f, 0.10f)[it] else 0.01f }

        val init = state.planEnvironmentUpdate(
            sh = skySh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)
        val enter = state.planReflectionsUpdate("localCube", shOverride = localSh) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(enter.shFingerprint, enter.reflections, enter.intensity)
        assertTrue(state.isUsingLocalProbeSh)

        // dynamicSkyIbl == true -> clears local probe and restores outdoor sky cubemap + SH.
        val events = mutableListOf<String>()
        var iblInstalled = true
        detachLocalProbeBeforeRelease(
            hasActiveLocalProbe = true,
            dynamicSkyIbl = true,
            iblInstalled = iblInstalled,
            clearActiveLocalProbe = { events += "clear" },
            restoreOutdoorReflections = {
                val decision = state.planReflectionsUpdate("skyCube", shOverride = null)
                assertTrue(decision is IndirectLightState.UpdateDecision.Rebuild)
                val rebuild = decision as IndirectLightState.UpdateDecision.Rebuild
                assertEquals("skyCube", rebuild.reflections)
                assertEquals(skySh[2], rebuild.sh[2], 1e-6f)
                state.onLightBuilt(rebuild.shFingerprint, rebuild.reflections, rebuild.intensity)
                events += "restore"
            },
            destroyIndirectLight = {
                iblInstalled = false
                state.reset()
                events += "destroy"
            },
        )
        assertEquals(listOf("clear", "restore"), events)
        assertFalse(state.isUsingLocalProbeSh)
        assertTrue(iblInstalled)

        // Inactive probe with dynamicSkyIbl == true -> no-op.
        events.clear()
        detachLocalProbeBeforeRelease(
            hasActiveLocalProbe = false,
            dynamicSkyIbl = true,
            iblInstalled = iblInstalled,
            clearActiveLocalProbe = { events += "clear" },
            restoreOutdoorReflections = { events += "restore" },
            destroyIndirectLight = { events += "destroy" },
        )
        assertTrue(events.isEmpty())

        // dynamicSkyIbl == false with installed IBL -> clears local probe and destroys IndirectLight.
        events.clear()
        detachLocalProbeBeforeRelease(
            hasActiveLocalProbe = true,
            dynamicSkyIbl = false,
            iblInstalled = iblInstalled,
            clearActiveLocalProbe = { events += "clear" },
            restoreOutdoorReflections = { events += "restore" },
            destroyIndirectLight = {
                iblInstalled = false
                state.reset()
                events += "destroy"
            },
        )
        assertEquals(listOf("clear", "destroy"), events)
        assertFalse(iblInstalled)
        assertNull(state.boundReflections)
    }

    @Test
    fun shouldThrottleEnvironmentSyncBypassesOneHzThrottleOnDynamicSkyIblToggle() {
        val t0 = 10_000_000_000L

        // First sync (lastEnvNanos == 0L) never throttles.
        assertFalse(
            shouldThrottleEnvironmentSync(
                nowNanos = t0,
                lastEnvNanos = 0L,
                lastSyncedDynamicSkyIbl = null,
                dynamicSkyIbl = true,
            ),
        )

        // Same dynamicSkyIbl within 1s is throttled.
        assertTrue(
            shouldThrottleEnvironmentSync(
                nowNanos = t0 + 16_000_000L,
                lastEnvNanos = t0,
                lastSyncedDynamicSkyIbl = true,
                dynamicSkyIbl = true,
            ),
        )

        // Flipping dynamicSkyIbl true -> false immediately bypasses the 1 Hz throttle.
        assertFalse(
            shouldThrottleEnvironmentSync(
                nowNanos = t0 + 33_000_000L,
                lastEnvNanos = t0,
                lastSyncedDynamicSkyIbl = true,
                dynamicSkyIbl = false,
            ),
        )

        // Once false is recorded, subsequent frames within 1s throttle again.
        val t1 = t0 + 33_000_000L
        assertTrue(
            shouldThrottleEnvironmentSync(
                nowNanos = t1 + 16_000_000L,
                lastEnvNanos = t1,
                lastSyncedDynamicSkyIbl = false,
                dynamicSkyIbl = false,
            ),
        )

        // Flipping dynamicSkyIbl false -> true immediately bypasses the 1 Hz throttle.
        assertFalse(
            shouldThrottleEnvironmentSync(
                nowNanos = t1 + 33_000_000L,
                lastEnvNanos = t1,
                lastSyncedDynamicSkyIbl = false,
                dynamicSkyIbl = true,
            ),
        )

        // After 1 second with unchanged dynamicSkyIbl, normal periodic sync proceeds.
        val t2 = t1 + 33_000_000L
        assertFalse(
            shouldThrottleEnvironmentSync(
                nowNanos = t2 + ENVIRONMENT_SYNC_INTERVAL_NS,
                lastEnvNanos = t2,
                lastSyncedDynamicSkyIbl = true,
                dynamicSkyIbl = true,
            ),
        )
    }

    @Test
    fun indirectLightStateInterpolatesThreeBandShAndCrossFadesAcrossEntrySwitchAndExit() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[i] else 0.0f }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.50f, 0.25f, 0.05f)[i] else 0.02f }
        val roomBSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.15f, 0.45f, 0.20f)[i] else -0.01f }

        // 1. Install initial outdoor IBL.
        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        // 2. Enter Room A with 0.35s temporal cross-fade -> does NOT snap on the first frame.
        val enterStart = state.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertTrue(state.isTransitioning)
        assertTrue("Entering probe should not immediately snap SH to roomASh", state.effectiveSh()!![0] < 0.20f)
        if (enterStart is IndirectLightState.UpdateDecision.Rebuild) {
            state.onLightBuilt(enterStart.shFingerprint, enterStart.reflections, enterStart.intensity)
        }

        // Advance to ~quarter way (0.0875s): SH is strictly between outdoorSh and roomASh, still holding skyCube.
        val quarter = state.stepTransition(0.0875f)
        assertTrue(quarter is IndirectLightState.UpdateDecision.Rebuild)
        val quarterRebuild = quarter as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("skyCube", quarterRebuild.reflections)
        assertTrue(quarterRebuild.sh[0] > outdoorSh[0] && quarterRebuild.sh[0] < roomASh[0])
        assertTrue(state.specularCrossFadeWeight < 1f)
        state.onLightBuilt(quarterRebuild.shFingerprint, quarterRebuild.reflections, quarterRebuild.intensity)

        // Advance past midpoint (another 0.12s -> 0.2075s): cubemap hands off to roomACube, SH continues blending.
        val pastMid = state.stepTransition(0.12f)
        assertTrue(pastMid is IndirectLightState.UpdateDecision.Rebuild)
        val pastMidRebuild = pastMid as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("roomACube", pastMidRebuild.reflections)
        assertTrue(pastMidRebuild.sh[0] > quarterRebuild.sh[0] && pastMidRebuild.sh[0] < roomASh[0])
        state.onLightBuilt(pastMidRebuild.shFingerprint, pastMidRebuild.reflections, pastMidRebuild.intensity)

        // Finish transition (another 0.20s -> >= 0.35s): settles exactly on roomASh & roomACube.
        val doneEnter = state.stepTransition(0.20f)
        assertTrue(doneEnter is IndirectLightState.UpdateDecision.Rebuild)
        val doneEnterRebuild = doneEnter as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("roomACube", doneEnterRebuild.reflections)
        assertEquals(roomASh[0], doneEnterRebuild.sh[0], 1e-5f)
        assertEquals(roomASh[2], doneEnterRebuild.sh[2], 1e-5f)
        assertFalse(state.isTransitioning)
        assertEquals(1f, state.specularCrossFadeWeight, 1e-5f)
        state.onLightBuilt(doneEnterRebuild.shFingerprint, doneEnterRebuild.reflections, doneEnterRebuild.intensity)

        // 3. Room-to-room switch (Room A -> Room B): interpolates smoothly without snapping.
        val _ = state.planReflectionsUpdate(
            reflections = "roomBCube",
            shOverride = roomBSh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertTrue(state.isTransitioning)
        val midSwitch = state.stepTransition(0.175f) as IndirectLightState.UpdateDecision.Rebuild
        assertTrue(midSwitch.sh[1] > roomASh[1] && midSwitch.sh[1] < roomBSh[1])
        state.onLightBuilt(midSwitch.shFingerprint, midSwitch.reflections, midSwitch.intensity)
        val doneSwitch = state.stepTransition(0.20f) as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("roomBCube", doneSwitch.reflections)
        assertEquals(roomBSh[1], doneSwitch.sh[1], 1e-5f)
        state.onLightBuilt(doneSwitch.shFingerprint, doneSwitch.reflections, doneSwitch.intensity)

        // 4. Exit Room B back to outdoors: interpolates smoothly back to outdoorSh & skyCube.
        val _ = state.planReflectionsUpdate(
            reflections = "skyCube",
            shOverride = null,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        val midExit = state.stepTransition(0.10f) as IndirectLightState.UpdateDecision.Rebuild
        assertTrue(midExit.sh[2] > roomBSh[2] && midExit.sh[2] < outdoorSh[2])
        state.onLightBuilt(midExit.shFingerprint, midExit.reflections, midExit.intensity)
        val doneExit = state.stepTransition(0.30f) as IndirectLightState.UpdateDecision.Rebuild
        assertEquals("skyCube", doneExit.reflections)
        assertEquals(outdoorSh[2], doneExit.sh[2], 1e-5f)
        assertFalse(state.isTransitioning)

        // 5. Retiring cubemap during an in-flight transition snaps reflections away immediately.
        state.onLightBuilt(doneExit.shFingerprint, doneExit.reflections, doneExit.intensity)
        val _ = state.planReflectionsUpdate("roomACube", roomASh, transitionSeconds = 0.35f)
        val snapped = state.snapReflectionsIfRetiring(listOf("skyCube"), fallbackReflections = "fallbackSky")
        assertTrue(snapped is IndirectLightState.UpdateDecision.Rebuild)
        assertEquals("roomACube", (snapped as IndirectLightState.UpdateDecision.Rebuild).reflections)
    }

    @Test
    fun localProbeShReadbackMipLevelScalesWithCubemapLevels() {
        assertEquals(5, LocalProbeCapturePass.computeShReadbackMipLevel(7))
        assertEquals(6, LocalProbeCapturePass.computeShReadbackMipLevel(8))
        assertEquals(7, LocalProbeCapturePass.computeShReadbackMipLevel(9))
    }

    @Test
    fun localBoxProbeBindingDefaultsAndUnbindsActiveAndRetiredInstancesToWhiteCubemap() {
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val noCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { false }
        val state = LocalBoxProbeBindingState<String>()

        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(100f, 100f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(6f, 5f, 3f),
            maxMipLevel = 7f,
            iblIntensity = 1.2f,
            weight = 1f,
        )
        assertEquals(Vec3(1f, 0f, 0f), uniforms.axisX)
        assertEquals(Vec3(0f, 1f, 0f), uniforms.axisY)
        assertEquals(Vec3(0f, 0f, 1f), uniforms.axisZ)

        // Active bind sets cubemap + box uniforms.
        val boundFloats = mutableMapOf<String, Float>()
        val boundCubemaps = mutableMapOf<String, String>()
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
            state.update("probeCube_128", uniforms),
        )
        assertTrue(state.hasBoundProbe)
        assertTrue(state.referencesAny(listOf("probeCube_128")))
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = "probeCube_128",
            fallbackCubemap = "whiteCubemap",
            uniforms = uniforms,
            caps = allCaps,
            setFloat = { k, v -> boundFloats[k] = v },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { _, _, _, _, _ -> },
            setCubemap = { k, v -> boundCubemaps[k] = v },
        )
        assertEquals("probeCube_128", boundCubemaps[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(1f, boundFloats[LocalBoxProbeBindingLogic.PARAM_WEIGHT]!!, 1e-5f)

        // Default / sphere fallback (null texture) binds whiteCubemap with weight 0.
        boundFloats.clear()
        boundCubemaps.clear()
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = null,
            fallbackCubemap = "whiteCubemap",
            uniforms = null,
            caps = allCaps,
            setFloat = { k, v -> boundFloats[k] = v },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { _, _, _, _, _ -> },
            setCubemap = { k, v -> boundCubemaps[k] = v },
        )
        assertEquals("whiteCubemap", boundCubemaps[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, boundFloats[LocalBoxProbeBindingLogic.PARAM_WEIGHT]!!, 1e-5f)

        // Unbinding before deferred destruction rebinds BOTH active and retired MaterialInstances to whiteCubemap.
        data class FakeMi(val id: String, val alive: Boolean, val hasBoxParams: Boolean)
        val activeMis = listOf(FakeMi("lit1", true, true), FakeMi("litDead", false, true))
        val retiredMis = listOf(FakeMi("retiredLit1", true, true), FakeMi("retiredNoParams", true, false))
        val reboundMaps = mutableMapOf<String, String>()
        val reboundWeights = mutableMapOf<String, Float>()

        val count = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
            activeInstances = activeMis,
            retiredInstances = retiredMis,
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { it.alive },
            capsFor = { if (it.hasBoxParams) allCaps else noCaps },
            setFloat = { mi, _, v -> reboundWeights[mi.id] = v },
            setCubemap = { mi, _, tex -> reboundMaps[mi.id] = tex },
        )
        assertEquals(2, count)
        assertEquals("whiteCubemap", reboundMaps["lit1"])
        assertEquals("whiteCubemap", reboundMaps["retiredLit1"])
        assertEquals(0f, reboundWeights["lit1"]!!, 1e-5f)
        assertEquals(0f, reboundWeights["retiredLit1"]!!, 1e-5f)
        assertFalse("litDead" in reboundMaps)
        assertFalse("retiredNoParams" in reboundMaps)
    }

    @Test
    fun boxProbeRadianceScaleIsDecoupledFromSkyShMultiplierAndClampedToUnitRange() {
        // Default auto-adjust sky (probeScale = 1.0) yields calibrated 1.0 scene-referred scale,
        // NOT DynamicSH.IBL_INTENSITY_FACTOR (4.0f).
        assertEquals(1f, LocalBoxProbeBindingLogic.resolveRadianceScale(1.0), 1e-5f)
        assertEquals(0.25f, LocalBoxProbeBindingLogic.resolveRadianceScale(0.5), 1e-5f)
        assertEquals(0f, LocalBoxProbeBindingLogic.resolveRadianceScale(0.0), 1e-5f)
        assertEquals(0f, LocalBoxProbeBindingLogic.resolveRadianceScale(-0.5), 1e-5f)
        assertEquals(1f, LocalBoxProbeBindingLogic.resolveRadianceScale(2.5), 1e-5f)
        assertEquals(1f, LocalBoxProbeBindingLogic.resolveRadianceScale(Double.NaN), 1e-5f)
        assertEquals(1f, LocalBoxProbeBindingLogic.resolveRadianceScale(Double.POSITIVE_INFINITY), 1e-5f)

        // IndirectLightState exposes the latest sky probeScale without changing outdoor IBL behavior.
        val state = IndirectLightState<String>()
        assertEquals(1.0, state.skyProbeScale, 1e-6)
        val skySh = FloatArray(DynamicSH.SH_COEFFS) { if (it < 3) 0.2f else 0f }
        val _ = state.planEnvironmentUpdate(
            sh = skySh,
            ambient = floatArrayOf(1f, 1f, 1f),
            reflections = "skyCube",
            probeScale = 0.6,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        )
        assertEquals(0.6, state.skyProbeScale, 1e-6)
        assertEquals(0.36f, LocalBoxProbeBindingLogic.resolveRadianceScale(state.skyProbeScale), 1e-5f)
    }

    @Test
    fun localBoxProbeBindingStateComputesMinimalDeltaForWeightParamsGeometryTextureSwapAndUnbind() {
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val state = LocalBoxProbeBindingState<String>()
        val baseUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(100f, 100f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(6f, 5f, 3f),
            maxMipLevel = 7f,
            iblIntensity = 1f,
            weight = 1f,
        )

        val writtenParams = mutableListOf<String>()
        val writtenFloats = mutableMapOf<String, Float>()
        val writtenCubemaps = mutableMapOf<String, String>()

        fun applyDelta(
            texture: String?,
            uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) {
            writtenParams.clear()
            writtenFloats.clear()
            writtenCubemaps.clear()
            LocalBoxProbeBindingLogic.applyBoxProbeParams(
                probeTexture = texture,
                fallbackCubemap = "whiteCubemap",
                uniforms = uniforms,
                caps = allCaps,
                delta = delta,
                setFloat = { k, v ->
                    writtenParams += k
                    writtenFloats[k] = v
                },
                setFloat3 = { k, _, _, _ -> writtenParams += k },
                setFloat4 = { k, _, _, _, _ -> writtenParams += k },
                setCubemap = { k, v ->
                    writtenParams += k
                    writtenCubemaps[k] = v
                },
            )
        }

        // 1. Initial bind (inactive -> active) writes all 8 parameters.
        val initDelta = state.update("probeA", baseUniforms)
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, initDelta)
        applyDelta(state.currentTexture, state.currentUniforms, initDelta)
        assertEquals(8, writtenParams.size)

        // 2. Stationary frame -> NONE (0 JNI writes).
        val stationaryDelta = state.update("probeA", baseUniforms)
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, stationaryDelta)
        assertFalse(stationaryDelta.hasChanges)
        applyDelta(state.currentTexture, state.currentUniforms, stationaryDelta)
        assertTrue(writtenParams.isEmpty())

        // 3. Weight-only change during 0.35s cross-fade -> 1 float JNI write (87.5% reduction).
        val fadedUniforms = baseUniforms.copy(weight = 0.65f)
        val weightOnlyDelta = state.update("probeA", fadedUniforms)
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            weightOnlyDelta,
        )
        applyDelta(state.currentTexture, state.currentUniforms, weightOnlyDelta)
        assertEquals(listOf(LocalBoxProbeBindingLogic.PARAM_WEIGHT), writtenParams)
        assertEquals(0.65f, writtenFloats[LocalBoxProbeBindingLogic.PARAM_WEIGHT]!!, 1e-5f)

        // 4. Params-only change (iblIntensity / maxMipLevel) -> 1 float4 JNI write.
        val paramsChangedUniforms = fadedUniforms.copy(iblIntensity = 0.5f)
        val paramsOnlyDelta = state.update("probeA", paramsChangedUniforms)
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeParams = true),
            paramsOnlyDelta,
        )
        applyDelta(state.currentTexture, state.currentUniforms, paramsOnlyDelta)
        assertEquals(listOf(LocalBoxProbeBindingLogic.PARAM_PARAMS), writtenParams)

        // 5. Geometry-only change (center / axes / halfExtents) -> 5 float3 JNI writes only.
        val movedUniforms = paramsChangedUniforms.copy(center = Vec3(101f, 100f, 30f))
        val geomOnlyDelta = state.update("probeA", movedUniforms)
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeGeometry = true),
            geomOnlyDelta,
        )
        applyDelta(state.currentTexture, state.currentUniforms, geomOnlyDelta)
        assertEquals(
            listOf(
                LocalBoxProbeBindingLogic.PARAM_CENTER,
                LocalBoxProbeBindingLogic.PARAM_AXIS_X,
                LocalBoxProbeBindingLogic.PARAM_AXIS_Y,
                LocalBoxProbeBindingLogic.PARAM_AXIS_Z,
                LocalBoxProbeBindingLogic.PARAM_HALF_EXTENTS,
            ),
            writtenParams,
        )

        // 6. Texture-swap only -> 1 cubemap JNI write only.
        val swapDelta = state.update("probeB", movedUniforms)
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeMap = true),
            swapDelta,
        )
        applyDelta(state.currentTexture, state.currentUniforms, swapDelta)
        assertEquals(listOf(LocalBoxProbeBindingLogic.PARAM_MAP), writtenParams)
        assertEquals("probeB", writtenCubemaps[LocalBoxProbeBindingLogic.PARAM_MAP])

        // 7. Sub-epsilon geometry drift across weight-only frames still triggers once cumulative drift > 1e-3f.
        val drift1 = movedUniforms.copy(weight = 0.95f, center = Vec3(101.0006f, 100f, 30f))
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            state.update("probeB", drift1),
        )
        val drift2 = drift1.copy(center = Vec3(101.0012f, 100f, 30f))
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeGeometry = true),
            state.update("probeB", drift2),
        )

        // 8. Full-unbind transition -> UNBIND (whiteCubemap + weight 0f); repeated unbind is NONE.
        val unbindDelta = state.update(null, null)
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND, unbindDelta)
        assertFalse(state.hasBoundProbe)
        applyDelta(state.currentTexture, state.currentUniforms, unbindDelta)
        assertEquals(
            listOf(LocalBoxProbeBindingLogic.PARAM_MAP, LocalBoxProbeBindingLogic.PARAM_WEIGHT),
            writtenParams,
        )
        assertEquals("whiteCubemap", writtenCubemaps[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, writtenFloats[LocalBoxProbeBindingLogic.PARAM_WEIGHT]!!, 1e-5f)
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, state.update(null, null))
    }

    @Test
    fun indirectLightStateStepTransitionIsCadenceGatedWithMandatoryMidpointAndCompletionKeyframes() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[i] else 0.0f }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.60f, 0.35f, 0.05f)[i] else 0.04f }

        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val startDecision = state.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertTrue(startDecision is IndirectLightState.UpdateDecision.NoOp)
        assertTrue(state.isTransitioning)

        val dt = 1f / 60f
        var rebuildCount = 0
        var midpointHandoffFrame = -1
        var finalRebuild: IndirectLightState.UpdateDecision.Rebuild<String>? = null

        for (frame in 1..21) {
            val decision = state.stepTransition(dt)
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                rebuildCount++
                if (midpointHandoffFrame == -1 && decision.reflections == "roomACube") {
                    midpointHandoffFrame = frame
                }
                finalRebuild = decision
                state.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
            }
        }

        assertTrue("Expected <= 6 IBL rebuilds across 21 frames at 60 Hz, got $rebuildCount", rebuildCount <= 6)
        assertEquals("Midpoint cubemap handoff must occur on the first frame with progress >= 0.5", 11, midpointHandoffFrame)
        assertFalse("Transition must complete by frame 21", state.isTransitioning)
        assertEquals(1f, state.specularCrossFadeWeight, 1e-5f)
        val settled = finalRebuild!!
        assertEquals("roomACube", settled.reflections)
        for (i in 0 until DynamicSH.SH_COEFFS) {
            assertEquals("Final SH[$i] must match target exactly", roomASh[i], settled.sh[i], 1e-5f)
        }

        // Non-transition 1 Hz environment syncs remain ungated at DynamicSH.SH_FINGERPRINT_QUANTUM (0.002f).
        val exitSnap = state.planReflectionsUpdate("skyCube", shOverride = null, transitionSeconds = 0f)
            as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(exitSnap.shFingerprint, exitSnap.reflections, exitSnap.intensity)

        val nudgedSkySh = outdoorSh.copyOf().also { it[0] += DynamicSH.SH_FINGERPRINT_QUANTUM * 2f }
        val envSync = state.planEnvironmentUpdate(
            sh = nudgedSkySh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        )
        assertTrue("Non-transition environment sync must rebuild immediately without cadence delay", envSync is IndirectLightState.UpdateDecision.Rebuild)
    }

    @Test
    fun indirectLightStateKeepsBlendedShSynchronizedAcrossCadenceGatedNoOpAndAmbianceUpdates() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i ->
            if (i < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[i] else 0.0f
        }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { i ->
            if (i < 3) floatArrayOf(0.60f, 0.35f, 0.05f)[i] else 0.04f
        }

        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val startDecision = state.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertTrue(startDecision is IndirectLightState.UpdateDecision.NoOp)

        var lastInstalledSh = outdoorSh.copyOf()
        var lastInstalledIntensity = init.intensity
        val diffuseOut = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)
        val dt = 1f / 60f
        var cadenceNoOpFrames = 0
        var ambianceUpdates = 0
        var rebuildFrames = 0

        fun assertDiffuseShMatchesInstalled(label: String) {
            val activeSh = state.effectiveSh()
            assertNotNull("$label: effectiveSh must be non-null", activeSh)
            for (i in 0 until DynamicSH.SH_COEFFS) {
                assertEquals("$label: effectiveSh[$i]", lastInstalledSh[i], activeSh!![i], 1e-6f)
            }
            state.copyActiveDiffuseShIrradiance(diffuseOut)
            val scale = lastInstalledIntensity * kotlin.math.PI.toFloat()
            for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
                assertEquals("$label: diffuseSh[$i]", lastInstalledSh[i] * scale, diffuseOut[i], 1e-5f)
            }
        }

        for (frame in 1..21) {
            // Mirror WorldRendererSceneSyncDelegate: update local probe ambiance BEFORE stepTransition.
            val nextAmbiance = 1f - frame * 0.02f
            val updatedIntensity = state.planLocalProbeAmbianceUpdate(nextAmbiance)
            if (updatedIntensity != null) {
                state.onIntensityUpdated(updatedIntensity)
                lastInstalledIntensity = updatedIntensity
                ambianceUpdates++
            }
            assertDiffuseShMatchesInstalled("frame $frame pre-step ambiance update")

            when (val decision = state.stepTransition(dt)) {
                IndirectLightState.UpdateDecision.NoOp -> {
                    cadenceNoOpFrames++
                    assertDiffuseShMatchesInstalled("frame $frame cadence-gated NoOp")
                }

                is IndirectLightState.UpdateDecision.UpdateIntensityOnly -> {
                    state.onIntensityUpdated(decision.intensity)
                    lastInstalledIntensity = decision.intensity
                    assertDiffuseShMatchesInstalled("frame $frame intensity-only step")
                }

                is IndirectLightState.UpdateDecision.Rebuild -> {
                    rebuildFrames++
                    state.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
                    lastInstalledSh = decision.sh.copyOf()
                    lastInstalledIntensity = decision.intensity
                    assertDiffuseShMatchesInstalled("frame $frame rebuild")
                }
            }
        }

        assertTrue("Expected cadence-gated NoOp frames during transition", cadenceNoOpFrames > 0)
        assertTrue("Expected mid-transition ambiance updates", ambianceUpdates > 0)
        assertTrue("Expected at least one transition rebuild", rebuildFrames > 0)
        assertFalse("Transition must complete by frame 21", state.isTransitioning)
        for (i in 0 until DynamicSH.SH_COEFFS) {
            assertEquals("Final settled SH[$i] must match roomASh", roomASh[i], lastInstalledSh[i], 1e-5f)
        }
    }

    @Test
    fun indirectLightStateKeepsBlendedShUnchangedOnSubQuantumSkipAndSettlesOnCompletion() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val baseSh = FloatArray(DynamicSH.SH_COEFFS) { i ->
            if (i < 3) floatArrayOf(0.20f, 0.25f, 0.30f)[i] else 0.01f
        }
        val tinyDeltaSh = baseSh.copyOf().also {
            it[0] += DynamicSH.SH_FINGERPRINT_QUANTUM * 0.2f
        }

        val init = state.planEnvironmentUpdate(
            sh = baseSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val startDecision = state.planReflectionsUpdate(
            reflections = "skyCube",
            shOverride = tinyDeltaSh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertEquals(IndirectLightState.UpdateDecision.NoOp, startDecision)
        assertTrue(state.isTransitioning)

        // Advance past the 75 ms cadence gate so decide() runs, but delta stays below SH_FINGERPRINT_QUANTUM.
        val subQuantumDecision = state.stepTransition(
            IndirectLightState.MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS + 0.02f,
        )
        assertEquals(IndirectLightState.UpdateDecision.NoOp, subQuantumDecision)
        assertTrue("Transition remains active after sub-quantum skip", state.isTransitioning)

        val activeDuringSkip = state.effectiveSh()!!
        val diffuseDuringSkip = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)
        state.copyActiveDiffuseShIrradiance(diffuseDuringSkip)
        val scale = init.intensity * kotlin.math.PI.toFloat()
        for (i in 0 until DynamicSH.SH_COEFFS) {
            assertEquals("Sub-quantum skip must not advance effectiveSh[$i]", baseSh[i], activeDuringSkip[i], 1e-6f)
        }
        for (i in 0 until IblDiffuseShBindingLogic.COEFF_COUNT) {
            assertEquals("Sub-quantum skip must not advance diffuseSh[$i]", baseSh[i] * scale, diffuseDuringSkip[i], 1e-5f)
        }

        // 1 Hz environment sync during transition also sees the last installed SH, not unapplied candidate SH.
        val midEnvSync = state.planEnvironmentUpdate(
            sh = baseSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        )
        assertEquals(IndirectLightState.UpdateDecision.NoOp, midEnvSync)

        // Complete the transition: even when decide() returns NoOp, blendedSh settles on targetSh.
        val completionDecision = state.stepTransition(IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS)
        assertEquals(IndirectLightState.UpdateDecision.NoOp, completionDecision)
        assertFalse("Transition must clear on completion", state.isTransitioning)
        val settledSh = state.effectiveSh()!!
        for (i in 0 until DynamicSH.SH_COEFFS) {
            assertEquals("Completed transition must settle on targetSh[$i]", tinyDeltaSh[i], settledSh[i], 1e-6f)
        }
    }

    @Test
    fun localBoxProbeBindingStateQuantizesIntermediateWeightsAcrossVcurveWithExactEndpoints() {
        val state = LocalBoxProbeBindingState<String>()
        val baseUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(100f, 100f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(6f, 5f, 3f),
            maxMipLevel = 7f,
            iblIntensity = 1f,
            weight = 1f,
        )

        // Frame 0: initial full bind at settled weight 1f.
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
            state.update("probeA", baseUniforms),
        )

        var writeWeightDeltas = 0
        var midpointUnbound = false
        var finalWeight = -1f

        // 21-frame V-curve (frames 0..20, with exact midpoint at frame 10 and completion at frame 20).
        for (frame in 1..20) {
            val rawProgress = frame / 20f
            val smoothT = rawProgress * rawProgress * (3f - 2f * rawProgress)
            val distFromMid = kotlin.math.abs(2f * smoothT - 1f)
            val weight = distFromMid * distFromMid * (3f - 2f * distFromMid)
            val tex = if (frame < 10) "probeA" else "probeB"
            val delta = state.update(tex, baseUniforms.copy(weight = weight))
            if (delta.writeWeight) {
                writeWeightDeltas++
            }
            if (frame == 10) {
                assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND, delta)
                assertFalse(state.hasBoundProbe)
                assertEquals(null, state.currentUniforms)
                midpointUnbound = true
            }
            if (frame == 20) {
                assertTrue("Final frame must flush exact 1f weight", delta.writeWeight)
                finalWeight = state.currentUniforms!!.weight
            }
        }

        assertTrue("Expected <= 8 writeWeight deltas across 21-frame V-curve, got $writeWeightDeltas", writeWeightDeltas <= 8)
        assertTrue("Midpoint must unbind to exact 0f weight", midpointUnbound)
        assertEquals(1f, finalWeight, 1e-5f)

        // Intermediate sub-epsilon weight change is suppressed alone, but flushed when texture or geometry changes.
        val midState = LocalBoxProbeBindingState<String>()
        val midUniforms = baseUniforms.copy(weight = 0.50f)
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, midState.update("probeA", midUniforms))
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE,
            midState.update("probeA", midUniforms.copy(weight = 0.55f)),
        )
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeMap = true, writeWeight = true),
            midState.update("probeB", midUniforms.copy(weight = 0.55f)),
        )
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeGeometry = true, writeWeight = true),
            midState.update("probeB", midUniforms.copy(center = Vec3(102f, 100f, 30f), weight = 0.60f)),
        )
    }

    @Test
    fun localBoxProbeDispatchSkipsRetiredPoolsOnActiveUpdatesAndSweepsRetiredOnUnbind() {
        data class FakeMi(val id: String, val alive: Boolean)
        val activePool = listOf(FakeMi("active1", true), FakeMi("active2", true), FakeMi("activeDead", false))
        val retiredPool = listOf(FakeMi("retired1", true), FakeMi("retired2", true), FakeMi("retiredDead", false))

        // 1. Active FULL and weight-only updates must touch ONLY alive active instances (zero retired writes).
        val activeWeightTouched = mutableListOf<String>()
        val activeCount = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
            delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            forEachActive = { action -> activePool.forEach(action) },
            forEachRetired = { action -> retiredPool.forEach(action) },
            isInstanceAlive = { it.alive },
            applyToInstance = { activeWeightTouched += it.id },
        )
        assertEquals(2, activeCount)
        assertEquals(listOf("active1", "active2"), activeWeightTouched)

        // 2. UNBIND delta must sweep BOTH active and retired alive instances.
        val unbindTouched = mutableListOf<String>()
        val unbindCount = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
            delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND,
            forEachActive = { action -> activePool.forEach(action) },
            forEachRetired = { action -> retiredPool.forEach(action) },
            isInstanceAlive = { it.alive },
            applyToInstance = { unbindTouched += it.id },
        )
        assertEquals(4, unbindCount)
        assertEquals(listOf("active1", "active2", "retired1", "retired2"), unbindTouched)

        // 3. NONE delta touches zero instances.
        val noneTouched = mutableListOf<String>()
        val noneCount = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
            delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE,
            forEachActive = { action -> activePool.forEach(action) },
            forEachRetired = { action -> retiredPool.forEach(action) },
            isInstanceAlive = { it.alive },
            applyToInstance = { noneTouched += it.id },
        )
        assertEquals(0, noneCount)
        assertTrue(noneTouched.isEmpty())
    }

    @Test
    fun probeTransitionMicrobenchmarkVerifiesRebuildAndWeightSetterReduction() {
        val activeCount = 1_024
        val retiredCount = 128
        val activeInstances = List(activeCount) { it }
        val retiredInstances = List(retiredCount) { activeCount + it }

        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[i] else 0.0f }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.65f, 0.35f, 0.05f)[i] else 0.04f }
        val baseUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(100f, 100f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(6f, 5f, 3f),
            maxMipLevel = 7f,
            iblIntensity = 1f,
            weight = 1f,
        )

        // Baseline model: ungated SH rebuild per frame + 1e-3f weight epsilon + active-and-retired sweep.
        var baselineRebuilds = 0
        var baselineWeightSetterCalls = 0
        var baselinePrevFp = DynamicSH.fingerprint(outdoorSh, 0f)
        var baselinePrevWeight = 1f
        val dt = 1f / 60f
        var baselineElapsed = 0f
        // Include initial frame + 21 transition frames at 60 Hz across all 1,152 instances.
        baselineWeightSetterCalls += activeCount + retiredCount
        for (frame in 1..21) {
            baselineElapsed += dt
            val rawProgress = (baselineElapsed / IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS).coerceIn(0f, 1f)
            val smoothT = rawProgress * rawProgress * (3f - 2f * rawProgress)
            val blended = FloatArray(DynamicSH.SH_COEFFS) { i ->
                outdoorSh[i] + (roomASh[i] - outdoorSh[i]) * smoothT
            }
            val fp = DynamicSH.fingerprint(blended, 0f)
            if (fp != baselinePrevFp || frame == 11) {
                baselineRebuilds++
                baselinePrevFp = fp
            }
            val distFromMid = kotlin.math.abs(2f * smoothT - 1f)
            val weight = if (rawProgress >= 1f) 1f else distFromMid * distFromMid * (3f - 2f * distFromMid)
            if (kotlin.math.abs(weight - baselinePrevWeight) > 1e-3f || frame == 11 || rawProgress >= 1f) {
                baselineWeightSetterCalls += activeCount + retiredCount
                baselinePrevWeight = weight
            }
        }

        // Optimized path: cadence-gated IndirectLightState + coarser LocalBoxProbeBindingState + active-only dispatch.
        val iblState = IndirectLightState<String>()
        val initIbl = iblState.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        iblState.onLightBuilt(initIbl.shFingerprint, initIbl.reflections, initIbl.intensity)
        val _ = iblState.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )

        val boxState = LocalBoxProbeBindingState<String>()
        val _ = boxState.update("probeA", baseUniforms)

        var optimizedRebuilds = 0
        var optimizedWeightSetterCalls = 0
        var optimizedRetiredActiveWrites = 0

        for (frame in 1..21) {
            val iblDecision = iblState.stepTransition(dt)
            if (iblDecision is IndirectLightState.UpdateDecision.Rebuild) {
                optimizedRebuilds++
                iblState.onLightBuilt(iblDecision.shFingerprint, iblDecision.reflections, iblDecision.intensity)
            }
            val delta = boxState.update("probeA", baseUniforms.copy(weight = iblState.specularCrossFadeWeight))
            if (delta.writeWeight) {
                val _ = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
                    delta = delta,
                    forEachActive = { action -> activeInstances.forEach(action) },
                    forEachRetired = { action -> retiredInstances.forEach(action) },
                    isInstanceAlive = { true },
                    applyToInstance = { id ->
                        optimizedWeightSetterCalls++
                        if (id >= activeCount && delta != LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND) {
                            optimizedRetiredActiveWrites++
                        }
                    },
                )
            }
        }

        assertTrue("Baseline rebuilds should be ~21, got $baselineRebuilds", baselineRebuilds >= 20)
        assertTrue("Baseline weight setter calls should exceed 24,000, got $baselineWeightSetterCalls", baselineWeightSetterCalls > 24_000)
        assertTrue("Optimized rebuilds must be <= 6, got $optimizedRebuilds", optimizedRebuilds <= 6)
        assertTrue("Optimized weight setter calls must be <= 8,192, got $optimizedWeightSetterCalls", optimizedWeightSetterCalls <= 8_192)
        assertEquals("Retired instances must receive zero writes during active updates", 0, optimizedRetiredActiveWrites)
    }

    @Test
    fun indirectLightStateExportsScaled2BandDiffuseShIrradianceAcrossUpdatesTransitionsAndReset() {
        val state = IndirectLightState<String>()
        val out = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)

        // Before first install, diffuse SH irradiance is zeroed.
        state.copyActiveDiffuseShIrradiance(out)
        assertTrue("Uninitialized state must export all-zero SH", out.all { it == 0f })

        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { idx ->
            when (idx) {
                0 -> 0.40f
                1 -> 0.50f
                2 -> 0.60f
                3 -> 0.10f
                6 -> 0.20f
                9 -> -0.05f
                else -> 0f
            }
        }
        val localSh = FloatArray(DynamicSH.SH_COEFFS) { idx ->
            when (idx) {
                0 -> 0.80f
                1 -> 0.30f
                2 -> 0.15f
                else -> 0f
            }
        }

        // Initial outdoor install exports sh[0..11] * intensity * PI.
        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)
        state.copyActiveDiffuseShIrradiance(out)
        val expectedOutdoorScale = init.intensity * kotlin.math.PI.toFloat()
        assertEquals(outdoorSh[0] * expectedOutdoorScale, out[0], 1e-4f)
        assertEquals(outdoorSh[1] * expectedOutdoorScale, out[1], 1e-4f)
        assertEquals(outdoorSh[2] * expectedOutdoorScale, out[2], 1e-4f)
        assertEquals(outdoorSh[3] * expectedOutdoorScale, out[3], 1e-4f)
        assertEquals(outdoorSh[6] * expectedOutdoorScale, out[6], 1e-4f)
        assertEquals(outdoorSh[9] * expectedOutdoorScale, out[9], 1e-4f)

        // Updating local probe ambiance scales exported diffuse SH irradiance in lockstep.
        val dimmedIntensity = state.planLocalProbeAmbianceUpdate(0.5f)
        assertNotNull(dimmedIntensity)
        state.onIntensityUpdated(dimmedIntensity!!)
        state.copyActiveDiffuseShIrradiance(out)
        val expectedDimScale = dimmedIntensity * kotlin.math.PI.toFloat()
        assertEquals(outdoorSh[0] * expectedDimScale, out[0], 1e-4f)

        // Immediate local probe SH override replaces outdoor SH.
        val swap = state.planReflectionsUpdate("roomCube", shOverride = localSh, transitionSeconds = 0f)
            as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(swap.shFingerprint, swap.reflections, swap.intensity)
        state.copyActiveDiffuseShIrradiance(out)
        val expectedLocalScale = swap.intensity * kotlin.math.PI.toFloat()
        assertEquals(localSh[0] * expectedLocalScale, out[0], 1e-4f)
        assertEquals(localSh[1] * expectedLocalScale, out[1], 1e-4f)
        assertEquals(localSh[2] * expectedLocalScale, out[2], 1e-4f)

        // Reset clears exported diffuse SH back to zeros.
        state.reset()
        state.copyActiveDiffuseShIrradiance(out)
        assertTrue("Reset state must export all-zero SH", out.all { it == 0f })
    }

    @Test
    fun iblDiffuseShBindingStateTracksDirtyChangesSanitizesNonFiniteAndRespectsCaps() {
        val bindingState = IblDiffuseShBindingState()
        assertFalse(bindingState.ready)

        val first = FloatArray(12) { idx -> (idx + 1) * 0.25f }
        first[4] = Float.NaN
        first[7] = Float.POSITIVE_INFINITY
        assertTrue("First update must mark state dirty", bindingState.updateIfChanged(first))
        assertTrue(bindingState.ready)
        assertEquals(0.25f, bindingState.coeffs[0], 1e-6f)
        assertEquals(0f, bindingState.coeffs[4], 1e-6f)
        assertEquals(0f, bindingState.coeffs[7], 1e-6f)

        // Identical or sub-epsilon update is a no-op.
        val tinyDrift = bindingState.coeffs.copyOf()
        tinyDrift[0] += 1e-5f
        assertFalse("Sub-epsilon drift must not trigger rebroadcast", bindingState.updateIfChanged(tinyDrift))

        // Significant update triggers rebroadcast.
        val moved = bindingState.coeffs.copyOf()
        moved[2] += 0.05f
        assertTrue("Delta above epsilon must trigger rebroadcast", bindingState.updateIfChanged(moved))

        // Capability-gated parameter writer writes all 4 float3 uniforms only when supported.
        val fullCaps = IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { true }
        val written = LinkedHashMap<String, FloatArray>()
        IblDiffuseShBindingLogic.applyIblDiffuseShParams(
            coeffs = bindingState.coeffs,
            caps = fullCaps,
            setFloat3 = { name, x, y, z -> written[name] = floatArrayOf(x, y, z) },
        )
        assertEquals(
            setOf(
                IblDiffuseShBindingLogic.PARAM_SH0,
                IblDiffuseShBindingLogic.PARAM_SH1,
                IblDiffuseShBindingLogic.PARAM_SH2,
                IblDiffuseShBindingLogic.PARAM_SH3,
            ),
            written.keys,
        )
        assertEquals(moved[2], written[IblDiffuseShBindingLogic.PARAM_SH0]!![2], 1e-6f)

        val noCaps = IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { false }
        val skipped = mutableListOf<String>()
        IblDiffuseShBindingLogic.applyIblDiffuseShParams(
            coeffs = bindingState.coeffs,
            caps = noCaps,
            setFloat3 = { name, _, _, _ -> skipped += name },
        )
        assertTrue("Materials without uIblDiffuseSh0..3 must skip writes", skipped.isEmpty())
    }

    @Test
    fun indirectLightStateCadenceGates60FpsTransitionRebuildsAndPreservesMidpointAndSettlement() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.10f, 0.20f, 0.40f)[i] else 0.0f }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) floatArrayOf(0.55f, 0.25f, 0.05f)[i] else 0.03f }

        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val enterStart = state.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        if (enterStart is IndirectLightState.UpdateDecision.Rebuild) {
            state.onLightBuilt(enterStart.shFingerprint, enterStart.reflections, enterStart.intensity)
        }

        val dt60Fps = 1f / 60f
        var rebuildCount = 0
        var sawMidpointSwap = false
        var midpointWeight = -1f
        var lastRebuild: IndirectLightState.UpdateDecision.Rebuild<String>? = null

        repeat(21) {
            val prevReflections = state.boundReflections
            val decision = state.stepTransition(dt60Fps)
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                rebuildCount++
                lastRebuild = decision
                if (prevReflections == "skyCube" && decision.reflections == "roomACube") {
                    sawMidpointSwap = true
                    midpointWeight = state.specularCrossFadeWeight
                }
                state.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
            }
        }

        assertTrue("Expected at most 5 rebuilds over 0.35s at 60 fps, got $rebuildCount", rebuildCount <= 5)
        assertTrue("Expected midpoint cubemap swap during 0.35s transition", sawMidpointSwap)
        assertEquals(0f, midpointWeight, 1e-5f)
        assertFalse(state.isTransitioning)
        assertEquals(1f, state.specularCrossFadeWeight, 1e-5f)
        assertEquals("roomACube", state.boundReflections)
        val settled = lastRebuild!!
        for (i in 0 until DynamicSH.SH_COEFFS) {
            assertEquals("SH coefficient $i must settle exactly on target", roomASh[i], settled.sh[i], 1e-5f)
        }

        // Retiring cubemap during a cadence-gated frame immediately bypasses the 75 ms cadence gate.
        val _ = state.planReflectionsUpdate(
            reflections = "skyCube",
            shOverride = null,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        assertEquals(IndirectLightState.UpdateDecision.NoOp, state.stepTransition(dt60Fps))
        val snapped = state.snapReflectionsIfRetiring(listOf("roomACube"), fallbackReflections = "fallbackSky")
        assertTrue(snapped is IndirectLightState.UpdateDecision.Rebuild)
        assertEquals("skyCube", (snapped as IndirectLightState.UpdateDecision.Rebuild).reflections)
    }

    @Test
    fun boxProbeCrossFadeQuantizesWeightBroadcastsAndSkipsRetiredPoolsOnWeightOnlyDeltas() {
        val iblState = IndirectLightState<String>()
        val bindingState = LocalBoxProbeBindingState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) 0.15f else 0f }
        val roomSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) 0.45f else 0.02f }
        val baseUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(100f, 100f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(6f, 5f, 3f),
            maxMipLevel = 7f,
            iblIntensity = 1f,
            weight = 1f,
        )

        val init = iblState.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        iblState.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        // Bind initial box probe at full weight before starting the 0.35s cross-fade.
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
            bindingState.update("boxProbeA", baseUniforms),
        )

        val _ = iblState.planReflectionsUpdate(
            reflections = "boxProbeA",
            shOverride = roomSh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )

        var weightBroadcasts = 0
        var sawZeroUnbind = false
        val dt60Fps = 1f / 60f
        repeat(21) {
            val decision = iblState.stepTransition(dt60Fps)
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                iblState.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
            }
            val delta = bindingState.update("boxProbeA", baseUniforms.copy(weight = iblState.specularCrossFadeWeight))
            if (delta.hasChanges) {
                if (delta.writeWeight) weightBroadcasts++
                if (delta == LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND) sawZeroUnbind = true
            }
        }

        assertTrue("Expected at most 6 weight broadcasts over 0.35s at 60 fps, got $weightBroadcasts", weightBroadcasts <= 6)
        assertTrue("Expected exact 0f unbind at midpoint handoff", sawZeroUnbind)
        assertEquals(1f, bindingState.currentUniforms!!.weight, 1e-5f)

        // Direct sub-quantum suppression & exact 0f / 1f preservation in LocalBoxProbeBindingState.
        val directState = LocalBoxProbeBindingState<String>()
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, directState.update("probeX", baseUniforms))
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE,
            directState.update("probeX", baseUniforms.copy(weight = 0.94f)),
        )
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            directState.update("probeX", baseUniforms.copy(weight = 1f - LocalBoxProbeBindingState.WEIGHT_UPDATE_QUANTUM)),
        )
        // Sub-quantum step back up to 0.94f is suppressed, but exact 1f settlement always emits.
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE,
            directState.update("probeX", baseUniforms.copy(weight = 0.94f)),
        )
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            directState.update("probeX", baseUniforms.copy(weight = 1f)),
        )
        assertEquals(1f, directState.currentUniforms!!.weight, 1e-5f)
        // Exact 0f always emits UNBIND.
        assertEquals(
            LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND,
            directState.update("probeX", baseUniforms.copy(weight = 0f)),
        )

        // Pool targeting policy: active-only for weight/params/geometry updates; active+retired for map swaps & unbinds.
        assertTrue(
            LocalBoxProbeBindingLogic.shouldTargetActiveInstancesOnly(
                boundTexture = "probeX",
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true),
            ),
        )
        assertTrue(
            LocalBoxProbeBindingLogic.shouldTargetActiveInstancesOnly(
                boundTexture = "probeX",
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeParams = true, writeGeometry = true),
            ),
        )
        assertFalse(
            LocalBoxProbeBindingLogic.shouldTargetActiveInstancesOnly(
                boundTexture = "probeX",
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeMap = true),
            ),
        )
        assertFalse(
            LocalBoxProbeBindingLogic.shouldTargetActiveInstancesOnly(
                boundTexture = "probeX",
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
            ),
        )
        assertFalse(
            LocalBoxProbeBindingLogic.shouldTargetActiveInstancesOnly(
                boundTexture = null,
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND,
            ),
        )
    }

    @Test
    fun arCorePerFrameShUpdatesAreCadenceGatedAndDoNotRebuildEveryFrame() {
        val state = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { i -> if (i < 3) 0.20f else 0.0f }

        val init = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val dt60Fps = 1f / 60f
        var rebuildCount = 0
        var lastRebuildSh0 = outdoorSh[0]

        // Simulate 30 frames (0.5s at 60 Hz) of EMA-smoothed ARCore HDR SH updates that shift past
        // DynamicSH.SH_FINGERPRINT_QUANTUM (0.002f) on every single frame.
        for (frame in 1..30) {
            val arSh = FloatArray(DynamicSH.SH_COEFFS) { i ->
                if (i < 3) 0.25f + frame * 0.01f else 0.01f
            }
            val planDecision = state.planReflectionsUpdate(
                reflections = "skyCube",
                shOverride = arSh,
                transitionSeconds = IndirectLightState.ARCORE_HDR_TRANSITION_DURATION_SECONDS,
            )
            // Starting or retargeting an SH-only transition must not immediately rebuild on every frame.
            assertEquals(
                "Expected planReflectionsUpdate to return NoOp on frame $frame",
                IndirectLightState.UpdateDecision.NoOp,
                planDecision,
            )

            val stepDecision = state.stepTransition(dt60Fps)
            if (frame < 5) {
                // First 4 frames (< 4/60s = 66.7ms < 75ms cadence) must be suppressed as NoOp.
                assertEquals(
                    "Expected stepTransition to return NoOp within cadence window on frame $frame",
                    IndirectLightState.UpdateDecision.NoOp,
                    stepDecision,
                )
            }
            if (stepDecision is IndirectLightState.UpdateDecision.Rebuild) {
                rebuildCount++
                lastRebuildSh0 = stepDecision.sh[0]
                state.onLightBuilt(stepDecision.shFingerprint, stepDecision.reflections, stepDecision.intensity)
            }
        }

        // Over 0.5s with 75ms minimum cadence + 250ms transition completion keyframes, rebuilds must
        // be strictly bounded (well below 30/frame) while still tracking the updated ARCore SH.
        assertTrue("Expected at least 3 cadence-gated IBL rebuilds over 0.5s, got $rebuildCount", rebuildCount >= 3)
        assertTrue("Expected <= 10 IBL rebuilds over 30 frames at 60 Hz, got $rebuildCount", rebuildCount <= 10)
        assertTrue("Expected IBL SH to track updated ARCore lighting, got $lastRebuildSh0", lastRebuildSh0 > 0.45f)
    }

    @Test
    fun localBoxProbeBucketCoordinatorUpdatesOnlyAffectedProbeBucket() {
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        val instA1 = "inst_A_1"
        val instA2 = "inst_A_2"
        val instB1 = "inst_B_1"
        coordinator.register(101L, instA1)
        coordinator.register(101L, instA2)
        coordinator.register(202L, instB1)

        val uniformsA = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(5f, 0f, 3f),
            rotation = Quat(0f, 0f, 0f, 1f),
            halfExtents = Vec3(5f, 5f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        val uniformsB = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(20f, 0f, 3f),
            rotation = Quat(0f, 0f, 0f, 1f),
            halfExtents = Vec3(5f, 5f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )

        val touchedOnA = mutableListOf<String>()
        val updatedA = coordinator.updateProbe(
            probeLocalId = 101L,
            texture = "cubeA",
            uniforms = uniformsA,
            isInstanceAlive = { true },
            applyToInstance = { mi, _, _, _ -> touchedOnA += mi },
        )
        assertEquals(2, updatedA)
        assertEquals(setOf(instA1, instA2), touchedOnA.toSet())

        // Identical re-update for Probe A is a zero-write no-op.
        val touchedOnANoOp = mutableListOf<String>()
        assertEquals(
            0,
            coordinator.updateProbe(
                probeLocalId = 101L,
                texture = "cubeA",
                uniforms = uniformsA,
                isInstanceAlive = { true },
                applyToInstance = { mi, _, _, _ -> touchedOnANoOp += mi },
            ),
        )
        assertTrue(touchedOnANoOp.isEmpty())

        // Updating Probe B touches ONLY Probe B's instance, never Probe A's.
        val touchedOnB = mutableListOf<String>()
        val updatedB = coordinator.updateProbe(
            probeLocalId = 202L,
            texture = "cubeB",
            uniforms = uniformsB,
            isInstanceAlive = { true },
            applyToInstance = { mi, _, _, _ -> touchedOnB += mi },
        )
        assertEquals(1, updatedB)
        assertEquals(listOf(instB1), touchedOnB)

        // Unbinding inactive probes (only 202L remains active) unbinds ONLY 101L.
        val unboundOnStale = mutableListOf<Pair<String, String?>>()
        val staleCount = coordinator.unbindInactiveProbes(
            activeProbeIds = setOf(202L),
            isInstanceAlive = { true },
            applyToInstance = { mi, tex, _, _ -> unboundOnStale += mi to tex },
        )
        assertEquals(2, staleCount)
        assertEquals(setOf(instA1 to null, instA2 to null), unboundOnStale.toSet())
        assertFalse(coordinator.hasBoundProbe(101L))
        assertTrue(coordinator.hasBoundProbe(202L))
    }

    @Test
    fun unbindRetiringProbeInstancesSweepsAffectedBucketsAndAllSixRetiredPools() {
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        val activeA = "active_probeA"
        val activeB = "active_probeB"
        coordinator.register(101L, activeA)
        coordinator.register(202L, activeB)

        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(0f, 0f, 3f),
            rotation = Quat(0f, 0f, 0f, 1f),
            halfExtents = Vec3(4f, 4f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        val _ = coordinator.updateProbe(101L, "cubeA", uniforms, { true }) { _, _, _, _ -> }
        val _ = coordinator.updateProbe(202L, "cubeB", uniforms, { true }) { _, _, _, _ -> }

        // Simulate all 6 retired lit pools: lit, litMasked, litBlend, litRefract, avatarSkinSss, avatarSkinSssMask.
        val retiredSixPools = listOf(
            "retired_lit",
            "retired_litMasked",
            "retired_litBlend",
            "retired_litRefract",
            "retired_avatarSkinSss",
            "retired_avatarSkinSssMask",
        )
        val reboundCubemaps = mutableMapOf<String, String>()
        val reboundWeights = mutableMapOf<String, Float>()
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps(
            hasCenter = true,
            hasAxisX = true,
            hasAxisY = true,
            hasAxisZ = true,
            hasHalfExtents = true,
            hasParams = true,
            hasWeight = true,
            hasMap = true,
        )

        val count = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
            retiringTextures = listOf("cubeA"),
            bucketCoordinator = coordinator,
            forEachRetired = { action -> retiredSixPools.forEach(action) },
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { true },
            capsFor = { allCaps },
            setFloat = { mi, name, value ->
                if (name == LocalBoxProbeBindingLogic.PARAM_WEIGHT) reboundWeights[mi] = value
            },
            setCubemap = { mi, name, tex ->
                if (name == LocalBoxProbeBindingLogic.PARAM_MAP) reboundCubemaps[mi] = tex
            },
        )

        // 1 affected active bucket (activeA) + all 6 retired pools = 7 instances reset; activeB untouched!
        assertEquals(7, count)
        assertEquals("whiteCubemap", reboundCubemaps[activeA])
        assertEquals(0f, reboundWeights[activeA]!!, 0f)
        assertFalse("Unrelated Probe B instance must remain bound", activeB in reboundCubemaps)
        for (retiredMi in retiredSixPools) {
            assertEquals("$retiredMi must rebind uLocalProbeMap to whiteCubemap", "whiteCubemap", reboundCubemaps[retiredMi])
            assertEquals("$retiredMi must zero uLocalProbeWeight", 0f, reboundWeights[retiredMi]!!, 0f)
        }
    }

    @Test
    fun activeBoxProbeSetTrackerIgnoresSecondaryReorderingAndNonBoxOrMirrorChanges() {
        val boxA = prim(101L, reflectionProbe = ReflectionProbeParams(ambiance = 0.2f, isBox = true))
        val boxB = prim(102L, reflectionProbe = ReflectionProbeParams(ambiance = 0.3f, isBox = true))
        val boxC = prim(103L, reflectionProbe = ReflectionProbeParams(ambiance = 0.4f, isBox = true))
        val boxD = prim(104L, reflectionProbe = ReflectionProbeParams(ambiance = 0.5f, isBox = true))
        val sphere = prim(201L, reflectionProbe = ReflectionProbeParams(ambiance = 0.2f, isBox = false))
        val mirror = prim(202L, reflectionProbe = ReflectionProbeParams(ambiance = 0.0f, isBox = true, isMirror = true))

        val tracker = ActiveBoxProbeSetTracker(maxProbes = LocalProbeCapturePass.MAX_CACHED_PROBES)

        // Initial activation of boxA + boxB + boxC triggers forceSync.
        assertTrue(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxC)))
        assertEquals(3, tracker.activeBoxProbeCount)

        // Steady state with identical order does not trigger forceSync.
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxC)))

        // Camera rotation reordering secondary probes [boxA, boxC, boxB] or [boxC, boxA, boxB] does not trigger forceSync.
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, boxC, boxB)))
        assertFalse(tracker.updateFromActiveProbes(listOf(boxC, boxA, boxB)))

        // Adding or removing a mirror probe does not trigger forceSync.
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, mirror, boxB, boxC)))
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxC)))

        // Adding a non-mirror spherical probe triggers forceSync, while reordering it does not.
        assertTrue(tracker.updateFromActiveProbes(listOf(boxA, sphere, boxB, boxC)))
        assertEquals(4, tracker.activeBoxProbeCount)
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, boxB, sphere, boxC)))
        assertFalse(tracker.updateFromActiveProbes(listOf(boxA, sphere, mirror, boxB, boxC)))

        // Removing the spherical probe triggers forceSync.
        assertTrue(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxC)))
        assertEquals(3, tracker.activeBoxProbeCount)

        // Adding a new non-mirror box probe (boxD) triggers forceSync.
        assertTrue(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxC, boxD)))
        assertEquals(4, tracker.activeBoxProbeCount)
        assertFalse(tracker.updateFromActiveProbes(listOf(boxD, boxC, boxB, boxA)))

        // Removing a non-mirror box probe (boxC) triggers forceSync.
        assertTrue(tracker.updateFromActiveProbes(listOf(boxA, boxB, boxD)))
        assertEquals(3, tracker.activeBoxProbeCount)
    }

    @Test
    fun preparedStaticCandidateCacheInvalidatesOnlyCandidatesWhoseLocalProbeIdChanges() {
        val cache = PreparedStaticCandidateCache<String>()
        val roomAProbe = prim(
            localId = 101L,
            pos = Vec3(5f, 0f, 3f),
            scale = Vec3(10f, 10f, 6f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.2f, isBox = true),
        )
        val roomBProbe = prim(
            localId = 102L,
            pos = Vec3(20f, 0f, 3f),
            scale = Vec3(10f, 10f, 6f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.2f, isBox = true),
        )
        val scene = SceneStore().apply {
            putForTest(roomAProbe)
            putForTest(roomBProbe)
        }

        val objInRoomA = prim(localId = 1001L, pos = Vec3(5f, 0f, 3f))
        val objInRoomB = prim(localId = 1002L, pos = Vec3(20f, 0f, 3f))
        val objOutdoors = prim(localId = 1003L, pos = Vec3(60f, 0f, 3f))
        for (o in listOf(objInRoomA, objInRoomB, objOutdoors)) scene.putForTest(o)

        fun fingerprintFor(obj: SimObject, activeProbes: List<SimObject>): StaticCandidateInputFingerprint {
            val probeId = ReflectionProbeEvaluator.findEnclosingProbeAmong(
                scene = scene,
                pointX = obj.position.x,
                pointY = obj.position.y,
                pointZ = obj.position.z,
                candidates = activeProbes,
                boxOnly = true,
            )?.localId ?: 0L
            return StaticCandidateInputFingerprint(
                sig = obj.localId.toInt(),
                meshLod = "HIGH",
                castShadows = true,
                targetDim = 512,
                allowSecondaryMaps = true,
                secondaryTargetMaxDimension = 256,
                allowLitBlend = true,
                allowTwoPassBlend = false,
                pbrMaterialVersion = 1L,
                legacyMaterialVersion = 1L,
                localProbeId = probeId,
            )
        }

        // Initial active set has only roomAProbe.
        val initialActive = listOf(roomAProbe)
        for (o in listOf(objInRoomA, objInRoomB, objOutdoors)) {
            cache.put(
                localId = o.localId,
                value = "prepared_${o.localId}",
                fingerprint = fingerprintFor(o, initialActive),
                referencedTextures = emptySet(),
                hasPreviewMip = false,
                hasUnresolvedPbrMaterial = false,
                hasUnresolvedLegacyMaterial = false,
            )
        }

        // Adding roomBProbe to the active set invalidates ONLY objInRoomB; objInRoomA and objOutdoors stay cache hits.
        val withRoomB = listOf(roomAProbe, roomBProbe)
        assertEquals("prepared_1001", cache.getIfValid(objInRoomA.localId, fingerprintFor(objInRoomA, withRoomB)))
        assertNull("Object entering newly active Room B probe must miss cache", cache.getIfValid(objInRoomB.localId, fingerprintFor(objInRoomB, withRoomB)))
        assertEquals("prepared_1003", cache.getIfValid(objOutdoors.localId, fingerprintFor(objOutdoors, withRoomB)))

        // Re-prepare objInRoomB with its new roomBProbe fingerprint.
        cache.put(
            localId = objInRoomB.localId,
            value = "prepared_1002_roomB",
            fingerprint = fingerprintFor(objInRoomB, withRoomB),
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        // Reordering active probes produces zero cache misses across all objects.
        val reordered = listOf(roomBProbe, roomAProbe)
        assertEquals("prepared_1001", cache.getIfValid(objInRoomA.localId, fingerprintFor(objInRoomA, reordered)))
        assertEquals("prepared_1002_roomB", cache.getIfValid(objInRoomB.localId, fingerprintFor(objInRoomB, reordered)))
        assertEquals("prepared_1003", cache.getIfValid(objOutdoors.localId, fingerprintFor(objOutdoors, reordered)))

        // Removing roomAProbe invalidates ONLY objInRoomA; objInRoomB and objOutdoors stay cache hits.
        val onlyRoomB = listOf(roomBProbe)
        assertNull("Object leaving removed Room A probe must miss cache", cache.getIfValid(objInRoomA.localId, fingerprintFor(objInRoomA, onlyRoomB)))
        assertEquals("prepared_1002_roomB", cache.getIfValid(objInRoomB.localId, fingerprintFor(objInRoomB, onlyRoomB)))
        assertEquals("prepared_1003", cache.getIfValid(objOutdoors.localId, fingerprintFor(objOutdoors, onlyRoomB)))
    }

    @Test
    fun localBoxProbeBindingStateSkipsUniformRebuildOnSteadyStateAndUpdatesPastEpsilon() {
        val state = LocalBoxProbeBindingState<String>()

        // Initial bind builds uniforms once and returns FULL.
        val initial = state.updateFromTransform(
            texture = "cubeA",
            centerX = 10f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, initial)
        assertEquals(1, state.uniformRebuildCount)

        // Repeated steady-state frames skip BoxProbeUniforms.fromTransform completely.
        repeat(10) {
            val delta = state.updateFromTransform(
                texture = "cubeA",
                centerX = 10f,
                centerY = 20f,
                centerZ = 3f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                halfExtentX = 5f,
                halfExtentY = 4f,
                halfExtentZ = 3f,
                maxMipLevel = 6f,
                iblIntensity = 1f,
                weight = 1f,
            )
            assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, delta)
        }
        assertEquals("Steady-state frames must not rebuild BoxProbeUniforms", 1, state.uniformRebuildCount)

        // Sub-epsilon perturbation in center, scale, rotation, mip, intensity, and weight also skips rebuild.
        val subEpsilon = state.updateFromTransform(
            texture = "cubeA",
            centerX = 10.0002f,
            centerY = 19.9998f,
            centerZ = 3.0001f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0.0001f,
            rotW = 1f,
            halfExtentX = 5.0002f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6.0001f,
            iblIntensity = 0.9998f,
            weight = 0.95f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, subEpsilon)
        assertEquals("Sub-epsilon drift must not rebuild BoxProbeUniforms", 1, state.uniformRebuildCount)

        // Moving center past epsilon triggers geometry-only update.
        val movedCenter = state.updateFromTransform(
            texture = "cubeA",
            centerX = 10.5f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeGeometry = true), movedCenter)
        assertEquals(2, state.uniformRebuildCount)

        // Changing scale past epsilon triggers geometry-only update.
        val scaled = state.updateFromTransform(
            texture = "cubeA",
            centerX = 10.5f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 6f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeGeometry = true), scaled)
        assertEquals(3, state.uniformRebuildCount)

        // Swapping texture triggers map-only update.
        val swappedTex = state.updateFromTransform(
            texture = "cubeB",
            centerX = 10.5f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 6f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeMap = true), swappedTex)
        assertEquals(4, state.uniformRebuildCount)

        // Changing weight past quantum triggers weight-only update.
        val weightDelta = state.updateFromTransform(
            texture = "cubeB",
            centerX = 10.5f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 6f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 0.5f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta(writeWeight = true), weightDelta)
        assertEquals(5, state.uniformRebuildCount)

        // Unbinding via weight = 0f returns UNBIND without rebuilding BoxProbeUniforms.
        val unbind = state.updateFromTransform(
            texture = "cubeB",
            centerX = 10.5f,
            centerY = 20f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 6f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 0f,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND, unbind)
        assertEquals(5, state.uniformRebuildCount)
    }

    @Test
    fun sixtyFourProbeAndThousandStaticObjectFrameUpdateReducesAllocationsAndEliminatesReorderCacheMisses() {
        val scene = SceneStore()
        val probes = ArrayList<SimObject>(64)
        for (i in 0 until 64) {
            val row = i / 8
            val col = i % 8
            val probe = prim(
                localId = 10_000L + i,
                pos = Vec3(20f + col * 14f, 20f + row * 14f, 3f),
                scale = Vec3(12f, 12f, 6f),
                reflectionProbe = ReflectionProbeParams(ambiance = 0.2f, isBox = true),
            )
            probes += probe
            scene.putForTest(probe)
        }

        val staticObjects = ArrayList<SimObject>(1_000)
        for (i in 0 until 1_000) {
            val probeIdx = i % 64
            val row = probeIdx / 8
            val col = probeIdx % 8
            val obj = prim(
                localId = 20_000L + i,
                pos = Vec3(20f + col * 14f + ((i % 5) - 2) * 1.5f, 20f + row * 14f + (((i / 5) % 5) - 2) * 1.5f, 3f),
                scale = Vec3(1f, 1f, 1f),
            )
            staticObjects += obj
            scene.putForTest(obj)
        }

        fun makeFp(objId: Long, probeId: Long) = StaticCandidateInputFingerprint(
            sig = objId.toInt(),
            meshLod = "HIGH",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
            localProbeId = probeId,
        )

        val camX = 20f
        val camY = 20f
        val camZ = 3f
        val frames = 120
        val warmupFrames = 30

        fun threadAllocatedBytes(): Long {
            val bean = java.lang.management.ManagementFactory.getThreadMXBean()
            if (bean is com.sun.management.ThreadMXBean && bean.isThreadAllocatedMemorySupported) {
                return bean.getThreadAllocatedBytes(Thread.currentThread().threadId())
            }
            return -1L
        }

        fun runLegacyFrameLoop(iterations: Int): Triple<Long, Long, Int> {
            val cache = PreparedStaticCandidateCache<String>()
            val bindingStates = HashMap<Long, LocalBoxProbeBindingState<String>>()
            var activeIds = LongArray(0)
            var prevEnclosingId: Long? = null
            var cacheMisses = 0

            // Warm cache
            val initActive = ReflectionProbeEvaluator.selectActiveProbes(scene, camX, camY, camZ, maxCount = 4)
            activeIds = LongArray(initActive.size) { initActive[it].localId }
            for (o in staticObjects) {
                val pId = ReflectionProbeEvaluator.findEnclosingProbeAmong(scene, o.position.x, o.position.y, o.position.z, initActive, boxOnly = true)?.localId ?: 0L
                cache.put(o.localId, "v", makeFp(o.localId, pId), emptySet(), false, false, false)
            }

            val allocBefore = threadAllocatedBytes()
            val startNs = System.nanoTime()
            for (frame in 0 until iterations) {
                // Legacy path: findEnclosingProbe + selectActiveProbes + LongArray + ordered compare + global clear on reorder + BoxProbeUniforms.fromTransform
                val enclosing = ReflectionProbeEvaluator.findEnclosingProbe(
                    scene,
                    camX,
                    camY,
                    camZ,
                    includeMirrors = false,
                    previousProbeLocalId = prevEnclosingId,
                    hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
                )
                prevEnclosingId = enclosing?.localId
                val selected = ReflectionProbeEvaluator.selectActiveProbes(
                    scene = scene,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    maxCount = 4,
                    previousCameraProbeLocalId = enclosing?.localId,
                )
                // Simulate secondary probe order flip on alternating camera pan frames
                val active = if (frame % 2 == 1 && selected.size >= 3) {
                    listOf(selected[0], selected[2], selected[1]) + selected.drop(3)
                } else {
                    selected
                }
                val nextIds = LongArray(active.size) { active[it].localId }
                if (!activeIds.contentEquals(nextIds)) {
                    activeIds = nextIds
                    cache.clear()
                    for (o in staticObjects) {
                        val pId = ReflectionProbeEvaluator.findEnclosingProbeAmong(scene, o.position.x, o.position.y, o.position.z, active, boxOnly = true)?.localId ?: 0L
                        val fp = makeFp(o.localId, pId)
                        if (cache.getIfValid(o.localId, fp) == null) {
                            cacheMisses++
                            cache.put(o.localId, "v", fp, emptySet(), false, false, false)
                        }
                    }
                }
                val boundIds = HashSet<Long>(active.size)
                for (p in active) {
                    val wt = scene.worldTransform(p) ?: continue
                    val uni = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
                        center = wt.first,
                        rotation = wt.second,
                        halfExtents = Vec3(p.scale.x * 0.5f, p.scale.y * 0.5f, p.scale.z * 0.5f),
                        maxMipLevel = 6f,
                        iblIntensity = 1f,
                        weight = 1f,
                    )
                    val _ = bindingStates.getOrPut(p.localId) { LocalBoxProbeBindingState() }.update("cube_${p.localId}", uni)
                    val _ = boundIds.add(p.localId)
                }
            }
            val elapsedNs = System.nanoTime() - startNs
            val allocAfter = threadAllocatedBytes()
            val allocatedBytes = if (allocBefore >= 0 && allocAfter >= 0) allocAfter - allocBefore else -1L
            return Triple(elapsedNs, allocatedBytes, cacheMisses)
        }

        fun runOptimizedFrameLoop(iterations: Int): Triple<Long, Long, Int> {
            val cache = PreparedStaticCandidateCache<String>()
            val bindingStates = HashMap<Long, LocalBoxProbeBindingState<String>>()
            val scratch = app.linkpoint.core.scene.ActiveProbeSelectionScratch(4)
            val tracker = ActiveBoxProbeSetTracker(4)
            val boundIds = HashSet<Long>(8)
            val transformScratch = FloatArray(7)
            val posScratch = FloatArray(3)
            var prevEnclosingId: Long? = null
            var cacheMisses = 0

            // Warm cache
            ReflectionProbeEvaluator.selectActiveProbesInto(scene, camX, camY, camZ, scratch, maxCount = 4)
            val _ = tracker.updateFromActiveProbes(scratch.activeProbes)
            for (o in staticObjects) {
                val pId = ReflectionProbeEvaluator.findEnclosingProbeAmong(scene, o.position.x, o.position.y, o.position.z, scratch.activeProbes, boxOnly = true)?.localId ?: 0L
                cache.put(o.localId, "v", makeFp(o.localId, pId), emptySet(), false, false, false)
            }

            val allocBefore = threadAllocatedBytes()
            val startNs = System.nanoTime()
            for (frame in 0 until iterations) {
                ReflectionProbeEvaluator.selectActiveProbesInto(
                    scene = scene,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    out = scratch,
                    maxCount = 4,
                    includeMirrors = false,
                    previousCameraProbeLocalId = prevEnclosingId,
                    hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
                )
                prevEnclosingId = scratch.enclosingProbe?.localId
                val active = scratch.activeProbes
                // Simulate secondary probe order flip on alternating camera pan frames
                val effectiveActive = if (frame % 2 == 1 && active.size >= 3) {
                    listOf(active[0], active[2], active[1]) + active.drop(3)
                } else {
                    active
                }
                if (tracker.updateFromActiveProbes(effectiveActive)) {
                    for (o in staticObjects) {
                        val _ = scene.worldPosition(o, posScratch)
                        val pId = ReflectionProbeEvaluator.findEnclosingProbeAmong(scene, posScratch[0], posScratch[1], posScratch[2], effectiveActive, boxOnly = true)?.localId ?: 0L
                        val fp = makeFp(o.localId, pId)
                        if (cache.getIfValid(o.localId, fp) == null) {
                            cacheMisses++
                            cache.put(o.localId, "v", fp, emptySet(), false, false, false)
                        }
                    }
                }
                boundIds.clear()
                for (p in effectiveActive) {
                    if (!scene.worldTransformInto(p, transformScratch)) continue
                    val _ = bindingStates.getOrPut(p.localId) { LocalBoxProbeBindingState() }.updateFromTransform(
                        texture = "cube_${p.localId}",
                        centerX = transformScratch[0],
                        centerY = transformScratch[1],
                        centerZ = transformScratch[2],
                        rotX = transformScratch[3],
                        rotY = transformScratch[4],
                        rotZ = transformScratch[5],
                        rotW = transformScratch[6],
                        halfExtentX = p.scale.x * 0.5f,
                        halfExtentY = p.scale.y * 0.5f,
                        halfExtentZ = p.scale.z * 0.5f,
                        maxMipLevel = 6f,
                        iblIntensity = 1f,
                        weight = 1f,
                    )
                    val _ = boundIds.add(p.localId)
                }
            }
            val elapsedNs = System.nanoTime() - startNs
            val allocAfter = threadAllocatedBytes()
            val allocatedBytes = if (allocBefore >= 0 && allocAfter >= 0) allocAfter - allocBefore else -1L
            return Triple(elapsedNs, allocatedBytes, cacheMisses)
        }

        // Warmup JIT
        val _ = runLegacyFrameLoop(warmupFrames)
        val _ = runOptimizedFrameLoop(warmupFrames)

        val (legacyNs, legacyAllocBytes, legacyMisses) = runLegacyFrameLoop(frames)
        val (optNs, optAllocBytes, optMisses) = runOptimizedFrameLoop(frames)

        println(
            "PROBE_BENCHMARK_64x1000: legacy=${legacyNs / 1_000}us (${legacyNs / frames}ns/frame) alloc=${legacyAllocBytes}B misses=$legacyMisses | " +
                "optimized=${optNs / 1_000}us (${optNs / frames}ns/frame) alloc=${optAllocBytes}B misses=$optMisses",
        )

        assertTrue("Legacy path should incur global cache misses on secondary reorder", legacyMisses > 0)
        assertEquals("Optimized path must incur zero static cache misses on secondary reorder", 0, optMisses)
        if (legacyAllocBytes > 0 && optAllocBytes >= 0) {
            assertTrue(
                "Optimized path must allocate significantly fewer bytes than legacy ($optAllocBytes vs $legacyAllocBytes)",
                optAllocBytes < legacyAllocBytes,
            )
        }
    }

    @Test
    fun unbindAllInstancesIfBoundSkipsWhenDisabledFromStartupAndUnbindsOncePerActiveToDisabledTransition() {
        val globalState = LocalBoxProbeBindingState<String>()
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        val activeInstances = listOf("active_1", "active_2")
        val retiredInstances = listOf("retired_1")
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 10f, 4f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 5f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )

        var iterableSuppliedCount = 0
        val reboundCubemaps = mutableMapOf<String, String>()
        val reboundWeights = mutableMapOf<String, Float>()
        var paramWrites = 0

        fun runGuardedUnbind(): Int = LocalBoxProbeBindingLogic.unbindAllInstancesIfBound(
            globalState = globalState,
            bucketCoordinator = coordinator,
            activeInstances = {
                iterableSuppliedCount++
                activeInstances
            },
            retiredInstances = {
                iterableSuppliedCount++
                retiredInstances
            },
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { true },
            capsFor = { allCaps },
            setFloat = { mi, name, value ->
                paramWrites++
                if (name == LocalBoxProbeBindingLogic.PARAM_WEIGHT) reboundWeights[mi] = value
            },
            setCubemap = { mi, name, tex ->
                paramWrites++
                if (name == LocalBoxProbeBindingLogic.PARAM_MAP) reboundCubemaps[mi] = tex
            },
        )

        // 1. Disabled from startup: zero writes, zero iterable allocations/supplies.
        repeat(10) {
            assertEquals(0, runGuardedUnbind())
        }
        assertEquals(0, paramWrites)
        assertEquals(0, iterableSuppliedCount)

        // 2. Active-to-disabled transition via per-probe bucket coordinator: unbinds once across active + retired.
        coordinator.register(101L, "active_1")
        val _ = coordinator.updateProbe(101L, "probeCubeA", uniforms, { true }) { _, _, _, _ -> }
        assertTrue(coordinator.hasAnyBoundProbe())

        assertEquals(3, runGuardedUnbind())
        assertEquals(6, paramWrites)
        assertEquals(2, iterableSuppliedCount)
        assertFalse(coordinator.hasAnyBoundProbe())
        assertFalse(globalState.hasBoundProbe)
        for (mi in activeInstances + retiredInstances) {
            assertEquals("whiteCubemap", reboundCubemaps[mi])
            assertEquals(0f, reboundWeights[mi]!!, 0f)
        }

        // Subsequent disabled frames perform zero writes.
        repeat(10) {
            assertEquals(0, runGuardedUnbind())
        }
        assertEquals(6, paramWrites)
        assertEquals(2, iterableSuppliedCount)

        // 3. Re-enabling (via global binding state) then disabling unbinds once again across active + retired.
        reboundCubemaps.clear()
        reboundWeights.clear()
        val _ = globalState.update("probeCubeB", uniforms)
        assertTrue(globalState.hasBoundProbe)

        assertEquals(3, runGuardedUnbind())
        assertEquals(12, paramWrites)
        assertEquals(4, iterableSuppliedCount)
        assertFalse(globalState.hasBoundProbe)
        assertFalse(coordinator.hasAnyBoundProbe())
        for (mi in activeInstances + retiredInstances) {
            assertEquals("whiteCubemap", reboundCubemaps[mi])
            assertEquals(0f, reboundWeights[mi]!!, 0f)
        }

        // Subsequent disabled frames again perform zero writes.
        repeat(10) {
            assertEquals(0, runGuardedUnbind())
        }
        assertEquals(12, paramWrites)
        assertEquals(4, iterableSuppliedCount)
    }

    @Test
    fun unbindAllInstancesIfBoundEliminatesPerFrameWritesAcrossDisabledFrames() {
        val activeCount = 450
        val retiredCount = 50
        val totalInstances = activeCount + retiredCount
        val disabledFrames = 60
        val activeInstances = List(activeCount) { "active_$it" }
        val retiredInstances = List(retiredCount) { "retired_$it" }
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }

        // Baseline (before guard): unconditional unbindAllInstancesToFallback writes 2 * N params every frame.
        var unguardedWrites = 0
        repeat(disabledFrames) {
            val unbound = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
                activeInstances = activeInstances,
                retiredInstances = retiredInstances,
                fallbackCubemap = "whiteCubemap",
                isInstanceAlive = { true },
                capsFor = { allCaps },
                setFloat = { _, _, _ -> unguardedWrites++ },
                setCubemap = { _, _, _ -> unguardedWrites++ },
            )
            assertEquals(totalInstances, unbound)
        }
        assertEquals(disabledFrames * 2 * totalInstances, unguardedWrites)

        // Guarded steady-state disabled frames: zero parameter writes across all 60 frames.
        val globalState = LocalBoxProbeBindingState<String>()
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        var guardedSteadyStateWrites = 0
        repeat(disabledFrames) {
            val unbound = LocalBoxProbeBindingLogic.unbindAllInstancesIfBound(
                globalState = globalState,
                bucketCoordinator = coordinator,
                activeInstances = { activeInstances },
                retiredInstances = { retiredInstances },
                fallbackCubemap = "whiteCubemap",
                isInstanceAlive = { true },
                capsFor = { allCaps },
                setFloat = { _, _, _ -> guardedSteadyStateWrites++ },
                setCubemap = { _, _, _ -> guardedSteadyStateWrites++ },
            )
            assertEquals(0, unbound)
        }
        assertEquals(0, guardedSteadyStateWrites)
    }

    @Test
    fun boxProbeUniformsPropagatesIsSphereFlagAndTracksParamDelta() {
        val allCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val defaultBox = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 20f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 4f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
        )
        assertFalse("BoxProbeUniforms must default isSphere to false", defaultBox.isSphere)

        val sphere = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 20f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 4f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
            isSphere = true,
        )
        assertTrue("BoxProbeUniforms must propagate isSphere = true", sphere.isSphere)

        val writtenFloat4 = mutableMapOf<String, FloatArray>()
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = "probeCube",
            fallbackCubemap = "whiteCubemap",
            uniforms = defaultBox,
            caps = allCaps,
            setFloat = { _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { k, x, y, z, w -> writtenFloat4[k] = floatArrayOf(x, y, z, w) },
            setCubemap = { _, _ -> },
        )
        assertEquals(0f, writtenFloat4[LocalBoxProbeBindingLogic.PARAM_PARAMS]!![2], 0f)

        writtenFloat4.clear()
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = "probeCube",
            fallbackCubemap = "whiteCubemap",
            uniforms = sphere,
            caps = allCaps,
            setFloat = { _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { k, x, y, z, w -> writtenFloat4[k] = floatArrayOf(x, y, z, w) },
            setCubemap = { _, _ -> },
        )
        assertEquals(1f, writtenFloat4[LocalBoxProbeBindingLogic.PARAM_PARAMS]!![2], 0f)

        // LocalBoxProbeBindingState tracks isSphere transitions under writeParams only.
        val state = LocalBoxProbeBindingState<String>()
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, state.update("probeCube", defaultBox))
        assertFalse(state.currentUniforms!!.isSphere)

        val shapeChangeDelta = state.update("probeCube", sphere)
        assertTrue(shapeChangeDelta.writeParams)
        assertFalse(shapeChangeDelta.writeMap)
        assertFalse(shapeChangeDelta.writeGeometry)
        assertFalse(shapeChangeDelta.writeWeight)
        assertTrue(state.currentUniforms!!.isSphere)

        // Scalar updateFromTransform deduplicates steady-state sphere probe and detects box switch.
        val steadyDelta = state.updateFromTransform(
            texture = "probeCube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
            isSphere = true,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, steadyDelta)

        val revertToBoxDelta = state.updateFromTransform(
            texture = "probeCube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 1f,
            weight = 1f,
            isSphere = false,
        )
        assertTrue(revertToBoxDelta.writeParams)
        assertFalse(state.currentUniforms!!.isSphere)
    }

    @Test
    fun probeBucketsMaintainIndependentDiffuseShAndPreserveItAcrossGlobalShBroadcast() {
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        val globalShState = IblDiffuseShBindingState()
        val boxCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val shCaps = IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { true }

        val roomAObj = "roomA_chair"
        val roomBObj = "roomB_table"
        val pendingProbeObj = "roomC_pending"
        val outdoorObj = "outdoor_tree"
        val mirrorObj = "planar_mirror"
        val allLitInstances = listOf(roomAObj, roomBObj, pendingProbeObj, outdoorObj)
        val mirrorInstances = listOf(mirrorObj)

        coordinator.register(101L, roomAObj)
        coordinator.register(202L, roomBObj)
        coordinator.register(303L, pendingProbeObj)

        val shWrites = HashMap<String, MutableMap<String, FloatArray>>()
        val boxWrites = HashMap<String, Int>()
        fun writeSh(mi: String, coeffs: FloatArray) {
            val map = shWrites.getOrPut(mi) { LinkedHashMap() }
            IblDiffuseShBindingLogic.applyIblDiffuseShParams(
                coeffs = coeffs,
                caps = shCaps,
                setFloat3 = { name, x, y, z -> map[name] = floatArrayOf(x, y, z) },
            )
        }
        fun applyBucketUpdate(
            probeId: Long,
            mi: String,
            tex: String?,
            uni: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) {
            LocalBoxProbeBindingLogic.applyBoxProbeParams(
                probeTexture = tex,
                fallbackCubemap = "whiteCubemap",
                uniforms = uni,
                caps = boxCaps,
                delta = delta,
                setFloat = { _, _ -> boxWrites[mi] = (boxWrites[mi] ?: 0) + 1 },
                setFloat3 = { _, _, _, _ -> boxWrites[mi] = (boxWrites[mi] ?: 0) + 1 },
                setFloat4 = { _, _, _, _, _ -> boxWrites[mi] = (boxWrites[mi] ?: 0) + 1 },
                setCubemap = { _, _ -> boxWrites[mi] = (boxWrites[mi] ?: 0) + 1 },
            )
            if (delta.writeDiffuseSh) {
                val coeffs = coordinator.currentDiffuseSh(probeId)
                    ?: if (globalShState.ready) globalShState.coeffs else null
                if (coeffs != null) writeSh(mi, coeffs)
            }
        }

        // Seed initial global outdoor sky SH.
        val outdoorSh = FloatArray(12) { idx -> 0.10f + idx * 0.01f }
        assertTrue(
            IblDiffuseShBindingLogic.broadcastGlobalDiffuseSh(
                sh12 = outdoorSh,
                globalState = globalShState,
                forEachActiveLitPrim = { action -> allLitInstances.forEach(action) },
                forEachMirror = { action -> mirrorInstances.forEach(action) },
                isInstanceAlive = { true },
                hasPerProbeDiffuseSh = { mi -> coordinator.hasBoundDiffuseShForInstance(mi) },
                applyGlobalToInstance = { mi -> writeSh(mi, globalShState.coeffs) },
            ),
        )

        val roomAUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 10f, 25f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(4f, 4f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 0.8f,
            weight = 1f,
        )
        val roomBUniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(30f, 10f, 25f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 5f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 0.4f,
            weight = 1f,
        )
        val roomASh = FloatArray(12) { idx -> 0.80f + idx * 0.02f }
        val roomBSh = FloatArray(12) { idx -> 0.20f + idx * 0.03f }

        // Bind Room A with warm SH, Room B with cool SH, and Room C with pending SH (null).
        assertEquals(
            1,
            coordinator.updateProbe(
                probeLocalId = 101L,
                texture = "cubeA",
                uniforms = roomAUniforms,
                diffuseSh12 = roomASh,
                isInstanceAlive = { true },
                applyToInstance = { mi, tex, uni, delta -> applyBucketUpdate(101L, mi, tex, uni, delta) },
            ),
        )
        assertEquals(
            1,
            coordinator.updateProbe(
                probeLocalId = 202L,
                texture = "cubeB",
                uniforms = roomBUniforms,
                diffuseSh12 = roomBSh,
                isInstanceAlive = { true },
                applyToInstance = { mi, tex, uni, delta -> applyBucketUpdate(202L, mi, tex, uni, delta) },
            ),
        )
        assertEquals(
            1,
            coordinator.updateProbe(
                probeLocalId = 303L,
                texture = "cubeC",
                uniforms = roomBUniforms,
                diffuseSh12 = null,
                isInstanceAlive = { true },
                applyToInstance = { mi, tex, uni, delta -> applyBucketUpdate(303L, mi, tex, uni, delta) },
            ),
        )

        assertTrue(coordinator.hasBoundDiffuseShForInstance(roomAObj))
        assertTrue(coordinator.hasBoundDiffuseShForInstance(roomBObj))
        assertFalse("Pending-SH bucket must not report bound diffuse SH", coordinator.hasBoundDiffuseShForInstance(pendingProbeObj))
        assertFalse(coordinator.hasBoundDiffuseShForInstance(outdoorObj))
        assertEquals(roomASh[0], shWrites[roomAObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(roomBSh[0], shWrites[roomBObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(outdoorSh[0], shWrites[pendingProbeObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)

        // Global SH rebroadcast must NOT overwrite Room A or Room B, while updating pending bucket, outdoor, and mirror.
        val updatedGlobalSh = FloatArray(12) { idx -> 0.50f + idx * 0.01f }
        assertTrue(
            IblDiffuseShBindingLogic.broadcastGlobalDiffuseSh(
                sh12 = updatedGlobalSh,
                globalState = globalShState,
                forEachActiveLitPrim = { action -> allLitInstances.forEach(action) },
                forEachMirror = { action -> mirrorInstances.forEach(action) },
                isInstanceAlive = { true },
                hasPerProbeDiffuseSh = { mi -> coordinator.hasBoundDiffuseShForInstance(mi) },
                applyGlobalToInstance = { mi -> writeSh(mi, globalShState.coeffs) },
            ),
        )
        assertEquals(roomASh[0], shWrites[roomAObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(roomBSh[0], shWrites[roomBObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(updatedGlobalSh[0], shWrites[pendingProbeObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(updatedGlobalSh[0], shWrites[outdoorObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(updatedGlobalSh[0], shWrites[mirrorObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)

        // Updating only Room A's SH emits DIFFUSE_SH_ONLY with zero box-probe uniform writes and leaves Room B untouched.
        val boxWritesBeforeShOnly = boxWrites[roomAObj] ?: 0
        val roomAUpdatedSh = FloatArray(12) { idx -> 0.95f + idx * 0.02f }
        var observedDelta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta? = null
        assertEquals(
            1,
            coordinator.updateProbe(
                probeLocalId = 101L,
                texture = "cubeA",
                uniforms = roomAUniforms,
                diffuseSh12 = roomAUpdatedSh,
                isInstanceAlive = { true },
                applyToInstance = { mi, tex, uni, delta ->
                    observedDelta = delta
                    applyBucketUpdate(101L, mi, tex, uni, delta)
                },
            ),
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.DIFFUSE_SH_ONLY, observedDelta)
        assertEquals(boxWritesBeforeShOnly, boxWrites[roomAObj] ?: 0)
        assertEquals(roomAUpdatedSh[0], shWrites[roomAObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
        assertEquals(roomBSh[0], shWrites[roomBObj]!![IblDiffuseShBindingLogic.PARAM_SH0]!![0], 1e-6f)
    }

    @Test
    fun newlyCreatedBucketedInstancesInheritBucketShAndUnbindOrRetireRestoresGlobalSh() {
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        val globalShState = IblDiffuseShBindingState()
        val boxCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val globalSh = FloatArray(12) { idx -> 0.15f + idx * 0.01f }
        assertTrue(globalShState.updateIfChanged(globalSh))

        val probeASh = FloatArray(12) { idx -> 0.75f + idx * 0.02f }
        val probeBSh = FloatArray(12) { idx -> 0.35f + idx * 0.02f }
        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 10f, 20f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 5f, 3f),
            maxMipLevel = 6f,
            iblIntensity = 0.9f,
            weight = 1f,
        )

        val instA = "inst_a"
        val instB = "inst_b"
        val instC = "inst_c"
        coordinator.register(10L, instA)
        coordinator.register(20L, instB)
        coordinator.register(30L, instC)

        val instanceSh = HashMap<String, FloatArray>()
        fun bindBucket(probeId: Long, tex: String, sh: FloatArray?) {
            val _ = coordinator.updateProbe(
                probeLocalId = probeId,
                texture = tex,
                uniforms = uniforms,
                diffuseSh12 = sh,
                isInstanceAlive = { true },
                applyToInstance = { mi, _, _, delta ->
                    if (delta.writeDiffuseSh) {
                        val coeffs = coordinator.currentDiffuseSh(probeId) ?: globalShState.coeffs
                        instanceSh[mi] = coeffs.copyOf()
                    }
                },
            )
        }
        bindBucket(10L, "cubeA", probeASh)
        bindBucket(20L, "cubeB", probeBSh)
        bindBucket(30L, "cubeC", null)

        // Newly created instance in bound bucket 10 inherits bucket SH; pending bucket 30 and unbucketed inherit global SH.
        val inheritedBound = IblDiffuseShBindingLogic.resolveInitialDiffuseSh(
            localProbeId = 10L,
            bucketDiffuseSh = coordinator.currentDiffuseSh(10L),
            globalState = globalShState,
        )
        assertNotNull(inheritedBound)
        assertEquals(probeASh[0], inheritedBound!![0], 1e-6f)

        val inheritedPending = IblDiffuseShBindingLogic.resolveInitialDiffuseSh(
            localProbeId = 30L,
            bucketDiffuseSh = coordinator.currentDiffuseSh(30L),
            globalState = globalShState,
        )
        assertNotNull(inheritedPending)
        assertEquals(globalSh[0], inheritedPending!![0], 1e-6f)

        val inheritedUnbucketed = IblDiffuseShBindingLogic.resolveInitialDiffuseSh(
            localProbeId = 0L,
            bucketDiffuseSh = null,
            globalState = globalShState,
        )
        assertNotNull(inheritedUnbucketed)
        assertEquals(globalSh[0], inheritedUnbucketed!![0], 1e-6f)

        // Deactivating bucket 10 via unbindInactiveProbes restores global SH on instA without affecting instB.
        assertEquals(
            1,
            coordinator.unbindInactiveProbes(
                activeProbeIds = setOf(20L, 30L),
                isInstanceAlive = { true },
                applyToInstance = { mi, _, _, delta ->
                    assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND_WITH_SH, delta)
                    if (delta.writeDiffuseSh) {
                        instanceSh[mi] = globalShState.coeffs.copyOf()
                    }
                },
            ),
        )
        assertEquals(globalSh[0], instanceSh[instA]!![0], 1e-6f)
        assertEquals(probeBSh[0], instanceSh[instB]!![0], 1e-6f)
        assertFalse(coordinator.hasBoundDiffuseSh(10L))
        assertTrue(coordinator.hasBoundDiffuseSh(20L))

        // Retiring cubeB via unbindRetiringProbeInstances restores global SH on instB.
        val unbound = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
            retiringTextures = listOf("cubeB"),
            bucketCoordinator = coordinator,
            forEachRetired = {},
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { true },
            capsFor = { boxCaps },
            setFloat = { _, _, _ -> },
            setCubemap = { _, _, _ -> },
            onRestoreDiffuseSh = { mi -> instanceSh[mi] = globalShState.coeffs.copyOf() },
        )
        assertEquals(1, unbound)
        assertEquals(globalSh[0], instanceSh[instB]!![0], 1e-6f)
        assertFalse(coordinator.hasBoundDiffuseSh(20L))

        // Global clear via unbindAllInstancesIfBound also restores global SH when a bucket had bound SH.
        bindBucket(10L, "cubeA", probeASh)
        assertEquals(probeASh[0], instanceSh[instA]!![0], 1e-6f)
        val globalBoxState = LocalBoxProbeBindingState<String>()
        val cleared = LocalBoxProbeBindingLogic.unbindAllInstancesIfBound(
            globalState = globalBoxState,
            bucketCoordinator = coordinator,
            activeInstances = { listOf(instA) },
            retiredInstances = { emptyList() },
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { true },
            capsFor = { boxCaps },
            setFloat = { _, _, _ -> },
            setCubemap = { _, _, _ -> },
            onRestoreDiffuseSh = { mi -> instanceSh[mi] = globalShState.coeffs.copyOf() },
        )
        assertEquals(1, cleared)
        assertEquals(globalSh[0], instanceSh[instA]!![0], 1e-6f)
        assertFalse(coordinator.hasAnyBoundDiffuseSh())
    }

    @Test
    fun perProbeAmbianceIndependentlyScalesSpecularRadianceAndDiffuseShAndSanitizesNonFinite() {
        val iblState = IndirectLightState<String>()
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { idx -> if (idx < 3) 0.25f else 0f }

        // Camera is inside a dim probe (ambiance = 0.2), while another visible probe has bright ambiance = 1.5
        // and a third enclosed dark probe has ambiance = 0.0.
        val init = iblState.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = 0.2f,
        ) as IndirectLightState.UpdateDecision.Rebuild
        iblState.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        val dimRadiance = LocalBoxProbeBindingLogic.resolveRadianceScale(iblState.skyProbeScale, localProbeAmbiance = 0.2f)
        val brightRadiance = LocalBoxProbeBindingLogic.resolveRadianceScale(iblState.skyProbeScale, localProbeAmbiance = 1.5f)
        val darkRadiance = LocalBoxProbeBindingLogic.resolveRadianceScale(iblState.skyProbeScale, localProbeAmbiance = 0f)
        val clampedHighRadiance = LocalBoxProbeBindingLogic.resolveRadianceScale(
            iblState.skyProbeScale,
            localProbeAmbiance = REFLECTION_PROBE_MAX_AMBIANCE + 50f,
        )
        val clampedLowRadiance = LocalBoxProbeBindingLogic.resolveRadianceScale(
            iblState.skyProbeScale,
            localProbeAmbiance = -5f,
        )
        assertTrue("Bright probe radiance must exceed dim camera probe radiance", brightRadiance > dimRadiance)
        assertEquals(0f, darkRadiance, 1e-6f)
        assertEquals(0f, clampedLowRadiance, 1e-6f)
        assertEquals(
            LocalBoxProbeBindingLogic.resolveRadianceScale(iblState.skyProbeScale, REFLECTION_PROBE_MAX_AMBIANCE),
            clampedHighRadiance,
            1e-5f,
        )

        val rawProbeSh = FloatArray(DynamicSH.SH_COEFFS) { idx ->
            when (idx) {
                0 -> 0.60f
                1 -> 0.40f
                2 -> 0.20f
                5 -> Float.NaN
                8 -> Float.POSITIVE_INFINITY
                else -> 0.05f
            }
        }
        val scratch = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT)

        // Pending null SH returns false so bucket falls back to global SH.
        assertFalse(LocalBoxProbeBindingLogic.scaleProbeDiffuseSh(null, 1000f, scratch))

        // Bright probe SH scales independently of camera probe's 0.2 ambiance.
        val brightIntensity = iblState.resolveEffectiveIblIntensityForProbe(1.5f, fallbackAmbient = floatArrayOf(0f, 0f, 0f))
        val dimIntensity = iblState.resolveEffectiveIblIntensityForProbe(0.2f, fallbackAmbient = floatArrayOf(0f, 0f, 0f))
        assertTrue("Bright probe effective IBL intensity must exceed dim camera probe intensity", brightIntensity > dimIntensity)
        assertTrue(LocalBoxProbeBindingLogic.scaleProbeDiffuseSh(rawProbeSh, brightIntensity, scratch))
        val expectedBrightScale = brightIntensity * kotlin.math.PI.toFloat()
        assertEquals(rawProbeSh[0] * expectedBrightScale, scratch[0], 1e-3f)
        assertEquals(rawProbeSh[1] * expectedBrightScale, scratch[1], 1e-3f)
        assertEquals(0f, scratch[5], 0f)
        assertEquals(0f, scratch[8], 0f)

        // Dark enclosed probe (ambiance = 0f) returns true with all-zero SH instead of falling back to outdoor sky SH.
        val darkIntensity = iblState.resolveEffectiveIblIntensityForProbe(0f, fallbackAmbient = ambient)
        assertEquals(0f, darkIntensity, 0f)
        assertTrue(LocalBoxProbeBindingLogic.scaleProbeDiffuseSh(rawProbeSh, darkIntensity, scratch))
        assertTrue("Dark enclosed probe must bind all-zero diffuse SH", scratch.all { it == 0f })
    }

    @Test
    fun steadyStateBucketUpdateWithUnchangedShEmitsNoneAndZeroUniformRebuilds() {
        val state = LocalBoxProbeBindingState<String>()
        val sh = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT) { idx -> 0.30f + idx * 0.02f }

        val initialDelta = state.updateFromTransform(
            texture = "probeCube",
            centerX = 12f,
            centerY = 24f,
            centerZ = 36f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.75f,
            weight = 1f,
            diffuseSh12 = sh,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL_WITH_SH, initialDelta)
        assertEquals(1, state.uniformRebuildCount)

        // Repeated steady-state frames (including sub-epsilon SH drift) return NONE with zero uniform rebuilds.
        val subEpsilonSh = sh.copyOf().apply { this[0] += 1e-5f }
        repeat(10) {
            val steadyDelta = state.updateFromTransform(
                texture = "probeCube",
                centerX = 12f,
                centerY = 24f,
                centerZ = 36f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                halfExtentX = 5f,
                halfExtentY = 4f,
                halfExtentZ = 3f,
                maxMipLevel = 6f,
                iblIntensity = 0.75f,
                weight = 1f,
                diffuseSh12 = subEpsilonSh,
            )
            assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, steadyDelta)
        }
        assertEquals(1, state.uniformRebuildCount)

        // SH-only change above epsilon returns DIFFUSE_SH_ONLY without rebuilding BoxProbeUniforms.
        val movedSh = sh.copyOf().apply { this[2] += 0.05f }
        val shOnlyDelta = state.updateFromTransform(
            texture = "probeCube",
            centerX = 12f,
            centerY = 24f,
            centerZ = 36f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.75f,
            weight = 1f,
            diffuseSh12 = movedSh,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.DIFFUSE_SH_ONLY, shOnlyDelta)
        assertEquals("SH-only update must not allocate or rebuild BoxProbeUniforms", 1, state.uniformRebuildCount)
        assertEquals(movedSh[2], state.currentDiffuseSh!![2], 1e-6f)
    }

    @Test
    fun shouldUseNativeIblForProbeRoutesOnlySettledCameraProbeAndPreservesTransitions() {
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { idx -> if (idx < 3) 0.4f else 0f }
        val roomASh = FloatArray(DynamicSH.SH_COEFFS) { idx -> if (idx < 3) 0.8f else 0f }
        val roomBSh = FloatArray(DynamicSH.SH_COEFFS) { idx -> if (idx < 3) 0.25f else 0f }
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val iblState = IndirectLightState<String>()

        // Before IndirectLight is installed, never enable native IBL routing.
        assertFalse(
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = false,
                boundReflectionsMatchesProbe = true,
                isReflectionsTransitioning = false,
                probeHasSh = true,
                isUsingLocalProbeSh = true,
            ),
        )

        // Install outdoor sky IBL.
        val init = iblState.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
        ) as IndirectLightState.UpdateDecision.Rebuild
        iblState.onLightBuilt(init.shFingerprint, init.reflections, init.intensity)

        // Enter Room A with a smooth 0.35s cross-fade transition.
        val enterDecision = iblState.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = roomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        if (enterDecision is IndirectLightState.UpdateDecision.Rebuild) {
            iblState.onLightBuilt(enterDecision.shFingerprint, enterDecision.reflections, enterDecision.intensity)
        }
        assertTrue("Entering Room A must mark cubemap transition active", iblState.isReflectionsTransitioning)
        assertFalse(
            "Room A must stay on secondary postAdd path while Scene.indirectLight transitions from skyCube",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomACube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )

        // Advance transition to completion (0.35s).
        repeat(25) {
            val step = iblState.stepTransition(1f / 60f)
            if (step is IndirectLightState.UpdateDecision.Rebuild) {
                iblState.onLightBuilt(step.shFingerprint, step.reflections, step.intensity)
            }
        }
        assertFalse("Transition must settle after 0.35s", iblState.isReflectionsTransitioning)
        assertTrue(
            "Settled camera probe Room A must route through native IBL",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomACube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )

        // Adjacent Room B (non-camera probe) must NEVER route through native IBL.
        assertFalse(
            "Secondary probe Room B must remain on postLightingColor path",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = false,
                iblInstalled = true,
                boundReflectionsMatchesProbe = false,
                isReflectionsTransitioning = false,
                probeHasSh = true,
                isUsingLocalProbeSh = true,
            ),
        )

        // SH-only refinement on already-bound Room A cubemap keeps isReflectionsTransitioning == false,
        // so Room A stays on native IBL with SSAO intact during the SH blend.
        val refinedRoomASh = roomASh.copyOf().apply { this[0] = 0.9f }
        val shOnlyDecision = iblState.planReflectionsUpdate(
            reflections = "roomACube",
            shOverride = refinedRoomASh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        if (shOnlyDecision is IndirectLightState.UpdateDecision.Rebuild) {
            iblState.onLightBuilt(shOnlyDecision.shFingerprint, shOnlyDecision.reflections, shOnlyDecision.intensity)
        }
        assertTrue("SH-only update is transitioning SH", iblState.isTransitioning)
        assertFalse("SH-only update must not flag a cubemap swap transition", iblState.isReflectionsTransitioning)
        assertTrue(
            "Camera probe stays on native IBL during SH-only refinement",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomACube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )

        // Camera-probe handoff from Room A to Room B:
        // Room A immediately becomes secondary (useNativeIbl = false), and Room B waits for transition to settle.
        val handoff = iblState.planReflectionsUpdate(
            reflections = "roomBCube",
            shOverride = roomBSh,
            transitionSeconds = IndirectLightState.DEFAULT_TRANSITION_DURATION_SECONDS,
        )
        if (handoff is IndirectLightState.UpdateDecision.Rebuild) {
            iblState.onLightBuilt(handoff.shFingerprint, handoff.reflections, handoff.intensity)
        }
        assertTrue(iblState.isReflectionsTransitioning)
        assertFalse(
            "Former camera probe Room A switches to secondary probe immediately on handoff",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = false,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomACube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )
        assertFalse(
            "New camera probe Room B waits for cubemap+SH transition to settle before native IBL",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomBCube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )
        repeat(25) {
            val step = iblState.stepTransition(1f / 60f)
            if (step is IndirectLightState.UpdateDecision.Rebuild) {
                iblState.onLightBuilt(step.shFingerprint, step.reflections, step.intensity)
            }
        }
        assertTrue(
            "Room B enables native IBL once Scene.indirectLight settles on roomBCube + roomBSh",
            LocalBoxProbeBindingLogic.shouldUseNativeIblForProbe(
                isCameraProbe = true,
                iblInstalled = true,
                boundReflectionsMatchesProbe = iblState.boundReflections === "roomBCube",
                isReflectionsTransitioning = iblState.isReflectionsTransitioning,
                probeHasSh = true,
                isUsingLocalProbeSh = iblState.isUsingLocalProbeSh,
            ),
        )
    }

    @Test
    fun useNativeIblFlagEncodesInParamsWTriggersWriteParamsOnlyAndPreservesCubemapRetirementSafety() {
        val state = LocalBoxProbeBindingState<String>()
        val caps = LocalBoxProbeBindingLogic.BoxProbeParamCaps(
            hasWeight = true,
            hasCenter = true,
            hasAxisX = true,
            hasAxisY = true,
            hasAxisZ = true,
            hasHalfExtents = true,
            hasParams = true,
            hasMap = true,
        )

        val initialDelta = state.updateFromTransform(
            texture = "roomACube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.8f,
            weight = LocalBoxProbeBindingLogic.resolveBucketProbeWeight(),
            useNativeIbl = false,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL, initialDelta)

        var lastParams = FloatArray(4)
        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = state.currentTexture,
            fallbackCubemap = "whiteCubemap",
            uniforms = state.currentUniforms,
            caps = caps,
            delta = initialDelta,
            setFloat = { _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { name, x, y, z, w ->
                if (name == LocalBoxProbeBindingLogic.PARAM_PARAMS) {
                    lastParams = floatArrayOf(x, y, z, w)
                }
            },
            setCubemap = { _, _ -> },
        )
        assertEquals("Secondary probe must write uLocalProbeParams.w = 0f", 0f, lastParams[3], 0f)

        // Toggling useNativeIbl true must emit a params-only delta (no map or geometry rewrite).
        val nativeDelta = state.updateFromTransform(
            texture = "roomACube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.8f,
            weight = LocalBoxProbeBindingLogic.resolveBucketProbeWeight(),
            useNativeIbl = true,
        )
        assertTrue("Toggling useNativeIbl must set writeParams", nativeDelta.writeParams)
        assertFalse("Toggling useNativeIbl must not rewrite map", nativeDelta.writeMap)
        assertFalse("Toggling useNativeIbl must not rewrite geometry", nativeDelta.writeGeometry)
        assertFalse("Toggling useNativeIbl must not rewrite weight", nativeDelta.writeWeight)

        LocalBoxProbeBindingLogic.applyBoxProbeParams(
            probeTexture = state.currentTexture,
            fallbackCubemap = "whiteCubemap",
            uniforms = state.currentUniforms,
            caps = caps,
            delta = nativeDelta,
            setFloat = { _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { name, x, y, z, w ->
                if (name == LocalBoxProbeBindingLogic.PARAM_PARAMS) {
                    lastParams = floatArrayOf(x, y, z, w)
                }
            },
            setCubemap = { _, _ -> },
        )
        assertEquals("Camera probe native IBL must write uLocalProbeParams.w = 1f", 1f, lastParams[3], 0f)

        // Steady state with useNativeIbl = true emits NONE.
        val steadyDelta = state.updateFromTransform(
            texture = "roomACube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.8f,
            weight = LocalBoxProbeBindingLogic.resolveBucketProbeWeight(),
            useNativeIbl = true,
        )
        assertEquals(LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.NONE, steadyDelta)

        // Cubemap lifetime safety: even when useNativeIbl = true, retiring roomACube is detected
        // and rebound back to whiteCubemap.
        assertTrue("State must still track roomACube for retirement safety", state.referencesAny(listOf("roomACube")))
        val coordinator = LocalBoxProbeBucketCoordinator<String, String>()
        coordinator.register(probeLocalId = 42L, instance = "miRoomA")
        val _ = coordinator.updateProbeFromTransform(
            probeLocalId = 42L,
            texture = "roomACube",
            centerX = 10f,
            centerY = 20f,
            centerZ = 30f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 5f,
            halfExtentY = 4f,
            halfExtentZ = 3f,
            maxMipLevel = 6f,
            iblIntensity = 0.8f,
            weight = LocalBoxProbeBindingLogic.resolveBucketProbeWeight(),
            useNativeIbl = true,
            isInstanceAlive = { true },
            applyToInstance = { _, _, _, _ -> },
        )
        val reboundMaps = mutableMapOf<String, String>()
        val unboundCount = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
            retiringTextures = listOf("roomACube"),
            bucketCoordinator = coordinator,
            forEachRetired = {},
            fallbackCubemap = "whiteCubemap",
            isInstanceAlive = { true },
            capsFor = { caps },
            setFloat = { _, _, _ -> },
            setCubemap = { mi, _, tex -> reboundMaps[mi] = tex },
        )
        assertEquals(1, unboundCount)
        assertEquals("whiteCubemap", reboundMaps["miRoomA"])
    }

    @Test
    fun sphericalProbeEnclosingResolutionIncludesNonMirrorSpheresAndExcludesMirrors() {
        val sphereProbe = prim(
            localId = 701L,
            pos = Vec3(10f, 0f, 3f),
            scale = Vec3(10f, 6f, 6f), // Ellipsoid half-extents (5, 3, 3)
            reflectionProbe = ReflectionProbeParams(ambiance = 0.25f, isBox = false),
        )
        val mirrorProbe = prim(
            localId = 702L,
            pos = Vec3(10f, 0f, 3f),
            scale = Vec3(2f, 2f, 2f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.0f, isBox = false, isMirror = true),
        )
        val scene = SceneStore().apply {
            putForTest(sphereProbe)
            putForTest(mirrorProbe)
        }
        val candidates = listOf(sphereProbe, mirrorProbe)

        // Point inside both sphereProbe and mirrorProbe resolves to sphereProbe (mirror ignored).
        assertEquals(
            701L,
            ReflectionProbeEvaluator.findEnclosingProbeAmong(
                scene = scene,
                pointX = 10f,
                pointY = 0f,
                pointZ = 3f,
                candidates = candidates,
                boxOnly = false,
            )?.localId ?: 0L,
        )
        // Point inside the elongated X-axis of the ellipsoid (dx=4 < 5, dy=0, dz=0) resolves to sphereProbe.
        assertEquals(
            701L,
            ReflectionProbeEvaluator.findEnclosingProbeAmong(
                scene = scene,
                pointX = 14f,
                pointY = 0f,
                pointZ = 3f,
                candidates = candidates,
                boxOnly = false,
            )?.localId ?: 0L,
        )
        // Point in the bounding-box corner (dx=4, dy=2.5, dz=0 -> (4/5)^2 + (2.5/3)^2 > 1) is outside ellipsoid -> 0L.
        assertEquals(
            0L,
            ReflectionProbeEvaluator.findEnclosingProbeAmong(
                scene = scene,
                pointX = 14f,
                pointY = 2.5f,
                pointZ = 3f,
                candidates = candidates,
                boxOnly = false,
            )?.localId ?: 0L,
        )
        // Mirror-only candidate list resolves to 0L.
        assertEquals(
            0L,
            ReflectionProbeEvaluator.findEnclosingProbeAmong(
                scene = scene,
                pointX = 10f,
                pointY = 0f,
                pointZ = 3f,
                candidates = listOf(mirrorProbe),
                boxOnly = false,
            )?.localId ?: 0L,
        )
    }

    @Test
    fun localBoxProbeBucketsUpdateProbeFromTransformForwardsIsSphereToParamsZ() {
        val buckets = LocalBoxProbeBucketCoordinator<String, String>()
        buckets.register(probeLocalId = 801L, instance = "mi_sphere")
        buckets.register(probeLocalId = 802L, instance = "mi_box")

        val paramsByMi = HashMap<String, FloatArray>()
        val caps = LocalBoxProbeBindingLogic.BoxProbeParamCaps(
            hasWeight = true,
            hasCenter = true,
            hasAxisX = true,
            hasAxisY = true,
            hasAxisZ = true,
            hasHalfExtents = true,
            hasParams = true,
            hasMap = true,
        )
        fun applyRecorded(
            mi: String,
            tex: String?,
            uni: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
            delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta,
        ) {
            LocalBoxProbeBindingLogic.applyBoxProbeParams(
                probeTexture = tex,
                fallbackCubemap = "whiteCubemap",
                uniforms = uni,
                caps = caps,
                delta = delta,
                setFloat = { _, _ -> },
                setFloat3 = { _, _, _, _ -> },
                setFloat4 = { name, x, y, z, w ->
                    if (name == LocalBoxProbeBindingLogic.PARAM_PARAMS) {
                        paramsByMi[mi] = floatArrayOf(x, y, z, w)
                    }
                },
                setCubemap = { _, _ -> },
            )
        }

        val sphereUpdated = buckets.updateProbeFromTransform(
            probeLocalId = 801L,
            texture = "sphereCube",
            centerX = 1f,
            centerY = 2f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 4f,
            halfExtentY = 4f,
            halfExtentZ = 4f,
            maxMipLevel = 6f,
            iblIntensity = 1.25f,
            weight = 1f,
            isSphere = true,
            isInstanceAlive = { true },
            applyToInstance = ::applyRecorded,
        )
        val boxUpdated = buckets.updateProbeFromTransform(
            probeLocalId = 802L,
            texture = "boxCube",
            centerX = 10f,
            centerY = 2f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 4f,
            halfExtentY = 4f,
            halfExtentZ = 4f,
            maxMipLevel = 6f,
            iblIntensity = 1.25f,
            weight = 1f,
            isSphere = false,
            isInstanceAlive = { true },
            applyToInstance = ::applyRecorded,
        )

        assertEquals(1, sphereUpdated)
        assertEquals(1, boxUpdated)
        assertEquals("Spherical probe must write 1f to uLocalProbeParams.z", 1f, paramsByMi["mi_sphere"]!![2], 0f)
        assertEquals("Box probe must write 0f to uLocalProbeParams.z", 0f, paramsByMi["mi_box"]!![2], 0f)

        // Switching probe 801L from sphere to box updates uLocalProbeParams.z to 0f.
        val toggled = buckets.updateProbeFromTransform(
            probeLocalId = 801L,
            texture = "sphereCube",
            centerX = 1f,
            centerY = 2f,
            centerZ = 3f,
            rotX = 0f,
            rotY = 0f,
            rotZ = 0f,
            rotW = 1f,
            halfExtentX = 4f,
            halfExtentY = 4f,
            halfExtentZ = 4f,
            maxMipLevel = 6f,
            iblIntensity = 1.25f,
            weight = 1f,
            isSphere = false,
            isInstanceAlive = { true },
            applyToInstance = ::applyRecorded,
        )
        assertEquals(1, toggled)
        assertEquals("Toggled probe must update uLocalProbeParams.z to 0f", 0f, paramsByMi["mi_sphere"]!![2], 0f)
    }
}
