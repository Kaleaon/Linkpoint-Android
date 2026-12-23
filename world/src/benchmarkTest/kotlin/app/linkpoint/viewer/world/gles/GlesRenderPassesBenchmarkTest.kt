package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.SsaoQuality
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
