package app.linkpoint.viewer.world

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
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
import app.linkpoint.viewer.world.gles.GlesIblGlOps
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShEvaluator
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSkyIblWorker
import app.linkpoint.viewer.world.gles.GlesStaticIblCache
import app.linkpoint.viewer.world.gles.PreparedStaticIblAssets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    ) : GlesIblGlOps {
        private var nextTexId = 1
        private var pendingError = GLES20.GL_NO_ERROR

        val deletedTextureIds = mutableListOf<Int>()
        val texImage2DUploads = mutableListOf<TexUploadRecord>()
        var lastUniform4f: FloatArray? = null
            private set

        override fun genTexture(): Int = nextTexId++

        override fun deleteTextures(count: Int, textures: IntArray) {
            for (i in 0 until count) {
                deletedTextureIds += textures[i]
            }
        }

        override fun activeTexture(textureUnitEnum: Int) {}

        override fun bindTexture(target: Int, textureId: Int) {}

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
            pixels: ByteBuffer,
        ) {
            texImage2DUploads += TexUploadRecord(
                target = target,
                level = level,
                internalFormat = internalFormat,
                width = width,
                height = height,
                format = format,
                type = type,
                remainingBytes = pixels.remaining(),
                isDirect = pixels.isDirect,
                isReadOnly = pixels.isReadOnly,
                byteOrder = pixels.order(),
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

        override fun uniform1i(location: Int, x: Int) {}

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
        assertTrue("No GL textures should be uploaded while static IBL is pending", fakeGl.texImage2DUploads.isEmpty())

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

        // 1 BRDF LUT (GL_RG16F) + 6 faces * 6 mips (32..1) = 37 uploads.
        assertEquals(1 + 6 * 6, fakeGl.texImage2DUploads.size)
        val brdfUpload = fakeGl.texImage2DUploads.first()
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
        assertEquals(1 + 6 * 6, fakeGl.texImage2DUploads.size)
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
        lostManager.handleContextLost()
        assertEquals(1, staticExec.runAll())
        assertFalse("Invalidated manager must not upload after handleContextLost()", lostManager.pollAndUpload())
        assertTrue(lostGl.texImage2DUploads.isEmpty())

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
                    it.isDirect &&
                    it.isReadOnly
            },
        )
        assertTrue(
            "Fallback cubemap upload must use GL_RGBA8",
            fallbackGl.texImage2DUploads.any {
                it.target == GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X &&
                    it.internalFormat == GLES30.GL_RGBA8
            },
        )
        manager.destroy()
    }
}
