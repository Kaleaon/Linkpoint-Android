package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesBrdfLutGenerator
import app.linkpoint.viewer.world.gles.GlesCubemapPacker
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShEvaluator
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSkyIblWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Behavioral unit tests for OpenGL ES 3.0 sky IBL cubemap packing, 128x128 split-sum BRDF LUT
 * generation, L2 SH diffuse irradiance scaling, reflection probe ambiance smoothing with
 * hysteresis, async worker generation gating, and ES 3.0 / ES 2.0 shader contracts.
 */
class GlesSkyIblTest {
    private class ManualExecutorService : AbstractExecutorService() {
        private val queue = ArrayDeque<Runnable>()
        private var terminated = false

        override fun execute(command: Runnable) {
            if (!terminated) queue.addLast(command)
        }

        fun runNext(): Boolean {
            val next = queue.removeFirstOrNull() ?: return false
            next.run()
            return true
        }

        fun runAll(): Int {
            var count = 0
            while (runNext()) count++
            return count
        }

        override fun shutdown() {
            terminated = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            terminated = true
            val remaining = queue.toMutableList()
            queue.clear()
            return remaining
        }

        override fun isShutdown(): Boolean = terminated

        override fun isTerminated(): Boolean = terminated

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = terminated
    }

    @Test
    fun cubemapPackerPacksAllSixFacesAcrossAllSevenMipsInR11G11B10FAndRgba8Fallback() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val cubemap = DynamicCubemap.generate(sky, state, size = DynamicCubemap.BASE_SIZE)
        assertEquals(64, cubemap.size)
        assertEquals(7, cubemap.levels)

        val packed = GlesCubemapPacker.packR11G11B10F(cubemap)
        assertEquals(64, packed.size)
        assertEquals(7, packed.levels)
        assertEquals(7, packed.r11g11b10fFaces.size)

