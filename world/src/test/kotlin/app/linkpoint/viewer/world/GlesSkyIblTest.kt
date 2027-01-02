package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesBrdfLutGenerator
import app.linkpoint.viewer.world.gles.GlesCubemapPacker
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblGlOps
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSkyIblWorker
import app.linkpoint.viewer.world.gles.GlesStaticIblCache
import app.linkpoint.viewer.world.gles.PreparedStaticIblAssets
import app.linkpoint.viewer.world.gles.shouldAllowGlesDynamicSkyIblRebuild
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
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

    private data class TexUploadRecord(
        val target: Int,
        val level: Int,
        val internalFormat: Int,
        val width: Int,
        val height: Int,
        val format: Int,
        val type: Int,
        val remainingBytes: Int,
        val isDirect: Boolean,
        val isReadOnly: Boolean,
        val byteOrder: ByteOrder,
    )

    private class FakeGlesIblGlOps(
        private val rejectRg16f: Boolean = false,
        private val rejectR11G11B10F: Boolean = false,
    ) : GlesSkyIblGlOps {
        private var nextTexId = 1
        private var pendingError = GLES20.GL_NO_ERROR

        val deletedTextureIds = mutableListOf<Int>()
        val texImage2DUploads = mutableListOf<TexUploadRecord>()
        var lastUniform4f: FloatArray? = null
            private set

        override fun genTexture(): Int = nextTexId++

        override fun deleteTextures(count: Int, ids: IntArray) {
            for (i in 0 until count) {
                deletedTextureIds += ids[i]
            }
        }

        override fun activeTexture(texture: Int) {}

        override fun bindTexture(target: Int, texture: Int) {}

        override fun texParameteri(target: Int, pname: Int, param: Int) {}

        override fun pixelStorei(pname: Int, param: Int) {}

        override fun texImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer?,
        ) {
            val buf = requireNotNull(pixels) { "Expected non-null ByteBuffer for texImage2D" }
            texImage2DUploads += TexUploadRecord(
                target = target,
                level = level,
                internalFormat = internalFormat,
                width = width,
                height = height,
                format = format,
                type = type,
                remainingBytes = buf.remaining(),
                isDirect = buf.isDirect,
                isReadOnly = buf.isReadOnly,
                byteOrder = buf.order(),
            )
            if (rejectRg16f && internalFormat == GLES30.GL_RG16F) {
                pendingError = GLES20.GL_INVALID_ENUM
            } else if (rejectR11G11B10F && internalFormat == GLES30.GL_R11F_G11F_B10F) {
                pendingError = GLES20.GL_INVALID_ENUM
            }
        }

        override fun getError(): Int {
            val err = pendingError
            pendingError = GLES20.GL_NO_ERROR
            return err
        }

        override fun uniform1i(location: Int, value: Int) {}

        override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) {}

        override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
            lastUniform4f = floatArrayOf(x, y, z, w)
        }
    }

    private fun testStaticAssets(): PreparedStaticIblAssets = PreparedStaticIblAssets(
        rg16fBrdfBufferProvider = GlesBrdfLutGenerator::cachedRg16fBuffer,
        rgba8BrdfBufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
        neutralCubemap = GlesCubemapPacker.packR11G11B10F(
            DynamicCubemap.generate(
                Env.DEFAULT_SKY,
                Env.skyState(Env.DEFAULT_SKY),
                size = GlesSkyIblManager.NEUTRAL_CUBEMAP_SIZE,
            ),
        ),
    )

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

    @Test
    fun es3NonPbrLitBranchEvaluatesShIrradianceWithHemisphereFallbackForAllProfiles() {
        for (profile in listOf(GlesShaderProfile.STANDARD, GlesShaderProfile.CONSTRAINED)) {
            val litShaders = listOf(
                "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = profile).fragmentSource,
                "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = profile)!!.fragmentSource,
                "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = profile).fragmentSource,
            )

            for ((name, fs) in litShaders) {
                assertTrue(
                    "$name ($profile) must contain non-PBR else branch marker",
                    fs.contains("gFogInscatterAlpha = 1.0;"),
                )
                val nonPbrBranch = fs.substringAfter("gFogInscatterAlpha = 1.0;")
                assertTrue(
                    "$name ($profile) non-PBR branch must gate SH irradiance on uIblParams.x > 0.5",
                    nonPbrBranch.contains("(uIblParams.x > 0.5)"),
                )
                assertTrue(
                    "$name ($profile) non-PBR branch must evaluate evalShIrradiance(n) scaled by uIblParams.z * uIblAmbiance",
                    nonPbrBranch.contains("evalShIrradiance(n) * (uIblParams.z * uIblAmbiance)"),
                )
                assertTrue(
                    "$name ($profile) non-PBR branch must preserve hemisphere ambient fallback",
                    nonPbrBranch.contains("uAmbientColor * mix(0.74, 1.14, hemi)"),
                )
                assertTrue(
                    "$name ($profile) non-PBR branch must combine legacyAmb with direct sun lighting",
                    nonPbrBranch.contains("vec3 accum = legacyAmb + uLightColor * (ndl * shadow);"),
                )
                assertFalse(
                    "$name ($profile) non-PBR branch must not add uIblEnvMap texture fetches",
                    nonPbrBranch.contains("uIblEnvMap"),
                )
                assertFalse(
                    "$name ($profile) non-PBR branch must not add uBrdfLut texture fetches",
                    nonPbrBranch.contains("uBrdfLut"),
                )
            }
        }

        // Verify ES 2.0 lit shaders remain unchanged without SH irradiance or IBL uniforms.
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertTrue(
                "${id.name} ES2 must keep flat hemisphere ambient",
                es2Fs.contains("vec3 accum = uAmbientColor * mix(0.74, 1.14, hemi) + uLightColor * ndl;"),
            )
            assertFalse("${id.name} ES2 must not call evalShIrradiance", es2Fs.contains("evalShIrradiance"))
            assertFalse("${id.name} ES2 must not reference uIblParams", es2Fs.contains("uIblParams"))
        }
    }

    @Test
    fun brdfLutCachedBuffersReturnReadOnlyDuplicateViewsWithZeroRepacking() {
        val expectedRg16f = GlesBrdfLutGenerator.packRg16fBuffer(GlesBrdfLutGenerator.cachedFloatData)
        val firstRg16f = GlesBrdfLutGenerator.cachedRg16fBuffer()
        val buildCountAfterFirstRg16f = GlesBrdfLutGenerator.rg16fCacheBuildCount
        assertEquals(1, buildCountAfterFirstRg16f)
        assertTrue("Cached RG16F view must be a direct ByteBuffer", firstRg16f.isDirect)
        assertTrue("Cached RG16F view must be read-only", firstRg16f.isReadOnly)
        assertEquals(ByteOrder.nativeOrder(), firstRg16f.order())
        assertEquals(128 * 128 * 4, firstRg16f.remaining())

        // Advancing position on one view must not affect subsequent duplicate views.
        val _ = firstRg16f.getShort()
        val secondRg16f = GlesBrdfLutGenerator.cachedRg16fBuffer()
        assertEquals("Repeated cachedRg16fBuffer() must not repack", 1, GlesBrdfLutGenerator.rg16fCacheBuildCount)
        assertEquals(0, secondRg16f.position())
        assertEquals(128 * 128 * 4, secondRg16f.remaining())
        for (i in 0 until 128 * 128 * 4) {
            assertEquals(expectedRg16f.get(i), secondRg16f.get(i))
        }

        val expectedRgba8 = GlesBrdfLutGenerator.packRgba8Buffer(GlesBrdfLutGenerator.cachedFloatData)
        val firstRgba8 = GlesBrdfLutGenerator.cachedRgba8Buffer()
        assertEquals(1, GlesBrdfLutGenerator.rgba8CacheBuildCount)
        assertTrue("Cached RGBA8 view must be a direct ByteBuffer", firstRgba8.isDirect)
        assertTrue("Cached RGBA8 view must be read-only", firstRgba8.isReadOnly)
        assertEquals(ByteOrder.nativeOrder(), firstRgba8.order())
        assertEquals(128 * 128 * 4, firstRgba8.remaining())

        val _ = firstRgba8.getInt()
        val secondRgba8 = GlesBrdfLutGenerator.cachedRgba8Buffer()
        assertEquals("Repeated cachedRgba8Buffer() must not repack", 1, GlesBrdfLutGenerator.rgba8CacheBuildCount)
        assertEquals(0, secondRgba8.position())
        assertEquals(128 * 128 * 4, secondRgba8.remaining())
        for (i in 0 until 128 * 128 * 4) {
            assertEquals(expectedRgba8.get(i), secondRgba8.get(i))
        }
    }

    @Test
    fun coldInitIsNonBlockingAndUploadsStaticIblViaPollAndUploadEvenWhenDynamicDisabled() {
        val staticExec = ManualExecutorService()
        val dynamicExec = ManualExecutorService()
        var prepareCalls = 0
        val staticCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                testStaticAssets()
            },
        )
        val fakeGl = FakeGlesIblGlOps()
        val manager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = staticCache,
            glOps = fakeGl,
        )
        val program = GlesProgram(GlesShaderProgramId.PRIM_LIT, 1, "glsl_300_es", GlesShaderCatalog.MAX_GPU_BONES_ES3)
        val envSample = EnvSample(
            sky = Env.DEFAULT_SKY,
            water = Env.DEFAULT_WATER,
            state = Env.skyState(Env.DEFAULT_SKY),
            estimated = false,
        )
        manager.syncEnvironment(envSample, floatArrayOf(0.25f, 0.25f, 0.25f), dynamicEnabled = false)

        // Cold initGlResources() must return immediately without running static synthesis synchronously.
        manager.initGlResources()
        assertEquals("initGlResources() must not synthesize static IBL on caller thread", 0, prepareCalls)
        assertFalse("Static IBL should not be ready before worker finishes", manager.isReady)
        assertEquals("Only 1x1 placeholder textures should be uploaded while static IBL is pending", 7, fakeGl.texImage2DUploads.size)
        assertTrue(fakeGl.texImage2DUploads.all { it.width == 1 && it.height == 1 && it.internalFormat == GLES30.GL_RGBA8 })

        // While pending, bindForProgram must keep uIblParams cleanly disabled at (0, 0, 0, 1).
        manager.bindForProgram(program, GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, 0.8f)
        val disabledParams = fakeGl.lastUniform4f
        assertNotNull(disabledParams)
        assertEquals(0f, disabledParams!![0], 0f)
        assertEquals(0f, disabledParams[1], 0f)
        assertEquals(0f, disabledParams[2], 0f)
        assertEquals(1f, disabledParams[3], 0f)

        // Polling before background completion is a non-blocking no-op.
        assertFalse(manager.pollAndUpload())
        assertFalse(manager.isReady)

        // Complete background static IBL preparation and verify pollAndUpload uploads even with dynamicSkyIbl = false.
        assertEquals(1, staticExec.runAll())
        assertEquals(1, prepareCalls)
        assertTrue("pollAndUpload() must upload static BRDF LUT and neutral cubemap when ready", manager.pollAndUpload())
        assertTrue("Manager must be ready after static IBL upload", manager.isReady)

        // 7 placeholder uploads + 1 BRDF LUT (GL_RG16F) + 6 faces * 6 mips (32..1) = 44 uploads.
        assertEquals(7 + 1 + 6 * 6, fakeGl.texImage2DUploads.size)
        val brdfUpload = fakeGl.texImage2DUploads.first { it.width == 128 && it.height == 128 }
        assertEquals(GLES20.GL_TEXTURE_2D, brdfUpload.target)
        assertEquals(GLES30.GL_RG16F, brdfUpload.internalFormat)
        assertEquals(128, brdfUpload.width)
        assertEquals(128, brdfUpload.height)
        assertEquals(128 * 128 * 4, brdfUpload.remainingBytes)
        assertTrue(brdfUpload.isDirect)
        assertTrue(brdfUpload.isReadOnly)

        // Once uploaded, bindForProgram enables IBL with neutral cubemap maxMip = 5 and requested ambiance.
        manager.bindForProgram(program, GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, 0.75f)
        val enabledParams = fakeGl.lastUniform4f!!
        assertEquals(1f, enabledParams[0], 0f)
        assertEquals(5f, enabledParams[1], 0f)
        assertEquals(0.75f, enabledParams[3], 1e-6f)

        // Subsequent pollAndUpload() does not re-upload static textures.
        assertFalse(manager.pollAndUpload())
        assertEquals(7 + 1 + 6 * 6, fakeGl.texImage2DUploads.size)
        manager.destroy()
    }

    @Test
    fun contextLossRecoveryUploadsCachedBuffersImmediatelyWithZeroRepacking() {
        val staticExec = ManualExecutorService()
        val dynamicExec = ManualExecutorService()
        var prepareCalls = 0
        val sharedCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                testStaticAssets()
            },
        )

        val firstGl = FakeGlesIblGlOps()
        val firstManager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = sharedCache,
            glOps = firstGl,
        )
        firstManager.initGlResources()
        assertEquals(1, staticExec.runAll())
        assertTrue(firstManager.pollAndUpload())
        assertTrue(firstManager.isReady)

        val rg16fBuildsBeforeContextLoss = GlesBrdfLutGenerator.rg16fCacheBuildCount
        assertEquals(1, rg16fBuildsBeforeContextLoss)

        // Simulate EGL_CONTEXT_LOST: must drop handles without calling glDeleteTextures.
        firstManager.handleContextLost()
        assertFalse(firstManager.isReady)
        assertTrue("handleContextLost() must not call glDeleteTextures", firstGl.deletedTextureIds.isEmpty())

        // Recreated manager sharing the process cache uploads immediately in initGlResources() with zero repacking.
        val recoveredGl = FakeGlesIblGlOps()
        val recoveredManager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = sharedCache,
            glOps = recoveredGl,
        )
        recoveredManager.initGlResources()
        assertEquals("Warm context recovery must not submit background static IBL work", 0, staticExec.runAll())
        assertEquals("Warm context recovery must not resynthesize static IBL", 1, prepareCalls)
        assertEquals(
            "Warm context recovery must not repack BRDF LUT buffer",
            rg16fBuildsBeforeContextLoss,
            GlesBrdfLutGenerator.rg16fCacheBuildCount,
        )
        assertTrue("Warm context recovery must upload cached static IBL immediately", recoveredManager.isReady)
        assertEquals(1 + 6 * 6, recoveredGl.texImage2DUploads.size)
        recoveredManager.destroy()
    }

    @Test
    fun handleContextLostAndDestroyPreventLateUploadsAndCleanUpTextures() {
        val staticExec = ManualExecutorService()
        val dynamicExec = ManualExecutorService()
        val sharedCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = ::testStaticAssets,
        )

        // Case 1: handleContextLost() before background prep completes -> late pollAndUpload() must not upload.
        val lostGl = FakeGlesIblGlOps()
        val lostManager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = sharedCache,
            glOps = lostGl,
        )
        lostManager.initGlResources()
        val uploadsAfterPlaceholderInit = lostGl.texImage2DUploads.size
        lostManager.handleContextLost()
        assertEquals(1, staticExec.runAll())
        assertFalse("Invalidated manager must not upload after handleContextLost()", lostManager.pollAndUpload())
        assertEquals(uploadsAfterPlaceholderInit, lostGl.texImage2DUploads.size)

        // Case 2: destroy() deletes live static textures and ignores subsequent init/poll calls.
        val liveGl = FakeGlesIblGlOps()
        val liveManager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = sharedCache,
            glOps = liveGl,
        )
        liveManager.initGlResources()
        assertTrue(liveManager.isReady)
        val uploadsBeforeDestroy = liveGl.texImage2DUploads.size
        liveManager.destroy()
        assertFalse(liveManager.isReady)
        assertEquals("destroy() must delete both BRDF LUT and neutral cubemap textures", 2, liveGl.deletedTextureIds.size)
        liveManager.initGlResources()
        assertFalse(liveManager.pollAndUpload())
        assertEquals(uploadsBeforeDestroy, liveGl.texImage2DUploads.size)
    }

    @Test
    fun rgba8FallbackUsesLazilyCachedBrdfAndCubemapWhenHalfFloatRejected() {
        val staticExec = ManualExecutorService()
        val dynamicExec = ManualExecutorService()
        val sharedCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = ::testStaticAssets,
        )
        val fallbackGl = FakeGlesIblGlOps(rejectRg16f = true, rejectR11G11B10F = true)
        val manager = GlesSkyIblManager(
            workerExecutor = dynamicExec,
            cubemapSize = 8,
            staticIblCache = sharedCache,
            glOps = fallbackGl,
        )
        manager.initGlResources()
        assertEquals(1, staticExec.runAll())
        assertTrue(manager.pollAndUpload())
        assertTrue(manager.isReady)
        assertTrue(manager.isUsingRgba8BrdfFallback)
        assertTrue(manager.isUsingRgba8CubemapFallback)
        assertEquals(1, GlesBrdfLutGenerator.rgba8CacheBuildCount)
        assertTrue(
            "Fallback BRDF upload must use GL_RGBA8 with direct read-only buffer",
            fallbackGl.texImage2DUploads.any {
                it.target == GLES20.GL_TEXTURE_2D &&
                    it.internalFormat == GLES30.GL_RGBA8 &&
                    it.width == 128 &&
                    it.height == 128 &&
                    it.isDirect &&
                    it.isReadOnly
            },
        )
        assertTrue(
            "Fallback cubemap upload must use GL_RGBA8",
            fallbackGl.texImage2DUploads.any {
                it.target == GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X &&
                    it.internalFormat == GLES30.GL_RGBA8 &&
                    it.width == GlesSkyIblManager.NEUTRAL_CUBEMAP_SIZE
            },
        )
        manager.destroy()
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
                "uIblSh" to 204,
            ),
        )
        val executor = ManualExecutorService()
        val gl = FakeGlesSkyIblGlOps()
        val manager = GlesSkyIblManager(workerExecutor = executor, glOps = gl)
        try {
            // Uninitialized manager has zero texture handles (same state as after handleContextLost).
            manager.bindForProgram(
                program = program,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                ambiance = 0.75f,
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), gl.uniform4fCalls[locParams]?.toList())
            assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, gl.uniform1iCalls[locEnv])
            assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, gl.uniform1iCalls[locLut])
            assertEquals(
                GLES20.GL_TEXTURE_CUBE_MAP to 0,
                gl.boundTexturesByUnit[GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT],
            )
            assertEquals(
                GLES20.GL_TEXTURE_2D to 0,
                gl.boundTexturesByUnit[GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT],
            )
            assertEquals(0, gl.activeUnit)

            // Context loss clears handles and must continue assigning reserved IBL units off unit 0.
            manager.handleContextLost()
            gl.uniform4fCalls.clear()
            gl.uniform1iCalls.clear()
            gl.boundTexturesByUnit.clear()
            manager.bindForProgram(
                program = program,
                envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
                brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
                ambiance = 1f,
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), gl.uniform4fCalls[locParams]?.toList())
            assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, gl.uniform1iCalls[locEnv])
            assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, gl.uniform1iCalls[locLut])
            assertEquals(
                GLES20.GL_TEXTURE_CUBE_MAP to 0,
                gl.boundTexturesByUnit[GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT],
            )
            assertEquals(
                GLES20.GL_TEXTURE_2D to 0,
                gl.boundTexturesByUnit[GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT],
            )
            assertEquals(0, gl.activeUnit)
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
                "uIblSh" to 304,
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
        val glUninit = FakeGlesSkyIblGlOps()
        val uninitialized = GlesSkyIblManager(workerExecutor = executor, glOps = glUninit)
        try {
            val activatedUnits = mutableListOf<Int>()
            GlesSkyIblManager.bindTerrainIbl(
                skyIbl = uninitialized,
                program = program,
                ambiance = 0.5f,
                activateTextureUnit = { unit ->
                    glUninit.activeTexture(GLES20.GL_TEXTURE0 + unit)
                    activatedUnits += unit
                },
            )
            assertEquals(listOf(0f, 0f, 0f, 1f), glUninit.uniform4fCalls[locParams]?.toList())
            assertEquals(GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT, glUninit.uniform1iCalls[locEnv])
            assertEquals(GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT, glUninit.uniform1iCalls[locLut])
            assertEquals(
                GLES20.GL_TEXTURE_CUBE_MAP to 0,
                glUninit.boundTexturesByUnit[GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT],
            )
            assertEquals(
                GLES20.GL_TEXTURE_2D to 0,
                glUninit.boundTexturesByUnit[GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT],
            )
            assertEquals(
                listOf(
                    GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT,
                    GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT,
                    0,
                ),
                activatedUnits,
            )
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

    private class FakeGlesSkyIblGlOps(
        private val rejectHalfFloatFormats: Boolean = false,
    ) : GlesSkyIblGlOps {
        private var nextTexId = 1
        private var pendingError = GLES20.GL_NO_ERROR

        val liveTextures = linkedSetOf<Int>()
        val deletedTextures = mutableListOf<Int>()
        val texUploads = mutableListOf<TexUpload>()
        val uniform1iCalls = linkedMapOf<Int, Int>()
        val uniform4fCalls = linkedMapOf<Int, FloatArray>()
        val boundTexturesByUnit = linkedMapOf<Int, Pair<Int, Int>>()
        var activeUnit: Int = 0

        data class TexUpload(
            val target: Int,
            val level: Int,
            val internalFormat: Int,
            val width: Int,
            val height: Int,
        )

        override fun genTexture(): Int {
            val id = nextTexId++
            val _ = liveTextures.add(id)
            return id
        }

        override fun deleteTextures(count: Int, ids: IntArray) {
            for (i in 0 until count) {
                val id = ids[i]
                val _ = liveTextures.remove(id)
                val _ = deletedTextures.add(id)
            }
        }

        override fun activeTexture(texture: Int) {
            activeUnit = texture - GLES20.GL_TEXTURE0
        }

        override fun bindTexture(target: Int, texture: Int) {
            boundTexturesByUnit[activeUnit] = target to texture
        }

        override fun texParameteri(target: Int, pname: Int, param: Int) = Unit

        override fun pixelStorei(pname: Int, param: Int) = Unit

        override fun texImage2D(
            target: Int,
            level: Int,
            internalFormat: Int,
            width: Int,
            height: Int,
            border: Int,
            format: Int,
            type: Int,
            pixels: ByteBuffer?,
        ) {
            if (rejectHalfFloatFormats &&
                (internalFormat == GLES30.GL_RG16F || internalFormat == GLES30.GL_R11F_G11F_B10F)
            ) {
                pendingError = GLES20.GL_INVALID_ENUM
                return
            }
            val _ = texUploads.add(TexUpload(target, level, internalFormat, width, height))
        }

        override fun getError(): Int {
            val err = pendingError
            pendingError = GLES20.GL_NO_ERROR
            return err
        }

        override fun uniform1i(location: Int, value: Int) {
            uniform1iCalls[location] = value
        }

        override fun uniform4f(location: Int, x: Float, y: Float, z: Float, w: Float) {
            uniform4fCalls[location] = floatArrayOf(x, y, z, w)
        }

        override fun uniform3fv(location: Int, count: Int, value: FloatArray, offset: Int) = Unit
    }

    private fun defaultEnvSample(): EnvSample = EnvSample(
        sky = Env.DEFAULT_SKY,
        water = Env.DEFAULT_WATER,
        state = Env.skyState(Env.DEFAULT_SKY),
        estimated = false,
    )

    private fun testBootstrap(brdfSize: Int = 128, neutralSize: Int = 32): GlesSkyIblWorker.ReadyBootstrap {
        val brdfData = FloatArray(brdfSize * brdfSize * 2) { idx -> if (idx % 2 == 0) 0.8f else 0.1f }
        val brdfRg16f = GlesBrdfLutGenerator.packRg16fBuffer(brdfData)
        val sky = Env.DEFAULT_SKY
        val state = Env.skyState(sky)
        val neutralPacked = GlesCubemapPacker.packR11G11B10F(
            DynamicCubemap.generate(sky, state, size = neutralSize),
        )
        return GlesSkyIblWorker.ReadyBootstrap(
            generation = 0L,
            brdfFloatData = brdfData,
            brdfRg16fBuffer = brdfRg16f,
            brdfSize = brdfSize,
            neutralPacked = neutralPacked,
        )
    }

    @Test
    fun startupCreatesOnlyPlaceholderTexturesSpawnsNoWorkerAndBindsDisjointUnitsWhileInactive() {
        val gl = FakeGlesSkyIblGlOps()
        var executorCreatedCount = 0
        var bootstrapRuns = 0
        var dynamicRuns = 0
        val manualExecutor = ManualExecutorService()

        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = gl,
            dynamicGenerator = { sky, state ->
                dynamicRuns++
                DynamicCubemap.generate(sky, state, size = 32)
            },
            bootstrapGenerator = {
                bootstrapRuns++
                testBootstrap()
            },
            executorFactory = {
                executorCreatedCount++
                manualExecutor
            },
        )

        manager.initGlResources()

        assertEquals("Construction + initGlResources must spawn zero worker threads", 0, executorCreatedCount)
        assertFalse(manager.hasActiveWorkerExecutor)
        assertEquals("initGlResources must not run BRDF/neutral bootstrap synchronously", 0, bootstrapRuns)
        assertEquals("initGlResources must not run dynamic cubemap generation synchronously", 0, dynamicRuns)
        assertFalse("isReady must stay false until async bootstrap uploads", manager.isReady)
        assertEquals(
            GlesSkyIblManager.PLACEHOLDER_2D_BYTES + GlesSkyIblManager.PLACEHOLDER_CUBEMAP_BYTES,
            manager.estimatedGpuBytes,
        )
        // Verify only 1x1 GL_RGBA8 placeholder uploads occurred (1 for 2D BRDF + 6 faces for cubemap).
        assertEquals(7, gl.texUploads.size)
        assertTrue(gl.texUploads.all { it.width == 1 && it.height == 1 && it.internalFormat == GLES30.GL_RGBA8 })

        // Even while uIblParams.x == 0.0, lit and terrain binds must assign uIblEnvMap and uBrdfLut to disjoint units.
        manager.bindForLocations(
            paramsLoc = 1,
            shLoc = 2,
            envLoc = 3,
            lutLoc = 4,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 1f,
        )
        assertEquals(0f, gl.uniform4fCalls[1]!![0], 1e-6f)
        assertEquals(GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, gl.uniform1iCalls[3])
        assertEquals(GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, gl.uniform1iCalls[4])
        assertTrue((gl.boundTexturesByUnit[GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT]?.second ?: 0) != 0)
        assertTrue((gl.boundTexturesByUnit[GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT]?.second ?: 0) != 0)
        assertEquals(0, gl.activeUnit)

        manager.bindForLocations(
            paramsLoc = 11,
            shLoc = 12,
            envLoc = 13,
            lutLoc = 14,
            envMapUnit = GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 1f,
        )
        assertEquals(0f, gl.uniform4fCalls[11]!![0], 1e-6f)
        assertEquals(GlesSkyIblManager.TERRAIN_IBL_ENV_TEXTURE_UNIT, gl.uniform1iCalls[13])
        assertEquals(GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT, gl.uniform1iCalls[14])
        assertEquals(0, gl.activeUnit)

        // Calling syncEnvironment with dynamicEnabled = false keeps zero worker threads spawned.
        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false)
        assertEquals(0, executorCreatedCount)
        assertEquals(0, bootstrapRuns)
        assertEquals(0, dynamicRuns)
        manager.destroy()
        assertEquals(0L, manager.estimatedGpuBytes)
    }

    @Test
    fun asyncBootstrapAndTierSizedDynamicCubemapUploadAndReportExactGpuBytes() {
        val gl = FakeGlesSkyIblGlOps()
        var executorCreatedCount = 0
        val manualExecutor = ManualExecutorService()
        val constrainedSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize
        val standardSize = RenderTierPolicy.forTier(DeviceTier.STANDARD).skyCubemapSize
        assertEquals(32, constrainedSize)
        assertEquals(64, standardSize)

        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = constrainedSize,
            glOps = gl,
            bootstrapGenerator = { testBootstrap(brdfSize = 128, neutralSize = 32) },
            executorFactory = {
                executorCreatedCount++
                manualExecutor
            },
        )
        manager.initGlResources()

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals("Worker thread must spawn lazily on first active sync", 1, executorCreatedCount)
        assertTrue(manager.hasActiveWorkerExecutor)
        assertFalse("Before worker runs, IBL must not be ready", manager.isReady)

        // Run queued bootstrap + 32x32 dynamic cubemap worker tasks.
        assertEquals(2, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertTrue(manager.isReady)
        assertTrue(manager.isBrdfLutReady)
        assertTrue(manager.isNeutralCubemapReady)
        assertTrue(manager.isDynamicCubemapReady)
        assertTrue(manager.hasRetainedWorkerScratch)
        assertEquals(32, manager.activeCubemapSize)

        // 128x128 BRDF (65,536) + 32x32x6 neutral (32,760) + 32x32x6 dynamic (32,760) = 131,056 bytes.
        assertEquals(65_536L + 32_760L + 32_760L, manager.estimatedGpuBytes)

        // Binding now enables IBL (uIblParams.x == 1.0) with maxMip == 5.0 (6 mips for 32x32).
        manager.bindForLocations(
            paramsLoc = 1,
            shLoc = 2,
            envLoc = 3,
            lutLoc = 4,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 0.75f,
        )
        assertEquals(1f, gl.uniform4fCalls[1]!![0], 1e-6f)
        assertEquals(5f, gl.uniform4fCalls[1]!![1], 1e-6f)
        assertEquals(0.75f, gl.uniform4fCalls[1]!![3], 1e-6f)

        // Upgrading device tier to STANDARD switches target to 64x64 and rebuilds on next sync.
        manager.updateDeviceTier(DeviceTier.STANDARD)
        assertEquals(64, manager.activeCubemapSize)
        assertFalse("Tier change must release worker scratch", manager.hasRetainedWorkerScratch)
        assertTrue("Tier upgrade keeps existing dynamic cubemap bound until rebuild", manager.hasDynamicCubemapTexture)

        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals(1, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        // 128x128 BRDF (65,536) + 32x32x6 neutral (32,760) + 64x64x7 dynamic (131,064) = 229,360 bytes.
        assertEquals(229_360L, manager.estimatedGpuBytes)
        manager.destroy()
    }

    @Test
    fun powerAndGovernorGatingPausesRebuildsWhileKeepingLastCubemapBound() {
        assertTrue(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = false,
                batterySaverEnabled = false,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = true,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = true,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = false,
                isGpuOverloaded = false,
            ),
        )
        assertFalse(
            shouldAllowGlesDynamicSkyIblRebuild(
                dynamicSkyIbl = true,
                batterySaverEnabled = false,
                thermalThrottling = false,
                budgetAllowsDynamicIblRebuilds = true,
                isGpuOverloaded = true,
            ),
        )

        val gl = FakeGlesSkyIblGlOps()
        val manualExecutor = ManualExecutorService()
        var dynamicGenerateCount = 0
        val manager = GlesSkyIblManager(
            workerExecutor = manualExecutor,
            cubemapSize = 32,
            glOps = gl,
            dynamicGenerator = { sky, state ->
                dynamicGenerateCount++
                DynamicCubemap.generate(sky, state, size = 32)
            },
            bootstrapGenerator = { testBootstrap(brdfSize = 128, neutralSize = 32) },
        )
        manager.initGlResources()

        val sampleA = defaultEnvSample()
        val ambientA = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sampleA, ambientA, dynamicEnabled = true, allowRebuild = true)
        assertEquals(2, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertEquals(1, dynamicGenerateCount)
        val bytesBeforePause = manager.estimatedGpuBytes

        // Pause under battery saver / thermal throttling / CONSERVE / GPU overload with a changed ambient.
        val ambientB = floatArrayOf(0.8f, 0.6f, 0.4f)
        manager.syncEnvironment(sampleA, ambientB, dynamicEnabled = true, allowRebuild = false)
        assertEquals("Paused sync must not enqueue background work", 0, manualExecutor.runAll())
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        assertEquals(1, dynamicGenerateCount)
        assertTrue("Last uploaded dynamic cubemap must remain bound while paused", manager.isDynamicCubemapReady)
        assertEquals(bytesBeforePause, manager.estimatedGpuBytes)

        // Recovery resumes background rebuilds and GL cubemap uploads once thermal/power pressure clears.
        manager.syncEnvironment(sampleA, ambientB, dynamicEnabled = true, allowRebuild = true)
        assertEquals(1, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertEquals(2, dynamicGenerateCount)
        assertTrue(manager.isDynamicCubemapReady)
        manager.destroy()
    }

    @Test
    fun thermalPreThrottleUnderBalancedGovernorPausesRebuildsAndRecoversWhenNormal() {
        for (deviceTier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = deviceTier)
            val balanced = governor.recordFrameTimeNanos(
                frameDurationNanos = 10_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
            assertEquals(BudgetTier.BALANCED, balanced.tier)
            assertTrue(
                "BALANCED governor keeps allowDynamicIblRebuilds enabled under ELEVATED pressure",
                balanced.allowDynamicIblRebuilds,
            )

            for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
                val thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL
                assertFalse(
                    "shouldAllowGlesDynamicSkyIblRebuild must pause on $deviceTier under $thermalTier",
                    shouldAllowGlesDynamicSkyIblRebuild(
                        dynamicSkyIbl = true,
                        batterySaverEnabled = false,
                        thermalThrottling = thermalThrottling,
                        budgetAllowsDynamicIblRebuilds = balanced.allowDynamicIblRebuilds,
                        isGpuOverloaded = false,
                    ),
                )
            }

            assertTrue(
                "shouldAllowGlesDynamicSkyIblRebuild must recover on $deviceTier when thermal returns to NORMAL",
                shouldAllowGlesDynamicSkyIblRebuild(
                    dynamicSkyIbl = true,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    budgetAllowsDynamicIblRebuilds = balanced.allowDynamicIblRebuilds,
                    isGpuOverloaded = false,
                ),
            )
        }
    }

    @Test
    fun disableTrimAndTierDowngradeReleaseScratchBuffersDeleteDynamicCubemapAndUpdateGpuBytes() {
        // Use rejectHalfFloatFormats = true so rgba8ScratchBuf is allocated during cubemap uploads.
        val gl = FakeGlesSkyIblGlOps(rejectHalfFloatFormats = true)
        var createdExecutors = 0
        val executors = mutableListOf<ManualExecutorService>()
        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.STANDARD).skyCubemapSize,
            glOps = gl,
            bootstrapGenerator = { testBootstrap(brdfSize = 128, neutralSize = 32) },
            executorFactory = {
                createdExecutors++
                ManualExecutorService().also { executors += it }
            },
        )
        manager.initGlResources()

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals(1, createdExecutors)
        assertEquals(2, executors.last().runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertTrue(manager.isUsingRgba8CubemapFallback)
        assertTrue(manager.isUsingRgba8BrdfFallback)
        assertTrue(manager.hasRgba8ScratchBuf)
        assertTrue(manager.hasRetainedWorkerScratch)
        assertTrue(manager.hasDynamicCubemapTexture)
        assertEquals(229_360L, manager.estimatedGpuBytes)

        // 1. Non-aggressive trim releases scratch buffers while keeping dynamic cubemap bound.
        manager.trimMemory(aggressive = false)
        assertFalse("Normal trim must clear rgba8ScratchBuf", manager.hasRgba8ScratchBuf)
        assertFalse("Normal trim must release worker scratchHolder", manager.hasRetainedWorkerScratch)
        assertTrue("Normal trim keeps dynamic cubemap texture bound", manager.hasDynamicCubemapTexture)
        assertEquals(229_360L, manager.estimatedGpuBytes)

        // 2. Aggressive trim deletes dynamic cubemap texture, shuts down idle worker, clears DynamicCubemap tables, and drops dynamic bytes.
        assertTrue(DynamicCubemap.hasBaseLevel0Table)
        assertTrue(DynamicCubemap.hasBaseTangentBasis)
        manager.trimMemory(aggressive = true)
        assertFalse(manager.hasDynamicCubemapTexture)
        assertFalse(manager.isDynamicCubemapReady)
        assertFalse("Aggressive trim must shut down idle lazy worker", manager.hasActiveWorkerExecutor)
        assertTrue(executors.last().isShutdown)
        assertFalse("Aggressive trim must clear DynamicCubemap baseLevel0Table", DynamicCubemap.hasBaseLevel0Table)
        assertFalse("Aggressive trim must clear DynamicCubemap baseTangentBasis", DynamicCubemap.hasBaseTangentBasis)
        assertTrue("Aggressive trim must clear DynamicCubemap ggxTablesBySize", DynamicCubemap.cachedGgxTableSizes.isEmpty())
        assertEquals(65_536L + 32_760L, manager.estimatedGpuBytes)

        // Re-sync lazily spawns a fresh worker and rebuilds 64x64 dynamic cubemap.
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals(2, createdExecutors)
        assertEquals(1, executors.last().runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertTrue(manager.hasRgba8ScratchBuf)
        assertTrue(manager.hasRetainedWorkerScratch)
        assertTrue(DynamicCubemap.hasBaseLevel0Table)
        assertTrue(DynamicCubemap.hasBaseTangentBasis)
        assertEquals(229_360L, manager.estimatedGpuBytes)

        // 3. Tier downgrade (STANDARD -> CONSTRAINED) deletes dynamic cubemap, releases scratch, drops 64x64 tables, switches to 32x32.
        manager.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(32, manager.activeCubemapSize)
        assertFalse(manager.hasRgba8ScratchBuf)
        assertFalse(manager.hasRetainedWorkerScratch)
        assertFalse("Tier downgrade must delete 64x64 dynamic cubemap", manager.hasDynamicCubemapTexture)
        assertFalse("Tier downgrade must drop 64x64 baseLevel0Table", DynamicCubemap.hasBaseLevel0Table)
        assertFalse("Tier downgrade must drop 64x64 baseTangentBasis", DynamicCubemap.hasBaseTangentBasis)
        assertFalse("Tier downgrade must drop 64x64 GGX table", DynamicCubemap.cachedGgxTableSizes.contains(64))
        assertEquals(65_536L + 32_760L, manager.estimatedGpuBytes)

        // Rebuild at 32x32, then disable dynamicSkyIbl.
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals(1, executors.last().runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertEquals(65_536L + 32_760L + 32_760L, manager.estimatedGpuBytes)

        // 4. Disable tears down dynamic cubemap, clears scratch buffers, and shuts down idle lazy worker.
        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false)
        assertFalse(manager.hasDynamicCubemapTexture)
        assertFalse(manager.isDynamicCubemapReady)
        assertFalse(manager.hasRgba8ScratchBuf)
        assertFalse(manager.hasRetainedWorkerScratch)
        assertFalse("Disable must shut down idle lazy worker", manager.hasActiveWorkerExecutor)
        assertTrue(executors.last().isShutdown)
        assertEquals(65_536L + 32_760L, manager.estimatedGpuBytes)

        manager.destroy()
        assertEquals(0L, manager.estimatedGpuBytes)
    }

    @Test
    fun defaultAsyncBootstrapUploadsReal128x128BrdfLutAnd32x32NeutralCubemap() {
        val gl = FakeGlesSkyIblGlOps()
        val manualExecutor = ManualExecutorService()
        val manager = GlesSkyIblManager(
            workerExecutor = manualExecutor,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = gl,
        )
        manager.initGlResources()
        assertFalse(manager.isReady)
        assertEquals(28L, manager.estimatedGpuBytes)

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        // 2 jobs: default bootstrap (128x128 BRDF LUT + 32x32 neutral cubemap) + 32x32 dynamic cubemap.
        assertEquals(2, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertTrue(manager.isReady)
        assertTrue(manager.isBrdfLutReady)
        assertTrue(manager.isNeutralCubemapReady)
        assertTrue(manager.isDynamicCubemapReady)
        assertFalse(manager.isUsingRgba8BrdfFallback)
        assertFalse(manager.isUsingRgba8CubemapFallback)
        assertTrue(gl.texUploads.any { it.width == 128 && it.height == 128 && it.internalFormat == GLES30.GL_RG16F })
        assertTrue(gl.texUploads.any { it.width == 32 && it.height == 32 && it.internalFormat == GLES30.GL_R11F_G11F_B10F })
        assertEquals(65_536L + 32_760L + 32_760L, manager.estimatedGpuBytes)
        manager.destroy()
        assertEquals(0L, manager.estimatedGpuBytes)
    }

    @Test
    fun publicConstructorAttachesSharedProcessStaticIblCache() {
        val first = GlesSkyIblManager(
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.STANDARD).skyCubemapSize,
        )
        val second = GlesSkyIblManager()

        assertNotNull("Public constructor must attach a shared static IBL cache", first.staticIblCache)
        assertSame(GlesSkyIblManager.sharedStaticIblCache, first.staticIblCache)
        assertSame(first.staticIblCache, second.staticIblCache)
        assertFalse(first.hasActiveWorkerExecutor)
        assertFalse(second.hasActiveWorkerExecutor)

        first.handleContextLost()
        second.handleContextLost()
    }

    @Test
    fun coldStartupWithDynamicEnabledAndRebuildPausedUploadsNeutralIblWhenPolledWithDynamicUploadDisabled() {
        val staticExec = ManualExecutorService()
        val dynamicExec = ManualExecutorService()
        var executorCreatedCount = 0
        var prepareCalls = 0
        val staticCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                testStaticAssets()
            },
        )
        val gl = FakeGlesSkyIblGlOps()
        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = gl,
            executorFactory = {
                executorCreatedCount++
                dynamicExec
            },
            staticIblCache = staticCache,
        )

        manager.initGlResources()
        assertEquals(0, prepareCalls)
        assertEquals(0, executorCreatedCount)
        assertFalse(manager.isReady)

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = false)
        assertEquals("Paused dynamic rebuild must not spawn dynamic worker", 0, executorCreatedCount)

        // While static preparation is still pending, pollAndUpload(allowDynamicUpload = false) is a no-op
        // and bindForLocations keeps uIblParams.x disabled at 0.0.
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        manager.bindForLocations(
            paramsLoc = 1,
            shLoc = 2,
            envLoc = 3,
            lutLoc = 4,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 0.85f,
        )
        assertEquals(0f, gl.uniform4fCalls[1]!![0], 1e-6f)

        // Once the static cache finishes, polling with allowDynamicUpload = false uploads neutral sky IBL
        // and enables uIblParams.x == 1.0 without starting dynamic cubemap generation.
        assertEquals(1, staticExec.runAll())
        assertEquals(1, prepareCalls)
        assertTrue(
            "pollAndUpload(allowDynamicUpload = false) must upload cached static IBL",
            manager.pollAndUpload(allowDynamicUpload = false),
        )
        assertTrue(manager.isReady)
        assertTrue(manager.isBrdfLutReady)
        assertTrue(manager.isNeutralCubemapReady)
        assertFalse(manager.isDynamicCubemapReady)
        assertEquals(0, executorCreatedCount)

        manager.bindForLocations(
            paramsLoc = 1,
            shLoc = 2,
            envLoc = 3,
            lutLoc = 4,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 0.85f,
        )
        val enabledParams = gl.uniform4fCalls[1]!!
        assertEquals(1f, enabledParams[0], 1e-6f)
        assertEquals(5f, enabledParams[1], 1e-6f)
        assertEquals(0.85f, enabledParams[3], 1e-6f)

        // Subsequent polls do not re-upload static assets.
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        manager.destroy()
        assertEquals(0L, manager.estimatedGpuBytes)
    }

    @Test
    fun handleContextLostTerminatesOwnedExecutorWithoutDeletingGlTexturesAndIsIdempotent() {
        val gl = FakeGlesSkyIblGlOps(rejectHalfFloatFormats = true)
        var createdExecutors = 0
        val manualExecutor = ManualExecutorService()
        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = gl,
            bootstrapGenerator = { testBootstrap(brdfSize = 128, neutralSize = 32) },
            executorFactory = {
                createdExecutors++
                manualExecutor
            },
        )
        manager.initGlResources()

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = true, allowRebuild = true)
        assertEquals(1, createdExecutors)
        assertTrue("Owned worker executor should be active after sync", manager.hasActiveWorkerExecutor)
        assertFalse("Owned worker executor should still be running before handleContextLost()", manualExecutor.isShutdown)

        assertEquals(2, manualExecutor.runAll())
        assertTrue(manager.pollAndUpload(allowDynamicUpload = true))
        assertTrue(manager.isReady)
        assertTrue(manager.hasRgba8ScratchBuf)
        assertTrue(manager.hasRetainedWorkerScratch)
        assertTrue(manager.estimatedGpuBytes > 0L)

        // Context loss must terminate ownedExecutor and clear scratch/state without calling glDeleteTextures.
        manager.handleContextLost()
        assertTrue("handleContextLost() must terminate ownedExecutor", manualExecutor.isShutdown)
        assertFalse("handleContextLost() must clear active worker executor", manager.hasActiveWorkerExecutor)
        assertTrue("handleContextLost() must not call glDeleteTextures", gl.deletedTextures.isEmpty())
        assertFalse(manager.isReady)
        assertFalse(manager.hasRgba8ScratchBuf)
        assertFalse(manager.hasRetainedWorkerScratch)
        assertEquals(0L, manager.estimatedGpuBytes)

        // Repeated handleContextLost() calls remain idempotent and issue no GL deletes.
        manager.handleContextLost()
        assertTrue(manualExecutor.isShutdown)
        assertTrue(gl.deletedTextures.isEmpty())
    }

    @Test
    fun disabledStaticIblStartupKeeps28BytePlaceholdersAndSpawnsZeroThreadsEvenWhenCacheWarm() {
        val staticExec = ManualExecutorService()
        var prepareCalls = 0
        val coldCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                testStaticAssets()
            },
        )
        var dynamicExecCreated = 0
        val gl = FakeGlesSkyIblGlOps()
        val manager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = gl,
            executorFactory = {
                dynamicExecCreated++
                ManualExecutorService()
            },
            staticIblCache = coldCache,
            staticIblEnabled = false,
        )

        manager.initGlResources()
        assertEquals("Disabled static IBL must not submit cache tasks", 0, staticExec.runAll())
        assertEquals("Disabled static IBL must not run prepareAssets", 0, prepareCalls)
        assertEquals("Disabled static IBL must not spawn dynamic worker", 0, dynamicExecCreated)
        assertFalse(manager.isReady)
        assertFalse(manager.isStaticIblEnabled)
        assertEquals(28L, manager.estimatedGpuBytes)
        assertEquals(7, gl.texUploads.size)
        assertTrue(gl.texUploads.all { it.width == 1 && it.height == 1 && it.internalFormat == GLES30.GL_RGBA8 })

        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false, staticEnabled = false)
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        assertEquals(0, staticExec.runAll())
        assertEquals(0, prepareCalls)
        assertEquals(0, dynamicExecCreated)
        assertEquals(28L, manager.estimatedGpuBytes)

        manager.bindForLocations(
            paramsLoc = 1,
            shLoc = 2,
            envLoc = 3,
            lutLoc = 4,
            envMapUnit = GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            brdfLutUnit = GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            ambiance = 0.8f,
        )
        assertEquals(0f, gl.uniform4fCalls[1]!![0], 0f)
        manager.destroy()

        // Even when the shared cache is already warm, a disabled session must stay on 28 B placeholders.
        assertTrue(coldCache.ensureStarted())
        assertEquals(1, staticExec.runAll())
        assertTrue(coldCache.isReady)
        val warmGl = FakeGlesSkyIblGlOps()
        val warmDisabledManager = GlesSkyIblManager(
            workerExecutor = null,
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize,
            glOps = warmGl,
            staticIblCache = coldCache,
            staticIblEnabled = false,
        )
        warmDisabledManager.initGlResources()
        assertFalse(warmDisabledManager.isReady)
        assertEquals(28L, warmDisabledManager.estimatedGpuBytes)
        assertFalse(warmDisabledManager.pollAndUpload(allowDynamicUpload = false))
        assertEquals(28L, warmDisabledManager.estimatedGpuBytes)
        warmDisabledManager.destroy()
    }

    @Test
    fun lazyActivationOnReEnableAndConstrainedDowngradeRestores28BytePlaceholders() {
        val staticExec = ManualExecutorService()
        var prepareCalls = 0
        val staticCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                testStaticAssets()
            },
        )
        val gl = FakeGlesSkyIblGlOps()
        val manager = GlesSkyIblManager(
            workerExecutor = ManualExecutorService(),
            cubemapSize = RenderTierPolicy.forTier(DeviceTier.STANDARD).skyCubemapSize,
            glOps = gl,
            staticIblCache = staticCache,
            staticIblEnabled = false,
        )
        manager.initGlResources()
        assertEquals(28L, manager.estimatedGpuBytes)
        assertEquals(0, staticExec.runAll())

        // Re-enabling static IBL lazily starts cache preparation and uploads full static textures.
        val sample = defaultEnvSample()
        val ambient = floatArrayOf(0.25f, 0.25f, 0.25f)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false, staticEnabled = true)
        assertTrue(manager.isStaticIblEnabled)
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        assertEquals(1, staticExec.runAll())
        assertEquals(1, prepareCalls)
        assertTrue(manager.pollAndUpload(allowDynamicUpload = false))
        assertTrue(manager.isReady)
        assertEquals(65_536L + 32_760L, manager.estimatedGpuBytes)

        manager.bindForLocations(1, 2, 3, 4, GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, 0.9f)
        assertEquals(1f, gl.uniform4fCalls[1]!![0], 0f)

        // Downgrading to CONSTRAINED while dynamic mode is off deletes full static textures and binds 28 B placeholders.
        val deletedBefore = gl.deletedTextures.size
        manager.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertFalse(manager.isStaticIblEnabled)
        assertFalse(manager.isReady)
        assertFalse(manager.isBrdfLutReady)
        assertFalse(manager.isNeutralCubemapReady)
        assertEquals(28L, manager.estimatedGpuBytes)
        assertEquals(deletedBefore + 2, gl.deletedTextures.size)
        assertFalse(manager.pollAndUpload(allowDynamicUpload = false))
        manager.bindForLocations(1, 2, 3, 4, GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT, 0.9f)
        assertEquals(0f, gl.uniform4fCalls[1]!![0], 0f)

        // Upgrading back and re-enabling staticEnabled uploads immediately from the warm cache, then disabling resets to 28 B.
        manager.updateDeviceTier(DeviceTier.STANDARD)
        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false, staticEnabled = true)
        assertTrue(manager.pollAndUpload(allowDynamicUpload = false))
        assertTrue(manager.isReady)
        assertEquals(65_536L + 32_760L, manager.estimatedGpuBytes)

        manager.syncEnvironment(sample, ambient, dynamicEnabled = false, allowRebuild = false, staticEnabled = false)
        assertFalse(manager.isReady)
        assertEquals(28L, manager.estimatedGpuBytes)
        manager.destroy()
    }

    @Test
    fun staticIblCacheClearGuardsInFlightGenerationAndAggressiveTrimEvictsProcessStaticBuffers() {
        val staticExec = ManualExecutorService()
        var prepareCalls = 0
        lateinit var staticCache: GlesStaticIblCache
        var clearDuringFirstPrepare = true
        staticCache = GlesStaticIblCache(
            executor = staticExec,
            prepareAssets = {
                prepareCalls++
                val assets = testStaticAssets()
                if (clearDuringFirstPrepare) {
                    clearDuringFirstPrepare = false
                    // Simulate trimMemory(aggressive = true) racing with an in-flight background worker.
                    staticCache.clear()
                }
                assets
            },
        )

        assertTrue(staticCache.ensureStarted())
        assertEquals(1, staticExec.runAll())
        assertEquals(1, prepareCalls)
        assertFalse("Stale in-flight prepare must not repopulate cache after clear()", staticCache.isReady)
        assertNull(staticCache.getIfReady())

        // Subsequent ensureStarted() after clear() populates the new generation cleanly.
        assertTrue(staticCache.ensureStarted())
        assertEquals(1, staticExec.runAll())
        assertEquals(2, prepareCalls)
        assertTrue(staticCache.isReady)
        assertNotNull(staticCache.getIfReady())

        // Populate process-wide static buffers and verify trimMemory(aggressive = true) evicts all of them.
        val _ = GlesBrdfLutGenerator.cachedRg16fBuffer()
        val _ = GlesBrdfLutGenerator.cachedRgba8Buffer()
        val _ = GlesSkyIblManager.getOrCreateCachedNeutralPackedCubemap()
        assertTrue(GlesBrdfLutGenerator.hasCachedFloatData)
        assertTrue(GlesBrdfLutGenerator.hasCachedRg16fBuffer)
        assertTrue(GlesBrdfLutGenerator.hasCachedRgba8Buffer)
        assertTrue(GlesSkyIblManager.hasCachedNeutralPackedCubemap)

        val gl = FakeGlesSkyIblGlOps()
        val manager = GlesSkyIblManager(
            workerExecutor = ManualExecutorService(),
            cubemapSize = 8,
            glOps = gl,
            staticIblCache = staticCache,
        )
        manager.initGlResources()
        assertTrue(manager.isReady)

        manager.trimMemory(aggressive = true)
        assertFalse("Aggressive trim must clear staticIblCache", staticCache.isReady)
        assertFalse("Aggressive trim must evict BRDF float LUT", GlesBrdfLutGenerator.hasCachedFloatData)
        assertFalse("Aggressive trim must evict BRDF RG16F buffer", GlesBrdfLutGenerator.hasCachedRg16fBuffer)
        assertFalse("Aggressive trim must evict BRDF RGBA8 buffer", GlesBrdfLutGenerator.hasCachedRgba8Buffer)
        assertFalse("Aggressive trim must evict neutral packed cubemap", GlesSkyIblManager.hasCachedNeutralPackedCubemap)

        // Subsequent calls recompute cleanly on demand.
        val rebuiltRg16f = GlesBrdfLutGenerator.cachedRg16fBuffer()
        assertEquals(128 * 128 * 4, rebuiltRg16f.remaining())
        assertTrue(GlesBrdfLutGenerator.hasCachedRg16fBuffer)
        assertEquals(GlesSkyIblManager.NEUTRAL_CUBEMAP_SIZE, GlesSkyIblManager.getOrCreateCachedNeutralPackedCubemap().size)
        assertTrue(GlesSkyIblManager.hasCachedNeutralPackedCubemap)
        manager.destroy()
    }
}

