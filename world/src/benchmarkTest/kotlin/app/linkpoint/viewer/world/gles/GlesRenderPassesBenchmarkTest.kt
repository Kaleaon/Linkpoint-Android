package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Deterministic pure-JVM microbenchmarks for GLES render-pass CPU hot paths:
 * - [GlesLocalProbeCrossFade] probe cross-fade integration
 * - [GlesPlanarMirrorPass.prepareMatrices] oblique near-plane reflection matrix derivation
 * - [GlesBrdfLutGenerator] split-sum GGX BRDF LUT integration & RG16F half-float packing
 * - [GlesPostBloomPass.resolveUniforms] and [GlesPostBloomPass.resolveBloomPyramid] per-frame planning
 */
class GlesRenderPassesBenchmarkTest {
    @Test
    fun benchmarkGlesRenderPassHotPaths() {
        val crossFade = GlesLocalProbeCrossFade()
        val mirrorPass = GlesPlanarMirrorPass(
            isEs3 = true,
            gl = GlesOffscreenGlHooks(
                glBindFramebuffer = { _, _ -> },
                glViewport = { _, _, _, _ -> },
                glInvalidateFramebuffer = { _, _ -> },
                glGenFramebuffers = { _, _, _ -> },
                glDeleteFramebuffers = { _, _, _ -> },
                glGenTextures = { _, _, _ -> },
                glDeleteTextures = { _, _, _ -> },
                glGenRenderbuffers = { _, _, _ -> },
                glDeleteRenderbuffers = { _, _, _ -> },
                glFramebufferTexture2D = { _, _, _, _, _ -> },
                glCheckFramebufferStatus = { 0x8CD5 },
                glGetError = { 0 },
                glBindRenderbuffer = { _, _ -> },
                glRenderbufferStorage = { _, _, _, _ -> },
                glFramebufferRenderbuffer = { _, _, _, _ -> },
                glActiveTexture = { _ -> },
                glBindTexture = { _, _ -> },
                glTexParameteri = { _, _, _ -> },
                glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
                glGenerateMipmap = { _ -> },
            ),
        )

        val cameraPose = CameraPose(
            eye = Vec3(128f, 120f, 24f),
            center = Vec3(128f, 128f, 23f),
        )
        val mirror = ResolvedPlanarMirror(
            localId = 42L,
            planePoint = Vec3(128f, 130f, 23f),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(4f, 0.1f, 3f),
            clipDistance = 0.05f,
            ambiance = 1f,
            isDynamic = true,
            distSq = 100f,
        )

        val envSample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0)
        val auroraFrame = AuroraAtmosphere.evaluate(
            sample = envSample,
            cameraPose = cameraPose,
            aspectRatio = 16f / 9f,
            waterHeight = 20f,
            timeSeconds = 12.5f,
            glowEnabled = true,
        )
        val lookGrade = CinematicLook.resolve(
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.ACES,
                exposureEv = 0.35f,
                contrast = 1.15f,
                saturation = 1.1f,
                dofEnabled = true,
                vignetteEnabled = true,
                bloomAnamorphism = 1.5f,
                bloomLensFlare = true,
            ),
        )
        val refGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runProbeAndMirrorBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val weight = crossFade.update(hasReadyProbe = (i and 31) < 20, dtSeconds = 1f / 60f)
                val oblique = mirrorPass.prepareMatrices(
                    mainCameraPose = cameraPose,
                    fovYDegrees = 60.0,
                    aspect = 16.0 / 9.0,
                    mirror = mirror,
                    cameraNear = 0.25f,
                    cameraFar = 512f,
                )
                acc += weight.toBits().toLong() +
                    mirrorPass.mirrorViewProjMat[0].toBits().toLong() +
                    mirrorPass.mirrorViewProjMat[15].toBits().toLong() +
                    if (oblique) 1L else 0L
            }
            return acc
        }

        fun runBrdfLutBatch(): Long {
            val floatLut = GlesBrdfLutGenerator.generateFloatData(size = 32, sampleCount = 32)
            val packed = GlesBrdfLutGenerator.packRg16fBuffer(floatLut)
            return floatLut.size.toLong() + packed.remaining().toLong() + packed.getShort(0).toLong()
        }

        fun runPostBloomUniformsBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val pyramid = GlesPostBloomPass.resolveBloomPyramid(sceneWidth = 1920, sceneHeight = 1080)
                val plan = GlesPostBloomPass.resolveAllocationPlan(
                    isEs3 = true,
                    fboBroken = false,
                    sceneWidth = 1920,
                    sceneHeight = 1080,
                    wantOffscreenScene = true,
                    wantBloom = true,
                    wantDofDepth = true,
                    wantSsao = true,
                    wantSsr = true,
                )
                val uniforms = GlesPostBloomPass.resolveUniforms(
                    frame = auroraFrame,
                    grade = lookGrade,
                    isEs3 = true,
                    ssaoQuality = SsaoQuality.MEDIUM,
                    ssrEnabled = true,
                    adaptiveExposureEnabled = true,
                    adaptiveExposureEv = 0.2f,
                    referenceGrade = refGrade,
                    splitWipeEnabled = (i and 1) == 0,
                    splitWipeRatio = 0.5f,
                )
                acc += pyramid.size.toLong() +
                    (if (plan.allocateBloomFbos) 1L else 0L) +
                    uniforms.bloomThreshold.toBits().toLong() +
                    uniforms.toneMapperId.toLong()
            }
            return acc
        }

        // Warmup JIT
        repeat(8) {
            blackhole.consume(runProbeAndMirrorBatch(iterations = 200))
            blackhole.consume(runBrdfLutBatch())
            blackhole.consume(runPostBloomUniformsBatch(iterations = 100))
        }

        val samples = 30
        val probeMirrorSamplesNs = LongArray(samples)
        val brdfLutSamplesNs = LongArray(samples)
        val postBloomSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val pmAcc = runProbeAndMirrorBatch(iterations = 2_000)
            probeMirrorSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(pmAcc)

            val t1 = System.nanoTime()
            val brdfAcc = runBrdfLutBatch()
            brdfLutSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(brdfAcc)

            val t2 = System.nanoTime()
            val bloomAcc = runPostBloomUniformsBatch(iterations = 500)
            postBloomSamplesNs[s] = System.nanoTime() - t2
            blackhole.consume(bloomAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 3L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesRenderPassesBenchmarkTest",
            metric = "probe_crossfade_and_planar_mirror_2000_frames",
            samplesNanos = probeMirrorSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesRenderPassesBenchmarkTest",
            metric = "brdf_lut_32x32x32_generate_and_pack_rg16f",
            samplesNanos = brdfLutSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesRenderPassesBenchmarkTest",
            metric = "post_bloom_pyramid_and_uniforms_500_frames",
            samplesNanos = postBloomSamplesNs,
        )
    }

    @Test
    fun benchmarkGlesTextureCacheUploadBurst() {
        val dummyHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        class CountingGlesTextureGlOps : GlesTextureGlOps {
            var nextHandle: Int = 1
            var glGetErrorCalls: Int = 0
            var texImage2DCalls: Int = 0

            override fun glGenTexture(): Int = nextHandle++
            override fun glDeleteTexture(glId: Int) = Unit
            override fun glActiveTexture(texture: Int) = Unit
            override fun glBindTexture(target: Int, texture: Int) = Unit
            override fun glTexParameteri(target: Int, pname: Int, param: Int) = Unit
            override fun glPixelStorei(pname: Int, param: Int) = Unit
            override fun glTexImage2D(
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
                texImage2DCalls++
            }

            override fun glCompressedTexImage2D(
                target: Int,
                level: Int,
                internalFormat: Int,
                width: Int,
                height: Int,
                border: Int,
                imageSize: Int,
                data: ByteBuffer,
            ) = Unit

            override fun glGenerateMipmap(target: Int) = Unit
            override fun glGetError(): Int {
                glGetErrorCalls++
                return GLES20.GL_NO_ERROR
            }
        }

        val burstSize = 8
        val textureIds = Array(burstSize) { UUID(0x1000L, it.toLong() + 1L) }
        val payload = ByteArray(64 * 64 * 4) { idx -> (idx and 0xFF).toByte() }
        val textureData = TextureData(
            width = 64,
            height = 64,
            hasAlpha = true,
            levels = listOf(payload),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val fullTierBudget = AdaptiveFrameGovernor().currentSnapshot

            fun runUploadBurst(
                validateGlErrors: Boolean,
                glOps: CountingGlesTextureGlOps,
            ): Long {
                val pool = SharedRenderResourcePool()
                val cache = GlesTextureCache(
                    fetcher = fetcher,
                    isEs3 = true,
                    sharedPool = pool,
                    blockCompressor = null,
                    clockNs = { 0L },
                    glOps = glOps,
                    validateGlErrors = validateGlErrors,
                )
                cache.beginFrame(fullTierBudget)
                for (id in textureIds) {
                    val _ = pool.putTexture(id, textureData)
                }
                var acc = 0L
                for (id in textureIds) {
                    val uploaded = cache.get(id)
                    acc += uploaded?.glId?.toLong() ?: 0L
                }
                return acc
            }

            val checkedOps = CountingGlesTextureGlOps()
            val checkedAcc = runUploadBurst(validateGlErrors = true, glOps = checkedOps)
            assertTrue("Expected >= 16 glGetError() calls for 8-texture burst with validation enabled", checkedOps.glGetErrorCalls >= 16)
            assertEquals(burstSize, checkedOps.texImage2DCalls)

            val uncheckedOps = CountingGlesTextureGlOps()
            val uncheckedAcc = runUploadBurst(validateGlErrors = false, glOps = uncheckedOps)
            assertEquals("Expected 0 glGetError() calls for 8-texture burst with validation disabled", 0, uncheckedOps.glGetErrorCalls)
            assertEquals(burstSize, uncheckedOps.texImage2DCalls)
            assertEquals(checkedAcc, uncheckedAcc)

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            // Warmup JIT
            repeat(8) {
                blackhole.consume(runUploadBurst(validateGlErrors = true, glOps = CountingGlesTextureGlOps()))
                blackhole.consume(runUploadBurst(validateGlErrors = false, glOps = CountingGlesTextureGlOps()))
            }

            val samples = 30
            val checkedSamplesNs = LongArray(samples)
            val uncheckedSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val checkedRunOps = CountingGlesTextureGlOps()
                val t0 = System.nanoTime()
                val acc0 = runUploadBurst(validateGlErrors = true, glOps = checkedRunOps)
                checkedSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(acc0 + checkedRunOps.glGetErrorCalls.toLong())

                val uncheckedRunOps = CountingGlesTextureGlOps()
                val t1 = System.nanoTime()
                val acc1 = runUploadBurst(validateGlErrors = false, glOps = uncheckedRunOps)
                uncheckedSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(acc1 + uncheckedRunOps.glGetErrorCalls.toLong())
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "gles_texture_cache_upload_burst_8_validate_gl_errors_true",
                samplesNanos = checkedSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "gles_texture_cache_upload_burst_8_validate_gl_errors_false",
                samplesNanos = uncheckedSamplesNs,
            )
        } finally {
            scope.cancel()
        }
    }
}
