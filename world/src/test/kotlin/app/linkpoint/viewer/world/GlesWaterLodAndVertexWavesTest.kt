package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesWaterMeshGlOps
import app.linkpoint.viewer.world.gles.GlesWaterMeshTierController
import app.linkpoint.viewer.world.gles.GlesWaterPlaneBuffers
import app.linkpoint.viewer.world.gles.GlesWaterUniformPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for GLES water LOD grid tier gating, GPU buffer swap lifecycle,
 * ES 2.0 / ES 3.0 vertex shader analytic wave contracts, and flat-surface invariants on
 * [DeviceTier.CONSTRAINED] and marked water prims.
 */
class GlesWaterLodAndVertexWavesTest {
    private class RecordingWaterMeshGlOps : GlesWaterMeshGlOps {
        var nextHandle: Int = 10
        var failNextUpload: Boolean = false
        var returnPartialZeroIbo: Boolean = false
        val events = mutableListOf<String>()
        val uploadedMeshes = mutableListOf<WaterLodGrid.Mesh>()
        val uploadedBuffers = mutableListOf<GlesWaterPlaneBuffers>()
        val deletedBuffers = mutableListOf<GlesWaterPlaneBuffers>()

        override fun upload(mesh: WaterLodGrid.Mesh): GlesWaterPlaneBuffers? {
            uploadedMeshes.add(mesh)
            if (failNextUpload) {
                failNextUpload = false
                events.add("upload_failed:${mesh.vertexCount}")
                return null
            }
            val vbo = nextHandle++
            val ibo = if (returnPartialZeroIbo) {
                returnPartialZeroIbo = false
                0
            } else {
                nextHandle++
            }
            val buf = GlesWaterPlaneBuffers(
                vbo = vbo,
                ibo = ibo,
                vboBytes = mesh.positions.size * 4L,
                iboBytes = mesh.indices.size * 2L,
                indexCount = mesh.indexCount,
            )
            uploadedBuffers.add(buf)
            events.add("upload:${buf.vbo}/${buf.ibo}:${mesh.vertexCount}")
            return buf
        }

        override fun delete(buffers: GlesWaterPlaneBuffers) {
            deletedBuffers.add(buffers)
            events.add("delete:${buffers.vbo}/${buffers.ibo}")
        }
    }