/**
 * Pure-JVM mirror of the GLSL ES 3.0 `evalShIrradiance(vec3 n)` L2 spherical harmonics polynomial,
 * used by unit tests to validate diffuse irradiance directionality and ambiance scaling.
 */
private object GlesShEvaluator {
    fun evalIrradiance(
        sh: FloatArray,
        nx: Float,
        ny: Float,
        nz: Float,
        intensity: Float = 1f,
        ambiance: Float = 1f,
        outRgb: FloatArray = FloatArray(3),
    ): FloatArray {
        require(sh.size >= DynamicSH.SH_COEFFS) { "Expected ${DynamicSH.SH_COEFFS} SH coeffs, got ${sh.size}" }
        val scale = maxOf(intensity, 0f) * maxOf(ambiance, 0f)
        val p1 = ny
        val p2 = nz
        val p3 = nx
        val p4 = nx * ny
        val p5 = ny * nz
        val p6 = 3f * nz * nz - 1f
        val p7 = nx * nz
        val p8 = nx * nx - ny * ny
        for (c in 0..2) {
            val v = sh[c] +
                sh[3 + c] * p1 +
                sh[6 + c] * p2 +
                sh[9 + c] * p3 +
                sh[12 + c] * p4 +
                sh[15 + c] * p5 +
                sh[18 + c] * p6 +
                sh[21 + c] * p7 +
                sh[24 + c] * p8
            outRgb[c] = maxOf(v, 0f) * scale
        }
        return outRgb
    }
}
