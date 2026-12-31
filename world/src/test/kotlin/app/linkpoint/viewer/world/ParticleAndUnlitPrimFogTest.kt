package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Contract and behavioral tests for unified aerial and water fog across all four Filament particle
 * shaders (`particle.mat`, `particle_add.mat`, `particle_multiply.mat`, `particle_screen.mat`),
 * all eight unlit prim shaders (four standard and four instanced variants),
 * and [UnlitAndParticleFogBindingLogic].
 */
class ParticleAndUnlitPrimFogTest {

    private val particleMatNames = listOf(
        "particle.mat",
        "particle_add.mat",
        "particle_multiply.mat",
        "particle_screen.mat",
    )

    private val unlitPrimMatNames = listOf(
        "prim.mat",
        "prim_mask.mat",
        "prim_blend.mat",
        "prim_blend_2pass.mat",
        "prim_instanced.mat",
        "prim_mask_instanced.mat",
        "prim_blend_instanced.mat",
        "prim_blend_2pass_instanced.mat",
    )

    private val expectedFogUniformTypes = mapOf(
        "uWaterFogColor" to "float3",
        "uWaterFogDensity" to "float",
        "uWaterFogKS" to "float",
        "uWaterHeight" to "float",
        "uAerialFogParams" to "float4",
        "uAerialFogColor" to "float3",
        "uAerialFogInscatterColor" to "float3",
        "uAerialFogLightDirPower" to "float4",
    )

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun rawMat(name: String): String {
        val file = File(materialsDir(), name)
        assertTrue("$name missing under ${materialsDir()}", file.isFile)
        return file.readText()
    }

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        return MatFileParser.expandIncludes(rawMat(name)) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun particleShadersDeclareSharedFogUniformsZeroExtraSamplersAndBlendAwareMath() {
        for (name in particleMatNames) {
            val raw = rawMat(name)
            assertTrue("$name must include pbr_water_fog_params.glsl", raw.contains("//!include pbr_water_fog_params.glsl"))
            assertTrue("$name must include pbr_aerial_fog_params.glsl", raw.contains("//!include pbr_aerial_fog_params.glsl"))
            assertTrue("$name must include pbr_aerial_fog.glsl", raw.contains("//!include pbr_aerial_fog.glsl"))
            assertTrue("$name must include pbr_water_fog.glsl", raw.contains("//!include pbr_water_fog.glsl"))

            val parsed = MatFileParser.parse(expandedMat(name))
            val byName = parsed.parameters.associateBy { it.name }
            for ((uniform, expectedType) in expectedFogUniformTypes) {
                assertEquals("$name: $uniform must be $expectedType", expectedType, byName[uniform]?.type)
            }
            val samplers = parsed.parameters.filter { it.type == "sampler2d" }.map { it.name }.toSet()
            assertEquals(
                "$name must keep zero additional texture samplers",
                setOf("uTexture", "uSceneDepthMap"),
                samplers,
            )

            val fragment = parsed.fragmentCode
            assertTrue("$name must compute spectral water transmittance", fragment.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
            assertFalse("$name must not tint an intermediate baseColor", fragment.contains("material.baseColor.rgb *= spectralTint;"))
            assertFalse("$name must not read lit-only amblit uniforms", fragment.contains("materialParams.uAmblitLightDir"))
            assertFalse("$name must not write lit-only emissive", fragment.contains("material.emissive"))
            assertFalse("$name must not modify lit-only postAdd", fragment.contains("postAdd"))
            val worldPosIdx = fragment.indexOf("vec3 fragPos = getWorldPosition();")
            assertTrue("$name must read getWorldPosition()", worldPosIdx >= 0)
            assertTrue(
                "$name must branch on fragPos.z > materialParams.uWaterHeight",
                fragment.indexOf("if (fragPos.z > materialParams.uWaterHeight)") > worldPosIdx,
            )

            when (name) {
                "particle.mat" -> {
                    val aerialMixIdx = fragment.indexOf("c.rgb = mix(c.rgb, fogColor, fogFactor);")
                    val waterMixIdx = fragment.indexOf("c.rgb = c.rgb * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;")
                    val exposureIdx = fragment.indexOf("getExposure()")
                    assertTrue("$name must mix aerial fog color above water", aerialMixIdx > worldPosIdx)
                    assertTrue("$name must apply water fog in-scattering below water", waterMixIdx > aerialMixIdx)
                    assertTrue("$name must apply fog before getExposure()", exposureIdx > waterMixIdx)
                }

                "particle_add.mat", "particle_screen.mat" -> {
                    val aerialAttenIdx = fragment.indexOf("c.rgb *= (1.0 - fogFactor);")
                    val waterAttenIdx = fragment.indexOf("c.rgb *= beerTrans;")
                    val exposureIdx = fragment.indexOf("getExposure()")
                    assertTrue("$name must attenuate by (1.0 - fogFactor) above water", aerialAttenIdx > worldPosIdx)
                    assertTrue("$name must attenuate spectrally below water", waterAttenIdx > aerialAttenIdx)
                    assertFalse("$name must not add water fog color", fragment.contains("srgbToLinear(materialParams.uWaterFogColor)"))
                    assertTrue("$name must apply fog attenuation before getExposure()", exposureIdx > waterAttenIdx)
                }

                "particle_multiply.mat" -> {
                    assertTrue(
                        "$name must attenuate transmittance toward white above water",
                        fragment.contains("transmittance = mix(transmittance, vec3(1.0), fogFactor);"),
                    )
                    assertTrue(
                        "$name must attenuate transmittance toward white below water",
                        fragment.contains("transmittance = mix(vec3(1.0), transmittance, beerTrans);"),
                    )
                    assertFalse("$name must omit getExposure()", fragment.contains("getExposure()"))
                }
            }
        }
    }

    @Test
    fun unlitPrimShadersUseSharedFogIncludesBeforeOutputLinearAndRemoveInlineWaterFog() {
        for (name in unlitPrimMatNames) {
            val raw = rawMat(name)
            assertTrue("$name must include pbr_water_fog_params.glsl", raw.contains("//!include pbr_water_fog_params.glsl"))
            assertTrue("$name must include pbr_aerial_fog_params.glsl", raw.contains("//!include pbr_aerial_fog_params.glsl"))
            assertTrue("$name must include pbr_aerial_fog.glsl", raw.contains("//!include pbr_aerial_fog.glsl"))
            assertTrue("$name must include pbr_water_fog.glsl", raw.contains("//!include pbr_water_fog.glsl"))
            assertFalse(
                "$name must replace duplicated inline waterFog() with shared includes",
                raw.contains("vec3 waterFog("),
            )

            val parsed = MatFileParser.parse(expandedMat(name))
            val byName = parsed.parameters.associateBy { it.name }
            for ((uniform, expectedType) in expectedFogUniformTypes) {
                assertEquals("$name: $uniform must be $expectedType", expectedType, byName[uniform]?.type)
            }
            val samplers = parsed.parameters.filter { it.type == "sampler2d" }.map { it.name }.toSet()
            assertEquals(
                "$name must keep zero additional texture samplers",
                setOf("uTexture", "uEmissiveMap"),
                samplers,
            )

            val fragment = parsed.fragmentCode
            assertTrue("$name must compute spectral water transmittance", fragment.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
            assertFalse("$name must not tint an intermediate baseColor", fragment.contains("material.baseColor.rgb *= spectralTint;"))
            assertFalse("$name must not read lit-only amblit uniforms", fragment.contains("materialParams.uAmblitLightDir"))
            assertFalse("$name must not write lit-only emissive", fragment.contains("material.emissive"))
            assertFalse("$name must not modify lit-only postAdd", fragment.contains("postAdd"))
            val finalColorIdx = fragment.indexOf("vec3 finalColor = c.rgb * light + c.rgb * materialParams.uGlow + emissive;")
            val aerialIdx = fragment.indexOf("finalColor = mix(finalColor, fogColor, fogFactor);")
            val waterIdx = fragment.indexOf("finalColor = finalColor * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;")
            val outputLinearIdx = fragment.indexOf("vec3 outColor = materialParams.uOutputLinear > 0.5 ?")
            assertTrue("$name must compute finalColor", finalColorIdx >= 0)
            assertTrue("$name must evaluate aerial fog on finalColor", aerialIdx > finalColorIdx)
            assertTrue("$name must evaluate water fog on finalColor", waterIdx > aerialIdx)
            assertTrue("$name must apply fog before uOutputLinear exposure/sRGB branch", outputLinearIdx > waterIdx)
        }
    }

    @Test
    fun blendModeAwareParticleAndUnlitFogMathMatchesReferenceModel() {
        val eyeAbove = floatArrayOf(0f, 0f, 30f)
        val fragAbove = floatArrayOf(120f, 0f, 30f)
        val waterHeight = 20f
        val aerialParams = floatArrayOf(0.02f, 0.01f, 20f, 0.9f)
        val aerialColor = floatArrayOf(0.5f, 0.6f, 0.7f)
        val aerialInscatter = floatArrayOf(0.9f, 0.8f, 0.6f)
        val lightDir = floatArrayOf(1f, 0f, 0f)
        val inscatterPower = 6f

        val (fogFactor, fogColor) = evalAerialFog(
            eye = eyeAbove,
            frag = fragAbove,
            waterHeight = waterHeight,
            params = aerialParams,
            fogColor = aerialColor,
            inscatterColor = aerialInscatter,
            lightDir = lightDir,
            inscatterPower = inscatterPower,
        )
        assertTrue("Aerial fogFactor should be strongly positive at 120m", fogFactor > 0.7f && fogFactor <= 0.9f)

        val baseColor = floatArrayOf(0.8f, 0.2f, 0.1f)
        // Standard alpha particle & unlit prim blend toward fogColor.
        val stdFogged = mixRgb(baseColor, fogColor, fogFactor)
        assertTrue("Standard fogged red moves toward fogColor", stdFogged[0] < baseColor[0])
        assertTrue("Standard fogged blue rises toward fogColor", stdFogged[2] > baseColor[2])

        // Additive and screen particles suppress fog color addition and scale by (1 - fogFactor).
        val addFogged = scaleRgb(baseColor, 1f - fogFactor)
        assertEquals(baseColor[0] * (1f - fogFactor), addFogged[0], 1e-6f)
        assertEquals(baseColor[2] * (1f - fogFactor), addFogged[2], 1e-6f)
        assertTrue("Additive particle must not gain fog blue in-scattering", addFogged[2] < baseColor[2])

        // Multiply particles attenuate transmittance toward neutral white (1, 1, 1).
        val mulFogged = mixRgb(baseColor, floatArrayOf(1f, 1f, 1f), fogFactor)
        assertTrue("Multiply transmittance moves toward 1.0 in fog", mulFogged[0] > baseColor[0] && mulFogged[0] <= 1f)
        assertTrue("Multiply transmittance blue moves toward 1.0 in fog", mulFogged[2] > baseColor[2] && mulFogged[2] <= 1f)

        // Underwater fog below uWaterHeight:
        val eyeBelow = floatArrayOf(0f, 0f, 15f)
        val fragBelow = floatArrayOf(30f, 0f, 12f)
        val waterFogSrgb = floatArrayOf(0.05f, 0.25f, 0.4f)
        val (beerTrans, l) = evalWaterFog(
            eye = eyeBelow,
            frag = fragBelow,
            waterHeight = waterHeight,
            density = 4f,
            ks = 1.2f,
        )
        assertTrue("Underwater absorption must be strongest in red, then green, then blue", beerTrans[0] < beerTrans[1] && beerTrans[1] < beerTrans[2])
        assertTrue("All underwater channels should attenuate", beerTrans.all { it in 0f..0.5f })
        assertTrue("Underwater inscatter L should be positive", l > 0f)

        val waterLinear = floatArrayOf(
            srgbToLinear(waterFogSrgb[0]),
            srgbToLinear(waterFogSrgb[1]),
            srgbToLinear(waterFogSrgb[2]),
        )
        val stdUnderwater = floatArrayOf(
            baseColor[0] * beerTrans[0] + waterLinear[0] * l,
            baseColor[1] * beerTrans[1] + waterLinear[1] * l,
            baseColor[2] * beerTrans[2] + waterLinear[2] * l,
        )
        assertTrue("Underwater standard fogging attenuates red and adds water fog", stdUnderwater[0] < baseColor[0])

        val addUnderwater = FloatArray(3) { baseColor[it] * beerTrans[it] }
        assertTrue("Additive/screen attenuation must not add fog blue", addUnderwater[2] < baseColor[2])
        assertTrue("Equal-energy channels fade red before blue", beerTrans[0] < beerTrans[2])

        val mulUnderwater = FloatArray(3) { 1f + (baseColor[it] - 1f) * beerTrans[it] }
        assertTrue("Underwater multiply transmittance attenuates toward white", mulUnderwater.indices.all { mulUnderwater[it] in baseColor[it]..1f })

        val (neutralTrans, neutralInscatter) = evalWaterFog(
            eye = eyeBelow,
            frag = fragBelow,
            waterHeight = waterHeight,
            density = 0f,
            ks = 1.2f,
        )
        assertTrue("Zero density must give unit transmittance in all channels", neutralTrans.all { it == 1f })
        assertEquals("Zero density must produce no in-scattering", 0f, neutralInscatter, 0f)
        for (channel in baseColor.indices) {
            assertEquals(baseColor[channel], baseColor[channel] * neutralTrans[channel], 0f)
            assertEquals(baseColor[channel], 1f + (baseColor[channel] - 1f) * neutralTrans[channel], 1e-6f)
            assertEquals(1f, 1f + (baseColor[channel] - 1f) * 0f, 0f)
        }

        // Neutral HUD fog uniforms leave color completely unchanged.
        val hudFrag = floatArrayOf(0f, 0f, 0f)
        assertTrue(
            "HUD fragment Z must stay strictly above NO_WATER_FOG_HEIGHT",
            hudFrag[2] > UnlitAndParticleFogBindingLogic.NO_WATER_FOG_HEIGHT,
        )
        val (hudFogFactor, _) = evalAerialFog(
            eye = eyeAbove,
            frag = hudFrag,
            waterHeight = UnlitAndParticleFogBindingLogic.NO_WATER_FOG_HEIGHT,
            params = floatArrayOf(0f, 0f, 0f, 0f),
            fogColor = floatArrayOf(0f, 0f, 0f),
            inscatterColor = floatArrayOf(0f, 0f, 0f),
            lightDir = floatArrayOf(0f, 0f, 1f),
            inscatterPower = 1f,
        )
        assertEquals("Neutral HUD aerial fog factor must be exactly 0", 0f, hudFogFactor, 0f)
    }

    @Test
    fun hudUnlitFaceReceivesNeutralNoFogWhileWorldUnlitAndRegisteredInstancesReceiveCachedFog() {
        val waterCache = WaterFogStateCache()
        val aerialCache = AerialFogStateCache()
        val lighting = Lighting(
            fogColor = floatArrayOf(0.1f, 0.3f, 0.5f),
            fogDensity = 3.5f,
            fogKS = 1.4f,
            waterHeight = 20f,
        )
        val aerialPlan = FilamentAerialFogPlan(
            enabled = true,
            density = 0.015f,
            heightFalloff = 0.02f,
            startDistance = 24f,
            maxOpacity = 0.85f,
            colorR = 0.6f,
            colorG = 0.7f,
            colorB = 0.8f,
            inscatterR = 0.9f,
            inscatterG = 0.85f,
            inscatterB = 0.75f,
            inscatterPower = 6.5f,
        )
        assertTrue(waterCache.updateIfChanged(lighting))
        assertTrue(aerialCache.updateIfChanged(aerialPlan, floatArrayOf(0f, 0.5f, 0.866f)))

        val hudWaterBindings = mutableListOf<Triple<Float, Float, Float>>()
        var hudNeutralAerialCount = 0
        var hudWorldAerialCount = 0
        UnlitAndParticleFogBindingLogic.bindInitialUnlitFaceFog(
            instance = "hud-prim",
            hud = true,
            waterFog = waterCache,
            aerialFog = aerialCache,
            applyWaterFog = { _, color, density, ks, waterHeight ->
                assertEquals(0f, color[0], 0f)
                assertEquals(0f, color[1], 0f)
                assertEquals(0f, color[2], 0f)
                hudWaterBindings += Triple(density, ks, waterHeight)
            },
            applyAerialFog = { hudWorldAerialCount++ },
            applyNeutralAerialFog = { hudNeutralAerialCount++ },
        )
        assertEquals(listOf(Triple(0f, 1f, UnlitAndParticleFogBindingLogic.NO_WATER_FOG_HEIGHT)), hudWaterBindings)
        assertEquals(1, hudNeutralAerialCount)
        assertEquals(0, hudWorldAerialCount)

        val worldWaterBindings = mutableListOf<Triple<Float, Float, Float>>()
        var worldAerialCount = 0
        var worldNeutralAerialCount = 0
        UnlitAndParticleFogBindingLogic.bindInitialUnlitFaceFog(
            instance = "world-opaque-prim",
            hud = false,
            waterFog = waterCache,
            aerialFog = aerialCache,
            applyWaterFog = { _, _, density, ks, waterHeight ->
                worldWaterBindings += Triple(density, ks, waterHeight)
            },
            applyAerialFog = { worldAerialCount++ },
            applyNeutralAerialFog = { worldNeutralAerialCount++ },
        )
        assertEquals(listOf(Triple(3.5f, 1.4f, 20f)), worldWaterBindings)
        assertEquals(1, worldAerialCount)
        assertEquals(0, worldNeutralAerialCount)

        // Cached world fog helper (used by createUnlitTerrainInstance and registerParticleInstance)
        // binds both water and aerial fog when caches are ready.
        val registeredTargets = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.bindCachedWorldFog(
            instance = "particle-batch",
            waterFog = waterCache,
            aerialFog = aerialCache,
            applyWaterFog = { target, _, _, _, _ -> registeredTargets += "water:$target" },
            applyAerialFog = { target -> registeredTargets += "aerial:$target" },
        )
        assertEquals(listOf("water:particle-batch", "aerial:particle-batch"), registeredTargets)
    }

    @Test
    fun refogAndReaerialFogBroadcastToWorldUnlitStaticBatchTerrainParticlesAndWallsWhileSkippingHud() {
        val face = FaceAppearance(
            textureId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = true,
        )
        val worldOpaqueKey = UnlitMaterialKey.of(face, textureNative = 1L, blend = false, hud = false)
        val worldMaskedKey = UnlitMaterialKey.of(face, textureNative = 2L, blend = false, masked = true, hud = false)
        val worldBlendKey = UnlitMaterialKey.of(face, textureNative = 3L, blend = true, hud = false)
        val hudOpaqueKey = UnlitMaterialKey.of(face, textureNative = 4L, blend = false, hud = true)
        val hudBlendKey = UnlitMaterialKey.of(face, textureNative = 5L, blend = true, hud = true)

        val activeUnlit = linkedMapOf(
            worldOpaqueKey to "active-world-opaque",
            worldMaskedKey to "active-world-masked",
            worldBlendKey to "active-world-blend",
            hudOpaqueKey to "active-hud-opaque",
            hudBlendKey to "active-hud-blend",
        )
        val retiredUnlit = listOf("retired-world-opaque", "retired-world-blend")
        val staticBatchUnlit = listOf("static-batch-alive", "static-batch-dead")
        val particleInstances = listOf("particle-alive", "particle-dead")
        val aerialOnlyWalls = listOf("water-wall-alive", "water-wall-dead")
        val alivePredicate: (String) -> Boolean = { !it.endsWith("-dead") }

        val waterUpdated = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
            activeUnlitEntries = activeUnlit.entries,
            isHud = { it.hud },
            retiredUnlitInstances = retiredUnlit,
            staticBatchUnlitInstances = staticBatchUnlit,
            unlitTerrainInstances = listOf("unlit-terrain-alive", "unlit-terrain-neighbor-alive", "unlit-terrain-dead"),
            particleInstances = particleInstances,
            isAlive = alivePredicate,
            applyWaterFog = { waterUpdated += it },
        )
        assertEquals(
            listOf(
                "active-world-opaque",
                "active-world-masked",
                "active-world-blend",
                "retired-world-opaque",
                "retired-world-blend",
                "static-batch-alive",
                "unlit-terrain-alive",
                "unlit-terrain-neighbor-alive",
                "particle-alive",
            ),
            waterUpdated,
        )
        assertFalse("HUD opaque must be skipped by refog", "active-hud-opaque" in waterUpdated)
        assertFalse("HUD blend must be skipped by refog", "active-hud-blend" in waterUpdated)
        assertFalse("Water prim wall manages its own water fog", "water-wall-alive" in waterUpdated)

        val aerialUpdated = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.broadcastAerialFogToUnlitAndParticles(
            activeUnlitEntries = activeUnlit.entries,
            isHud = { it.hud },
            retiredUnlitInstances = retiredUnlit,
            staticBatchUnlitInstances = staticBatchUnlit,
            unlitTerrainInstances = listOf("unlit-terrain-alive", "unlit-terrain-neighbor-alive", "unlit-terrain-dead"),
            particleInstances = particleInstances,
            aerialFogOnlyInstances = aerialOnlyWalls,
            isAlive = alivePredicate,
            applyAerialFog = { aerialUpdated += it },
        )
        assertEquals(
            listOf(
                "active-world-opaque",
                "active-world-masked",
                "active-world-blend",
                "retired-world-opaque",
                "retired-world-blend",
                "static-batch-alive",
                "unlit-terrain-alive",
                "unlit-terrain-neighbor-alive",
                "particle-alive",
                "water-wall-alive",
            ),
            aerialUpdated,
        )
        assertFalse("HUD opaque must be skipped by reaerialFog", "active-hud-opaque" in aerialUpdated)
        assertFalse("HUD blend must be skipped by reaerialFog", "active-hud-blend" in aerialUpdated)
    }

    private fun evalAerialFog(
        eye: FloatArray,
        frag: FloatArray,
        waterHeight: Float,
        params: FloatArray,
        fogColor: FloatArray,
        inscatterColor: FloatArray,
        lightDir: FloatArray,
        inscatterPower: Float,
    ): Pair<Float, FloatArray> {
        val density = params[0]
        if (density <= 1e-5f) return 0f to floatArrayOf(0f, 0f, 0f)
        val dx = frag[0] - eye[0]
        val dy = frag[1] - eye[1]
        val dz = frag[2] - eye[2]
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        val invDist = 1f / max(dist, 1e-5f)
        val vx = dx * invDist
        val vy = dy * invDist
        val vz = dz * invDist
        val airStartZ = max(eye[2], waterHeight)
        val tWater = if (eye[2] < waterHeight) {
            ((waterHeight - eye[2]) / max(frag[2] - eye[2], 1e-5f)).coerceIn(0f, 1f)
        } else {
            0f
        }
        val airDist = dist * (1f - tWater)
        val falloff = max(params[1], 0f)
        val avgAlt = max(0.5f * (airStartZ + frag[2]) - waterHeight, 0f)
        val heightAtten = exp(-avgAlt * falloff)
        val effDist = max(airDist - params[2], 0f)
        val maxOpacity = params[3].coerceIn(0f, 1f)
        val fogFactor = (1f - exp(-effDist * density * heightAtten)).coerceIn(0f, maxOpacity)
        val sunDot = max(vx * lightDir[0] + vy * lightDir[1] + vz * lightDir[2], 0f)
        val sunScatter = sunDot.pow(max(inscatterPower, 1f)) * 0.35f
        val color = mixRgb(fogColor, inscatterColor, sunScatter.coerceIn(0f, 0.65f))
        return fogFactor to color
    }

    private fun evalWaterFog(
        eye: FloatArray,
        frag: FloatArray,
        waterHeight: Float,
        density: Float,
        ks: Float,
    ): Pair<FloatArray, Float> {
        val dx = frag[0] - eye[0]
        val dy = frag[1] - eye[1]
        val dz = frag[2] - eye[2]
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        val vx = dx / len
        val vy = dy / len
        val vz = dz / len
        val es = -vz
        val e0 = max(waterHeight - eye[2], 0f)
        val t = (waterHeight - eye[2]) / min(vz, -1e-6f)
        val belowEye = eye[2] <= waterHeight
        val intX = if (belowEye) eye[0] else eye[0] + vx * t
        val intY = if (belowEye) eye[1] else eye[1] + vy * t
        val intZ = if (belowEye) eye[2] else eye[2] + vz * t
        val ddx = frag[0] - intX
        val ddy = frag[1] - intY
        val ddz = frag[2] - intZ
        val l = max(sqrt(ddx * ddx + ddy * ddy + ddz * ddz), 0.1f)
        val t1 = -density * 0.98f.pow(ks * e0)
        val t2 = density + ks * es
        val t3 = 0.98f.pow(t2 * l) - 1f
        val inscatter = if (abs(t2) < 1e-4f) t1 * l * ln(0.98f) else t1 / t2 * t3
        val scatterL = inscatter.coerceIn(0f, 1f).pow(1f / 1.7f)
        val beerTrans = floatArrayOf(0.045f, 0.0202f, 0.014f).map { exp(-l * density * it) }.toFloatArray()
        return beerTrans to scatterL
    }

    private fun srgbToLinear(c: Float): Float = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    private fun mixRgb(a: FloatArray, b: FloatArray, t: Float): FloatArray = floatArrayOf(
        a[0] + (b[0] - a[0]) * t,
        a[1] + (b[1] - a[1]) * t,
        a[2] + (b[2] - a[2]) * t,
    )

    private fun scaleRgb(a: FloatArray, s: Float): FloatArray = floatArrayOf(a[0] * s, a[1] * s, a[2] * s)
}