    @Test
    fun waterShaderVertexStagePortsCameraSnappingAndAnalyticWavesOnEs2AndEs3WithZeroTextureFetches() {
        val texFetchRegex = Regex("""\btexture(?:2D|Lod)?\s*\(""")

        for (useEs3 in listOf(false, true)) {
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = useEs3)
            val vs = pair.vertexSource
            val fs = pair.fragmentSource
            val expectedHeader = if (useEs3) "#version 300 es" else "#version 100"
            val expectedHighp = if (useEs3) "highp" else "HIGHP"

            assertTrue("Expected $expectedHeader header", vs.startsWith(expectedHeader))
            assertTrue("Expected mapWaterGridAxis in vertex shader", vs.contains("float mapWaterGridAxis(float localCoord, float origin)"))
            assertTrue(
                "Expected computeWaterVertexWorldPosition in vertex shader",
                vs.contains("vec3 computeWaterVertexWorldPosition(vec2 localPos, float baseZ)"),
            )
            assertTrue("Expected 8.0m snap step", vs.contains("const float WATER_GRID_SNAP_STEP = 8.0;"))
            assertTrue("Expected 64.0m attenuation start", vs.contains("const float WATER_ATTEN_START = 64.0;"))
            assertTrue("Expected 256.0m attenuation end", vs.contains("const float WATER_ATTEN_END = 256.0;"))
            assertTrue(
                "Expected 264.0m exterior margin clamp",
                vs.contains("float outerMargin = WATER_ATTEN_END + WATER_GRID_SNAP_STEP;"),
            )
            assertTrue(
                "Expected monotonic negative outer ring map",
                vs.contains("return mix(WATER_BOUNDS_MIN, origin - WATER_ATTEN_END, t);"),
            )
            assertTrue(
                "Expected monotonic positive outer ring map",
                vs.contains("return mix(origin + WATER_ATTEN_END, WATER_BOUNDS_MAX, t);"),
            )
            assertTrue(
                "Expected smoothstep wave attenuation",
                vs.contains("float atten = 1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam);"),
            )
            assertTrue(
                "Expected bypass keeping uModel transform intact when disabled",
                vs.contains("if (uWaterWaveParams.x > 0.5 || uWaterWaveParams.y > 0.0001)"),
            )
            assertTrue("Expected uWaterWaveParams uniform", vs.contains("uniform vec4 uWaterWaveParams;"))
            assertTrue("Expected uWaveFrequency uniform", vs.contains("uniform vec4 uWaveFrequency;"))
            assertTrue("Expected uWavePhase uniform", vs.contains("uniform vec4 uWavePhase;"))
            assertTrue("Expected uWaveAmplitude uniform", vs.contains("uniform vec4 uWaveAmplitude;"))
            assertTrue("Expected uWaveDirection01 uniform", vs.contains("uniform vec4 uWaveDirection01;"))
            assertTrue("Expected uWaveDirection23 uniform", vs.contains("uniform vec4 uWaveDirection23;"))
            assertTrue("Expected $expectedHighp uCameraPos in vertex shader", vs.contains("uniform $expectedHighp vec3 uCameraPos;"))
            assertTrue("Expected $expectedHighp uTime in vertex shader", vs.contains("uniform $expectedHighp float uTime;"))
            assertTrue("Expected $expectedHighp vWorldPos in vertex shader", vs.contains("$expectedHighp vec3 vWorldPos;"))
            assertTrue("Expected matching $expectedHighp uCameraPos in fragment shader", fs.contains("uniform $expectedHighp vec3 uCameraPos;"))
            assertTrue("Expected matching $expectedHighp uTime in fragment shader", fs.contains("uniform $expectedHighp float uTime;"))
            assertFalse("Water vertex shader must perform zero texture fetches", texFetchRegex.containsMatchIn(vs))
        }
    }

    @Test
    fun tierControllerSelectsFlatQuadOnConstrainedAndLodGridOnStandardAndHighEndWithOrderedSwaps() {
        val glOps = RecordingWaterMeshGlOps()
        val controller = GlesWaterMeshTierController(initialTier = DeviceTier.CONSTRAINED, glOps = glOps)

        assertTrue(controller.initialize())
        assertFalse("CONSTRAINED must use flat quad", controller.usesLodGrid)
        assertFalse("CONSTRAINED must disable camera follow", controller.waterCameraFollow)
        assertEquals(0f, controller.waveDisplacementScale, 0f)
        assertEquals(6, controller.indexCount)
        assertEquals(4L * 3L * 4L, controller.vboBytes)
        assertEquals(6L * 2L, controller.iboBytes)
        assertEquals(60L, controller.totalBytes)
        val initialQuad = glOps.uploadedBuffers.single()

        // CONSTRAINED -> STANDARD uploads LOD grid first, then deletes old flat quad.
        assertTrue(controller.updateDeviceTier(DeviceTier.STANDARD))
        assertTrue("STANDARD must use WaterLodGrid", controller.usesLodGrid)
        assertTrue("STANDARD must enable camera follow", controller.waterCameraFollow)
        assertEquals(WaterMaterialDriver.STANDARD_WAVE_DISPLACEMENT_SCALE, controller.waveDisplacementScale, 0f)
        val lodMesh = WaterLodGrid.build()
        assertEquals(lodMesh.indexCount, controller.indexCount)
        assertEquals(lodMesh.positions.size * 4L, controller.vboBytes)
        assertEquals(lodMesh.indices.size * 2L, controller.iboBytes)
        assertEquals(lodMesh.positions.size * 4L + lodMesh.indices.size * 2L, controller.totalBytes)
        val lodBuffers = glOps.uploadedBuffers.last()
        assertEquals(
            listOf(
                "upload:${initialQuad.vbo}/${initialQuad.ibo}:4",
                "upload:${lodBuffers.vbo}/${lodBuffers.ibo}:${lodMesh.vertexCount}",
                "delete:${initialQuad.vbo}/${initialQuad.ibo}",
            ),
            glOps.events,
        )

        // STANDARD -> HIGH_END updates displacement scale without recreating GPU buffers.
        val uploadsBeforeHighEnd = glOps.uploadedBuffers.size
        val deletesBeforeHighEnd = glOps.deletedBuffers.size
        assertTrue(controller.updateDeviceTier(DeviceTier.HIGH_END))
        assertTrue(controller.usesLodGrid)
        assertTrue(controller.waterCameraFollow)
        assertEquals(WaterMaterialDriver.HIGH_END_WAVE_DISPLACEMENT_SCALE, controller.waveDisplacementScale, 0f)
        assertEquals(uploadsBeforeHighEnd, glOps.uploadedBuffers.size)
        assertEquals(deletesBeforeHighEnd, glOps.deletedBuffers.size)
        assertEquals(lodBuffers.vbo, controller.vbo)
        assertEquals(lodBuffers.ibo, controller.ibo)

        // HIGH_END -> CONSTRAINED uploads flat quad first, then deletes LOD buffers.
        assertTrue(controller.updateDeviceTier(DeviceTier.CONSTRAINED))
        assertFalse(controller.usesLodGrid)
        assertFalse(controller.waterCameraFollow)
        assertEquals(0f, controller.waveDisplacementScale, 0f)
        assertEquals(6, controller.indexCount)
        assertEquals(60L, controller.totalBytes)
        val flatAgain = glOps.uploadedBuffers.last()
        assertEquals(
            listOf(
                "upload:${flatAgain.vbo}/${flatAgain.ibo}:4",
                "delete:${lodBuffers.vbo}/${lodBuffers.ibo}",
            ),
            glOps.events.takeLast(2),
        )
    }

    @Test
    fun failedTierSwapPreservesPreviousBuffersAndLifecycleCleanupRespectsContextLoss() {
        val glOps = RecordingWaterMeshGlOps()
        val controller = GlesWaterMeshTierController(initialTier = DeviceTier.STANDARD, glOps = glOps)

        // Tier change before initialize() performs zero GL calls; initialize() uploads updated tier.
        assertTrue(controller.updateDeviceTier(DeviceTier.HIGH_END))
        assertTrue(glOps.events.isEmpty())
        assertTrue(controller.initialize())
        val initialLod = glOps.uploadedBuffers.single()
        val initialIndexCount = controller.indexCount
        val initialTotalBytes = controller.totalBytes

        // Failed upload (null) keeps previous LOD buffers and tier intact.
        glOps.failNextUpload = true
        assertFalse(controller.updateDeviceTier(DeviceTier.CONSTRAINED))
        assertTrue(controller.usesLodGrid)
        assertEquals(DeviceTier.HIGH_END, controller.currentDeviceTier)
        assertEquals(initialLod.vbo, controller.vbo)
        assertEquals(initialLod.ibo, controller.ibo)
        assertEquals(initialIndexCount, controller.indexCount)
        assertEquals(initialTotalBytes, controller.totalBytes)
        assertTrue("Old buffers must not be deleted on failed upload", glOps.deletedBuffers.isEmpty())

        // Partial handle upload (ibo == 0) deletes the partial handle and preserves old LOD buffers.
        glOps.returnPartialZeroIbo = true
        assertFalse(controller.updateDeviceTier(DeviceTier.CONSTRAINED))
        assertTrue(controller.usesLodGrid)
        assertEquals(initialLod.vbo, controller.vbo)
        assertEquals(initialLod.ibo, controller.ibo)
        assertEquals(1, glOps.deletedBuffers.size)
        assertEquals(0, glOps.deletedBuffers.single().ibo)

        // handleContextLost() clears state without calling glDeleteBuffers.
        val deletesBeforeContextLost = glOps.deletedBuffers.size
        controller.handleContextLost()
        assertEquals(0, controller.vbo)
        assertEquals(0, controller.ibo)
        assertEquals(0, controller.indexCount)
        assertEquals(0L, controller.totalBytes)
        assertEquals(deletesBeforeContextLost, glOps.deletedBuffers.size)

        // Re-initialize after context loss, then destroy() deletes GPU buffers.
        assertTrue(controller.initialize())
        val recreated = glOps.uploadedBuffers.last()
        controller.destroy()
        assertEquals(0, controller.vbo)
        assertEquals(0, controller.ibo)
        assertEquals(0, controller.indexCount)
        assertEquals(0L, controller.totalBytes)
        assertEquals(recreated, glOps.deletedBuffers.last())
    }

    @Test
    fun uniformPolicyZeroesDisplacementOnConstrainedAndWaterPrimsAndScalesStandardAndHighEnd() {
        val constrained = GlesWaterUniformPolicy.resolveRegionVertexWaves(
            usesLodGrid = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(0f, constrained.cameraFollow, 0f)
        assertEquals(0f, constrained.displacementScale, 0f)
        assertEquals(0f, constrained.dynamicWaves, 0f)

        // If flat quad is still bound on STANDARD/HIGH_END (e.g. failed swap), stay flat.
        val flatFallback = GlesWaterUniformPolicy.resolveRegionVertexWaves(
            usesLodGrid = false,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(0f, flatFallback.cameraFollow, 0f)
        assertEquals(0f, flatFallback.displacementScale, 0f)
        assertEquals(0f, flatFallback.dynamicWaves, 0f)

        val standard = GlesWaterUniformPolicy.resolveRegionVertexWaves(
            usesLodGrid = true,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1f, standard.cameraFollow, 0f)
        assertEquals(0.14f, standard.displacementScale, 1e-6f)
        assertEquals(1f, standard.dynamicWaves, 0f)

        val highEnd = GlesWaterUniformPolicy.resolveRegionVertexWaves(
            usesLodGrid = true,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(1f, highEnd.cameraFollow, 0f)
        assertEquals(0.22f, highEnd.displacementScale, 1e-6f)
        assertEquals(1f, highEnd.dynamicWaves, 0f)

        val prim = GlesWaterUniformPolicy.resolvePrimVertexWaves()
        assertEquals(0f, prim.cameraFollow, 0f)
        assertEquals(0f, prim.displacementScale, 0f)
        assertEquals(0f, prim.dynamicWaves, 0f)

        // Pin 4-wave tables to WaterMaterialDriver's WATER_WAVES constants.
        assertEquals(4, GlesWaterUniformPolicy.WAVE_FREQUENCY.size)
        assertEquals(4, GlesWaterUniformPolicy.WAVE_PHASE.size)
        assertEquals(4, GlesWaterUniformPolicy.WAVE_AMPLITUDE.size)
        assertEquals(4, GlesWaterUniformPolicy.WAVE_DIRECTION_01.size)
        assertEquals(4, GlesWaterUniformPolicy.WAVE_DIRECTION_23.size)
        assertEquals(1.7f, GlesWaterUniformPolicy.WAVE_AMPLITUDE.sum(), 1e-6f)
    }

    @Test
    fun glesMeshControllerDowngradesImmediatelyDebouncesUpgradeAndPreservesPolicyAcrossContextLoss() {
        val glOps = RecordingWaterMeshGlOps()
        val controller = GlesWaterMeshTierController(
            initialTier = DeviceTier.HIGH_END,
            glOps = glOps,
            upgradeHysteresisFrames = 3,
        )

        assertTrue(controller.initialize())
        assertTrue(controller.usesLodGrid)
        assertTrue(controller.waterCameraFollow)
        assertEquals(0.22f, controller.waveDisplacementScale, 1e-6f)
        val initialLod = glOps.uploadedBuffers.single()

        // Battery Saver downgrades immediately to flat quad and deletes LOD buffers.
        val batterySaverConfig = RegionWaterMeshPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            effectsBudgetTier = EffectsQualityTier.HIGH,
            batterySaverEnabled = true,
        )
        assertTrue(controller.updatePolicy(batterySaverConfig))
        assertFalse(controller.usesLodGrid)
        assertFalse(controller.waterCameraFollow)
        assertEquals(0f, controller.waveDisplacementScale, 0f)
        assertEquals(6, controller.indexCount)
        assertEquals(60L, controller.totalBytes)
        assertEquals(listOf(initialLod), glOps.deletedBuffers)

        // Context loss while constrained preserves FLAT_QUAD config on re-initialize.
        controller.handleContextLost()
        assertTrue(controller.initialize())
        assertFalse(controller.usesLodGrid)
        assertEquals(6, controller.indexCount)
        val reinitFlat = glOps.uploadedBuffers.last()

        // Transient recovery (< 3 frames) interrupted by thermal throttling causes zero uploads.
        val unconstrainedHigh = RegionWaterMeshPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            effectsBudgetTier = EffectsQualityTier.HIGH,
        )
        val uploadsBeforeRecovery = glOps.uploadedBuffers.size
        assertFalse(controller.updatePolicy(unconstrainedHigh))
        assertFalse(controller.updatePolicy(unconstrainedHigh))
        assertFalse(
            controller.updatePolicy(
                RegionWaterMeshPolicy.resolve(
                    deviceTier = DeviceTier.HIGH_END,
                    effectsBudgetTier = EffectsQualityTier.HIGH,
                    thermalThrottling = true,
                ),
            ),
        )
        assertEquals(uploadsBeforeRecovery, glOps.uploadedBuffers.size)
        assertFalse(controller.usesLodGrid)

        // Sustained 3 unconstrained frames upgrade back to WaterLodGrid and delete flat quad.
        assertFalse(controller.updatePolicy(unconstrainedHigh))
        assertFalse(controller.updatePolicy(unconstrainedHigh))
        assertTrue(controller.updatePolicy(unconstrainedHigh))
        assertTrue(controller.usesLodGrid)
        assertTrue(controller.waterCameraFollow)
        assertEquals(0.22f, controller.waveDisplacementScale, 1e-6f)
        assertEquals(reinitFlat, glOps.deletedBuffers.last())

        // Failed downgrade upload keeps previous LOD buffers intact.
        glOps.failNextUpload = true
        assertFalse(controller.updatePolicy(RegionWaterMeshConfig.FLAT_QUAD))
        assertTrue(controller.usesLodGrid)
        assertEquals(0.22f, controller.waveDisplacementScale, 1e-6f)
    }

    @Test
    fun uniformPolicyMatchesFilamentAcrossPresetPowerThermalConserveAndGpuOverloadTransitions() {
        for (tier in DeviceTier.entries) {
            for (budgetTier in EffectsQualityTier.entries) {
                for (battery in listOf(false, true)) {
                    for (thermal in listOf(false, true)) {
                        for (conserve in listOf(false, true)) {
                            for (gpuOverloaded in listOf(false, true)) {
                                val expected = RegionWaterMeshPolicy.resolve(
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                val fromParams = GlesWaterUniformPolicy.resolveRegionVertexWaves(
                                    usesLodGrid = expected.usesLodGrid,
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                val fromConfig = GlesWaterUniformPolicy.resolveRegionVertexWaves(
                                    usesLodGrid = expected.usesLodGrid,
                                    config = expected,
                                )
                                assertEquals(fromConfig, fromParams)
                                assertEquals(if (expected.usesLodGrid) 1f else 0f, fromParams.cameraFollow, 0f)
                                assertEquals(expected.waveDisplacementScale, fromParams.displacementScale, 1e-6f)
                                assertEquals(if (expected.usesLodGrid) 1f else 0f, fromParams.dynamicWaves, 0f)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun waterShadersCoupleAnalyticVertexSwellGradientIntoFragmentNormalBeforeLightingAndReflection() {
        for (useEs3 in listOf(false, true)) {
            val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = useEs3)
            val vs = pair.vertexSource
            val fs = pair.fragmentSource

            assertTrue("Expected computeWaterWaveSlope helper in vertex shader", vs.contains("vec2 computeWaterWaveSlope(vec2 worldXY)"))
            assertTrue("Expected vWaveSlope varying output in vertex shader", vs.contains("vec2 vWaveSlope;"))
            assertTrue("Expected 4-octave analytic cosine derivative in vertex shader", vs.contains("amplitude.x * frequency.x * cos(dot(uWaveDirection01.xy, worldXY)"))
            assertTrue("Expected 4-octave analytic cosine derivative octave 4 in vertex shader", vs.contains("amplitude.w * frequency.w * cos(dot(uWaveDirection23.zw, worldXY)"))
            assertTrue("Expected vWaveSlope varying input in fragment shader", fs.contains("vec2 vWaveSlope;"))

            val slopeFoldIdx = fs.indexOf("n = normalize(vec3(n.xy - vWaveSlope, n.z));")
            val ndvIdx = fs.indexOf("float ndv = clamp(abs(dot(n, viewDir)), 0.0, 1.0);")
            val fresnelIdx = fs.indexOf("float fresnel = clamp(uFresnelParams.y")
            val specIdx = fs.indexOf("float spec = pow(max(dot(n, halfVec), 0.0)")
            assertTrue("Fragment shader must fold -vWaveSlope into normal n", slopeFoldIdx >= 0)
            assertTrue("Wave slope must fold into normal n before ndv", slopeFoldIdx < ndvIdx)
            assertTrue("Wave slope must fold into normal n before fresnel", slopeFoldIdx < fresnelIdx)
            assertTrue("Wave slope must fold into normal n before specular", slopeFoldIdx < specIdx)
        }
    }
}