        for (level in 0 until packed.levels) {
            val expectedEdge = 64 shr level
            val expectedBytes = expectedEdge * expectedEdge * 4
            assertEquals(DynamicCubemap.FACE_COUNT, packed.r11g11b10fFaces[level].size)
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                val r11Buf = packed.r11g11b10fFaces[level][face]
                assertEquals(expectedBytes, r11Buf.remaining())
                assertEquals(ByteOrder.nativeOrder(), r11Buf.order())

                val rgba8Buf = GlesCubemapPacker.unpackR11G11B10FToRgba8(
                    src = r11Buf,
                    texelCount = expectedEdge * expectedEdge,
                )
                assertEquals(expectedBytes, rgba8Buf.remaining())
                // Verify source buffer position was preserved.
                assertEquals(expectedBytes, r11Buf.remaining())
                // Verify alpha channel is always opaque 255 in RGBA8 fallback.
                for (t in 0 until expectedEdge * expectedEdge) {
                    val alpha = rgba8Buf.get(t * 4 + 3).toInt() and 0xFF
                    assertEquals(255, alpha)
                }
            }
        }

        // Zenith (+Z face) must be brighter than nadir (-Z face) in both R11F_G11F_B10F and RGBA8.
        val zenithRgba = GlesCubemapPacker.packFaceRgba8(cubemap, level = 6, face = DynamicCubemap.FACE_POS_Z)
        val nadirRgba = GlesCubemapPacker.packFaceRgba8(cubemap, level = 6, face = DynamicCubemap.FACE_NEG_Z)
        val zenithSum = (zenithRgba.get(0).toInt() and 0xFF) +
            (zenithRgba.get(1).toInt() and 0xFF) +
            (zenithRgba.get(2).toInt() and 0xFF)
        val nadirSum = (nadirRgba.get(0).toInt() and 0xFF) +
            (nadirRgba.get(1).toInt() and 0xFF) +
            (nadirRgba.get(2).toInt() and 0xFF)
        assertTrue("Zenith ($zenithSum) should be brighter than ground ($nadirSum)", zenithSum > nadirSum)
    }

    @Test
    fun brdfLutGenerationMeetsEnergyBoundsAndPacksRg16fAndRgba8Accurately() {
        assertEquals(128, GlesBrdfLutGenerator.LUT_SIZE)
        val data = GlesBrdfLutGenerator.cachedFloatData
        assertEquals(128 * 128 * 2, data.size)

        for (v in data) {
            assertTrue("BRDF LUT entry must be finite and in [0, 1], got $v", v.isFinite() && v in 0f..1f)
        }

        // Smooth normal incidence: scale close to 1, bias close to 0.
        val (smoothScale, smoothBias) = GlesBrdfLutGenerator.integrateBrdf(nDotV = 0.99f, roughness = 0.05f)
        assertTrue("Smooth normal incidence scale should be > 0.9, got $smoothScale", smoothScale > 0.9f)
        assertTrue("Smooth normal incidence bias should be < 0.05, got $smoothBias", smoothBias < 0.05f)

        // Grazing incidence: Fresnel bias rises substantially while scale drops.
        val (grazingScale, grazingBias) = GlesBrdfLutGenerator.integrateBrdf(nDotV = 0.05f, roughness = 0.1f)
        assertTrue(
            "Grazing bias ($grazingBias) should exceed normal-incidence bias ($smoothBias)",
            grazingBias > smoothBias + 0.3f,
        )
        assertTrue(
            "Grazing scale ($grazingScale) should be lower than normal-incidence scale ($smoothScale)",
            grazingScale < smoothScale,
        )

        // Verify RG16F half-float packing size and round-trip precision.
        val rg16f = GlesBrdfLutGenerator.packRg16fBuffer(data)
        assertEquals(128 * 128 * 4, rg16f.remaining())
        var maxHalfErr = 0f
        for (i in 0 until 128 * 128) {
            val s = GlesBrdfLutGenerator.halfToFloat(rg16f.getShort())
            val b = GlesBrdfLutGenerator.halfToFloat(rg16f.getShort())
            maxHalfErr = maxOf(maxHalfErr, abs(s - data[i * 2]), abs(b - data[i * 2 + 1]))
        }
        assertTrue("RG16F half-float round-trip max error should be < 0.002, got $maxHalfErr", maxHalfErr < 0.002f)

        // Verify RGBA8 fallback packing size and precision.
        val rgba8 = GlesBrdfLutGenerator.packRgba8Buffer(data)
        assertEquals(128 * 128 * 4, rgba8.remaining())
        for (i in 0 until 128 * 128) {
            val r = (rgba8.get().toInt() and 0xFF) / 255f
            val g = (rgba8.get().toInt() and 0xFF) / 255f
            val b = rgba8.get().toInt() and 0xFF
            val a = rgba8.get().toInt() and 0xFF
            assertTrue("RGBA8 R channel error < 0.005", abs(r - data[i * 2]) < 0.005f)
            assertTrue("RGBA8 G channel error < 0.005", abs(g - data[i * 2 + 1]) < 0.005f)
            assertEquals(0, b)
            assertEquals(255, a)
        }
    }

    @Test
    fun l2ShDiffuseIrradianceReflectsSkyDirectionalityAndScalesWithProbeAmbiance() {
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val sh = DynamicSH.computeSH(sky, state)
        assertEquals(DynamicSH.SH_COEFFS, sh.size)

        val ambient = floatArrayOf(sky.ambient[0].toFloat(), sky.ambient[1].toFloat(), sky.ambient[2].toFloat())
        val intensity = DynamicSH.iblIntensity(ambient, sky.reflectionProbeAmbiance)
        assertTrue("Noon IBL intensity should be positive, got $intensity", intensity > 0.1f)

        val upOutdoors = GlesShEvaluator.evalIrradiance(sh, 0f, 0f, 1f, intensity = intensity, ambiance = 1f)
        val downOutdoors = GlesShEvaluator.evalIrradiance(sh, 0f, 0f, -1f, intensity = intensity, ambiance = 1f)
        val upLum = 0.2126f * upOutdoors[0] + 0.7152f * upOutdoors[1] + 0.0722f * upOutdoors[2]
        val downLum = 0.2126f * downOutdoors[0] + 0.7152f * downOutdoors[1] + 0.0722f * downOutdoors[2]
        assertTrue("Upward-facing surface ($upLum) should receive more SH sky light than downward ($downLum)", upLum > downLum * 2f)

        // Probe ambiance 0.25 scales SH irradiance linearly by 0.25, and 0.0 darkens to zero.
        val upDimmed = GlesShEvaluator.evalIrradiance(sh, 0f, 0f, 1f, intensity = intensity, ambiance = 0.25f)
        for (c in 0..2) {
            assertEquals(upOutdoors[c] * 0.25f, upDimmed[c], 1e-5f)
        }
        val upEnclosed = GlesShEvaluator.evalIrradiance(sh, 0f, 0f, 1f, intensity = intensity, ambiance = 0f)
        for (c in 0..2) {
            assertEquals(0f, upEnclosed[c], 1e-6f)
        }
    }

    @Test
    fun reflectionProbeAmbianceSmoothsAndAppliesSpatialHysteresis() {
        val scene = SceneStore()
        val roomProbe = SimObject(
            localId = 100L,
            fullId = UUID(0L, 100L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 25f),
            scale = Vec3(8f, 8f, 4f), // half-extents: 4, 4, 2 -> x in [6, 14]
            rotation = Quat.IDENTITY,
            reflectionProbe = ReflectionProbeParams(ambiance = 0.15f, isBox = true, isMirror = false),
        )
        val mirrorProbe = SimObject(
            localId = 101L,
            fullId = UUID(0L, 101L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 25f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.IDENTITY,
            reflectionProbe = ReflectionProbeParams(ambiance = 0f, isBox = true, isMirror = true),
        )
        scene.putForTest(roomProbe)
        scene.putForTest(mirrorProbe)

        val smoother = LocalReflectionProbeAmbiance(tauSeconds = 0.25f)
        assertEquals(1f, smoother.currentAmbiance, 1e-6f)

        // Inside room: mirror probe is excluded when includeMirrors = false, so roomProbe wins.
        val inside = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            10f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = null,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertEquals(100L, inside?.localId)

        // Ambiance decays smoothly toward 0.15 without popping in a single frame.
        assertTrue(smoother.update(inside, dtSeconds = 0.1f))
        assertTrue("Expected partial decay, got ${smoother.currentAmbiance}", smoother.currentAmbiance in 0.2f..0.9f)
        for (step in 0 until 20) {
            val _ = smoother.update(inside, dtSeconds = 0.1f)
        }
        assertEquals(0.15f, smoother.currentAmbiance, 0.005f)

        // Stepping 0.10m outside x=14 (within 0.25m hysteresis margin) retains roomProbe.
        val edgeWithinHysteresis = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            14.10f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = inside?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertEquals(100L, edgeWithinHysteresis?.localId)

        // Stepping 0.50m outside x=14 (beyond 0.25m hysteresis margin) exits to outdoors (null) and recovers toward 1.0.
        val outside = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            14.50f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = inside?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertNull(outside)
        for (step in 0 until 30) {
            val _ = smoother.update(outside, dtSeconds = 0.1f)
        }
        assertEquals(1f, smoother.currentAmbiance, 0.005f)
    }

    @Test
    fun asyncWorkerDropsStaleGenerationsAndPausesOnInvalidate() {
        val executor = ManualExecutorService()
        var generateCount = 0
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val worker = GlesSkyIblWorker(
            executor = executor,
            ownsExecutor = false,
            cubemapSize = 8,
            generator = { s, st ->
                generateCount++
                DynamicCubemap.generate(s, st, size = 8)
            },
        )

        // Submit generation 1, then supersede with generation 2 before generation 1 runs.
        assertTrue(worker.request(fingerprint = 1001L, sky = sky, state = state))
        assertTrue(worker.request(fingerprint = 1002L, sky = sky, state = state))
        assertFalse("Duplicate in-flight fingerprint should be skipped", worker.request(1002L, sky, state))

        assertEquals(2, executor.runAll())
        assertEquals("Stale generation 1 should skip generation before running", 1, generateCount)

        val ready = worker.takeReady()
        assertNotNull(ready)
        assertEquals(1002L, ready!!.fingerprint)
        assertEquals(8, ready.packed.size)
        assertEquals(4, ready.packed.levels)
        worker.markInstalled(ready.fingerprint)
        assertFalse("Already installed fingerprint should be skipped", worker.request(1002L, sky, state))

        // Toggling dynamicSkyIbl off calls invalidate(), dropping any in-flight work.
        assertTrue(worker.request(fingerprint = 1003L, sky = sky, state = state))
        worker.invalidate()
        val _ = executor.runAll()
        assertNull("Invalidated build must not be returned", worker.takeReady())

        // Re-enabling dynamicSkyIbl allows rebuilding the same fingerprint cleanly.
        assertTrue(worker.request(fingerprint = 1003L, sky = sky, state = state))
        val _ = executor.runAll()
        val resumed = worker.takeReady()
        assertNotNull(resumed)
        assertEquals(1003L, resumed!!.fingerprint)
        worker.shutdown()
    }

    @Test
    fun es3LitAndTerrainShadersUseCubemapIblWhileEs2FallbackStaysUnchanged() {
        val litEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true).fragmentSource
        val riggedEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true).fragmentSource
        val terrainEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true).fragmentSource

        for ((name, fs) in listOf("PRIM_LIT" to litEs3, "RIGGED_MESH" to riggedEs3, "TERRAIN" to terrainEs3)) {
            assertTrue("$name ES3 must declare samplerCube uIblEnvMap", fs.contains("uniform samplerCube uIblEnvMap;"))
            assertTrue("$name ES3 must declare sampler2D uBrdfLut", fs.contains("uniform sampler2D uBrdfLut;"))
            assertTrue("$name ES3 must declare uIblSh[9]", fs.contains("uniform vec3 uIblSh[9];"))
            assertTrue(
                "$name ES3 must sample uIblEnvMap with textureLod",
                fs.contains("textureLod(uIblEnvMap, reflDir, roughness * uIblMaxMip)"),
            )
            assertTrue("$name ES3 must apply uIblAmbiance", fs.contains("uIblAmbiance"))
            assertTrue("$name ES3 must evaluate L2 SH irradiance", fs.contains("evalShIrradiance(n)"))
        }

        // Verify texture unit assignments stay disjoint and after spot projectors + projector shadow map.
        // Lit occlusion sampler2D owns unit 8; the IBL samplerCube must not share it.
        assertEquals(10, GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT)
        assertEquals(11, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT)
        assertEquals(9, GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT)
        assertEquals(10, GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT)

        // Verify ES 2.0 fallback shaders remain untouched without cubemap or IBL samplers.
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH, GlesShaderProgramId.TERRAIN)) {
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 must not declare samplerCube", es2Fs.contains("samplerCube"))
            assertFalse("${id.name} ES2 must not declare uIblEnvMap", es2Fs.contains("uIblEnvMap"))
            assertFalse("${id.name} ES2 must not declare uBrdfLut", es2Fs.contains("uBrdfLut"))
            assertFalse("${id.name} ES2 must not declare uIblSh", es2Fs.contains("uIblSh"))
        }
    }

    private fun createProgramWithUniforms(
        id: GlesShaderProgramId,
        uniforms: Map<String, Int>,
    ): GlesProgram {
        val program = GlesProgram(
            id = id,
            handle = 1,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val uniformCacheField =
            GlesProgram::class.java.getDeclaredField("uniformCache").apply { isAccessible = true }
        val uniformCache = uniformCacheField.get(program)
        val putMethod = Map::class.java.getMethod("put", Any::class.java, Any::class.java)
        for ((name, loc) in uniforms) {
            check(putMethod.invoke(uniformCache, name, loc) == null)
        }
        return program
    }

    private class RecordedIblGlCalls {
        var activeUnit: Int = -1
        val activatedUnits = mutableListOf<Int>()
        val boundTextures = mutableListOf<Triple<Int, Int, Int>>() // (unit, target, textureId)
        val uniformInts = mutableMapOf<Int, Int>()
        val uniformVec4s = mutableMapOf<Int, List<Float>>()

        val activateTextureUnit: (Int) -> Unit = { unit ->
            activeUnit = unit
            activatedUnits += unit
        }
        val glBindTexture: (Int, Int) -> Unit = { target, texture ->
            boundTextures += Triple(activeUnit, target, texture)
        }
        val glUniform1i: (Int, Int) -> Unit = { loc, value ->
            uniformInts[loc] = value
        }
        val glUniform4f: (Int, Float, Float, Float, Float) -> Unit = { loc, x, y, z, w ->
            uniformVec4s[loc] = listOf(x, y, z, w)
        }
    }

    @Test
    fun bindDisabledForProgramAssignsDedicatedLitUnitsZeroesParamsAndRestoresUnit0() {
        val locParams = 101
        val locEnv = 102
        val locLut = 103
        val program = createProgramWithUniforms(
            id = GlesShaderProgramId.PRIM_LIT,
            uniforms = mapOf(
                "uIblParams" to locParams,
                "uIblEnvMap" to locEnv,
                "uBrdfLut" to locLut,
            ),
        )
        val gl = RecordedIblGlCalls()

        GlesSkyIblManager.bindDisabledForProgram(
            program = program,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            activateTextureUnit = gl.activateTextureUnit,
            glBindTexture = gl.glBindTexture,
            glUniform1i = gl.glUniform1i,
            glUniform4f = gl.glUniform4f,
        )

        assertEquals(listOf(0f, 0f, 0f, 1f), gl.uniformVec4s[locParams])
        assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, gl.uniformInts[locEnv])
        assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, gl.uniformInts[locLut])
        assertEquals(
            listOf(
                Triple(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GLES20.GL_TEXTURE_CUBE_MAP, 0),
                Triple(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, GLES20.GL_TEXTURE_2D, 0),
            ),
            gl.boundTextures,
        )
        assertEquals(
            listOf(
                GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                0,
            ),
            gl.activatedUnits,
        )
        assertEquals(0, gl.activeUnit)
    }

    @Test
    fun bindForProgramWhenUninitializedOrAfterContextLostAssignsDedicatedUnitsAndRestoresUnit0() {
        val locParams = 201
        val locEnv = 202
        val locLut = 203
        val program = createProgramWithUniforms(
            id = GlesShaderProgramId.RIGGED_MESH,
            uniforms = mapOf(
                "uIblParams" to locParams,
                "uIblEnvMap" to locEnv,
                "uBrdfLut" to locLut,
            ),
        )
        val executor = ManualExecutorService()
        val manager = GlesSkyIblManager(workerExecutor = executor)
        try {
            // Uninitialized manager has zero texture handles (same state as after handleContextLost).
            val glInitial = RecordedIblGlCalls()
            manager.bindForProgram(
                program = program,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                ambiance = 0.75f,
                activateTextureUnit = glInitial.activateTextureUnit,
                glBindTexture = glInitial.glBindTexture,
                glUniform1i = glInitial.glUniform1i,
                glUniform4f = glInitial.glUniform4f,
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), glInitial.uniformVec4s[locParams])
            assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, glInitial.uniformInts[locEnv])
            assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, glInitial.uniformInts[locLut])
            assertEquals(
                listOf(
                    Triple(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GLES20.GL_TEXTURE_CUBE_MAP, 0),
                    Triple(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, GLES20.GL_TEXTURE_2D, 0),
                ),
                glInitial.boundTextures,
            )
            assertEquals(0, glInitial.activeUnit)

            // Context loss clears handles and must continue assigning reserved IBL units off unit 0.
            manager.handleContextLost()
            val glAfterLoss = RecordedIblGlCalls()
            manager.bindForProgram(
                program = program,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                ambiance = 1f,
                activateTextureUnit = glAfterLoss.activateTextureUnit,
                glBindTexture = glAfterLoss.glBindTexture,
                glUniform1i = glAfterLoss.glUniform1i,
                glUniform4f = glAfterLoss.glUniform4f,
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), glAfterLoss.uniformVec4s[locParams])
            assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, glAfterLoss.uniformInts[locEnv])
            assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, glAfterLoss.uniformInts[locLut])
            assertEquals(0, glAfterLoss.activeUnit)
        } finally {
            manager.handleContextLost()
            executor.shutdown()
        }
    }

    @Test
    fun bindTerrainIblWhenNullOrUninitializedAssignsTerrainUnitsAndRestoresUnit0() {
        val locParams = 301
        val locEnv = 302
        val locLut = 303
        val program = createProgramWithUniforms(
            id = GlesShaderProgramId.TERRAIN,
            uniforms = mapOf(
                "uIblParams" to locParams,
                "uIblEnvMap" to locEnv,
                "uBrdfLut" to locLut,
            ),
        )

        val glNull = RecordedIblGlCalls()
        GlesSkyIblManager.bindTerrainIbl(
            skyIbl = null,
            program = program,
            ambiance = 1f,
            activateTextureUnit = glNull.activateTextureUnit,
            glBindTexture = glNull.glBindTexture,
            glUniform1i = glNull.glUniform1i,
            glUniform4f = glNull.glUniform4f,
        )
        assertEquals(listOf(0f, 0f, 0f, 1f), glNull.uniformVec4s[locParams])
        assertEquals(GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT, glNull.uniformInts[locEnv])
        assertEquals(GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT, glNull.uniformInts[locLut])
        assertEquals(
            listOf(
                Triple(GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT, GLES20.GL_TEXTURE_CUBE_MAP, 0),
                Triple(GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT, GLES20.GL_TEXTURE_2D, 0),
            ),
            glNull.boundTextures,
        )
        assertEquals(
            listOf(
                GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT,
                GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                0,
            ),
            glNull.activatedUnits,
        )
        assertEquals(0, glNull.activeUnit)

        val executor = ManualExecutorService()
        val uninitialized = GlesSkyIblManager(workerExecutor = executor)
        try {
            val glUninit = RecordedIblGlCalls()
            GlesSkyIblManager.bindTerrainIbl(
                skyIbl = uninitialized,
                program = program,
                ambiance = 0.5f,
                activateTextureUnit = glUninit.activateTextureUnit,
                glBindTexture = glUninit.glBindTexture,
                glUniform1i = glUninit.glUniform1i,
                glUniform4f = glUninit.glUniform4f,
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), glUninit.uniformVec4s[locParams])
            assertEquals(GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT, glUninit.uniformInts[locEnv])
            assertEquals(GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT, glUninit.uniformInts[locLut])
            assertEquals(0, glUninit.activeUnit)
        } finally {
            uninitialized.handleContextLost()
            executor.shutdown()
        }
    }

    @Test
    fun bindDisabledForProgramSkipsMissingUniformsAndStillRestoresUnit0() {
        val program = createProgramWithUniforms(
            id = GlesShaderProgramId.PRIM_LIT,
            uniforms = mapOf(
                "uIblParams" to -1,
                "uIblEnvMap" to -1,
                "uBrdfLut" to -1,
            ),
        )
        val gl = RecordedIblGlCalls()

        GlesSkyIblManager.bindDisabledForProgram(
            program = program,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            activateTextureUnit = gl.activateTextureUnit,
            glBindTexture = gl.glBindTexture,
            glUniform1i = gl.glUniform1i,
            glUniform4f = gl.glUniform4f,
        )

        assertTrue("Missing uIblParams must not call glUniform4f", gl.uniformVec4s.isEmpty())
        assertTrue("Missing samplers must not call glUniform1i", gl.uniformInts.isEmpty())
        assertTrue("Missing samplers must not bind textures", gl.boundTextures.isEmpty())
        assertEquals(listOf(0), gl.activatedUnits)
        assertEquals(0, gl.activeUnit)
    }
}
