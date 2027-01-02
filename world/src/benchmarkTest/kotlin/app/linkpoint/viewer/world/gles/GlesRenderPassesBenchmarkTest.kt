package app.linkpoint.viewer.world.gles

import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.Lighting
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
 * - [syncGlesInteriorLighting] and [resolveGlesOffscreenPostProgram] EEP v2 exposure & offscreen post policy
 * - [GlesTextureCache] hardware sRGB media texture setup (`createMediaTexture` / `GL_SRGB8_ALPHA8`)
 * - [GlesEnvironmentPasses.resolveParticleSoftFadeMode] `BF_ONE` soft depth fade classification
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

        // Fixtures for EEP v2 exposure & offscreen post policy benchmark.
        val eepV2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_tonemapper" to 3,
                "hdr_tonemapper_amount" to 1.0,
                "hdr_min" to -3.0,
                "hdr_max" to 3.5,
                "hdr_offset" to 1.25,
            ),
        )
        val eepV2Grade = CinematicLook.resolveForSky(CinematicLookSettings.DEFAULT, eepV2Sky)
        var nextProgramHandle = 100
        val shaderLib = GlesShaderLibrary(
            preferEs3 = true,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 0,
            compilerDelegate = { id ->
                GlesProgram(id, nextProgramHandle++, "glsl_300_es", GlesShaderCatalog.MAX_GPU_BONES_ES3) to
                    MaterialCompileRecord(id.programName, "glsl_300_es", 256, 1L, error = null)
            },
        )
        shaderLib.beginFrame(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
        val interiorLighting = Lighting().apply {
            ambient = floatArrayOf(0.08f, 0.09f, 0.12f)
            lightColor = floatArrayOf(0.25f, 0.24f, 0.22f)
            sky = floatArrayOf(0.18f, 0.24f, 0.42f)
        }
        val bounceLight = BounceLight()
        val adaptiveExposure = AdaptiveExposure()

        // Fixtures for hardware sRGB media texture setup benchmark.
        val mediaScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val mediaPool = SharedRenderResourcePool()
        val noOpHttp = object : Http {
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
        var nextGlTexId = 1
        var srgbTexUploads = 0L
        val mediaGlOps = object : GlesTextureGlOps {
            override fun glGenTexture(): Int = nextGlTexId++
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
                if (internalFormat == GLES30.GL_SRGB8_ALPHA8) {
                    srgbTexUploads++
                }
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
            override fun glGetError(): Int = 0
        }
        val mediaTextureCache = GlesTextureCache(
            fetcher = TextureFetcher(noOpHttp, mediaScope, { null }),
            isEs3 = true,
            sharedPool = mediaPool,
            blockCompressor = null,
            uploadMediaSubRectOverride = { _, _ -> },
            glOps = mediaGlOps,
        )
        val mediaIds = Array(4) { idx -> UUID(0x9000L + idx, 0xA000L + idx) }
        val mediaFrame = MediaFrame(
            textureWidth = 64,
            textureHeight = 64,
            dirtyX = 0,
            dirtyY = 0,
            dirtyWidth = 16,
            dirtyHeight = 16,
            rgba = ByteArray(16 * 16 * 4) { 0x7F.toByte() },
        )

        // Fixtures for particle soft depth fade classification benchmark.
        val particleBlendModes = intArrayOf(
            ParticleParams.DEFAULT_BLEND_MODE,
            ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE),
            ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA),
            ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE),
            ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE_MINUS_SOURCE_COLOR),
            ParticleParams.packBlendMode(ParticleParams.BF_DEST_COLOR, ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA),
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_RGB_AND_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = particleBlendModes[1]),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_ALPHA,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = true, blendMode = particleBlendModes[0]),
            0f,
        )
        assertEquals(
            GlesEnvironmentPasses.PARTICLE_SOFT_FADE_DISABLED,
            GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth = false, blendMode = particleBlendModes[1]),
            0f,
        )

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

        val baseAmbient = floatArrayOf(0.08f, 0.09f, 0.12f)
        fun runEepV2ExposureAndPostPolicyBatch(iterations: Int): Long {
            var acc = 0L
            val toneMapperActive = eepV2Grade.toneMapper != ToneMapperCurve.NEUTRAL
            for (i in 0 until iterations) {
                val adaptive = (i and 1) == 0
                interiorLighting.ambient = baseAmbient
                val ev = syncGlesInteriorLighting(
                    lighting = interiorLighting,
                    bounceLight = bounceLight,
                    adaptiveExposure = adaptiveExposure,
                    bounceLightLevel = BOUNCE_LIGHT_OFF,
                    adaptiveExposureEnabled = adaptive,
                    dtSeconds = 1f / 60f,
                    sky = eepV2Sky,
                    look = CinematicLookSettings.DEFAULT,
                )
                val program = resolveGlesOffscreenPostProgram(
                    lib = shaderLib,
                    isEs3 = true,
                    fboBroken = false,
                    bloomEnabled = false,
                    gradeActive = eepV2Grade.active,
                    allowOptionalPost = (i and 7) != 7,
                    adaptiveExposureActive = adaptive,
                    toneMapperActive = toneMapperActive,
                    adaptiveExposureEv = ev,
                )
                acc += ev.toBits().toLong() + (program?.handle?.toLong() ?: 0L)
            }
            return acc
        }

        val localProbeSh = FloatArray(27) { idx ->
            when (idx) {
                0 -> 0.14f
                1 -> 0.12f
                2 -> 0.09f
                else -> 0.01f * ((idx % 5) - 2)
            }
        }
        fun runInteriorLightingWithLocalProbeBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                interiorLighting.ambient = baseAmbient
                val ambiance = ((i and 7) * 0.125f)
                val localLightLum = 0.05f + (i and 15) * 0.04f
                val ev = syncGlesInteriorLighting(
                    lighting = interiorLighting,
                    bounceLight = bounceLight,
                    adaptiveExposure = adaptiveExposure,
                    bounceLightLevel = 1,
                    adaptiveExposureEnabled = true,
                    dtSeconds = 1f / 60f,
                    sky = eepV2Sky,
                    look = CinematicLookSettings.DEFAULT,
                    probeSh = if ((i and 3) != 3) localProbeSh else null,
                    localProbeAmbiance = ambiance,
                    localLightLuminance = localLightLum,
                )
                acc += ev.toBits().toLong() + interiorLighting.ambient[0].toBits().toLong()
            }
            return acc
        }

        fun runSrgbMediaTextureSetupBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val id = mediaIds[i % mediaIds.size]
                val ok = mediaTextureCache.updateMediaFrame(
                    id = id,
                    frameData = mediaFrame,
                    backgroundColorArgb = 0xFF202428.toInt(),
                    clearFirst = true,
                )
                val srgbTex = mediaTextureCache.getResidentMedia(id, TextureColorSpace.SRGB)
                acc += (if (ok) 1L else 0L) +
                    (srgbTex?.glId?.toLong() ?: 0L) +
                    if (srgbTex?.isSrgb == true) 1L else 0L
            }
            return acc
        }

        fun runParticleSoftFadeBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val blendMode = particleBlendModes[i % particleBlendModes.size]
                val useSceneDepth = (i and 3) != 0
                val fadeMode = GlesEnvironmentPasses.resolveParticleSoftFadeMode(useSceneDepth, blendMode)
                val fogMode = GlesEnvironmentPasses.resolveParticleFogMode(blendMode)
                acc += fadeMode.toBits().toLong() + fogMode.toBits().toLong()
            }
            return acc
        }

        try {
            // Sanity check hardware sRGB media texture setup before timing.
            val sanityMediaAcc = runSrgbMediaTextureSetupBatch(iterations = 1)
            assertTrue("Expected positive media setup accumulator", sanityMediaAcc > 0L)
            val residentSrgb = mediaTextureCache.getResidentMedia(mediaIds[0], TextureColorSpace.SRGB)
            assertNotNull("Expected resident hardware sRGB media texture on ES3", residentSrgb)
            assertTrue("Expected GL_SRGB8_ALPHA8 media texture flag", residentSrgb!!.isSrgb)
            assertTrue("Expected GL_SRGB8_ALPHA8 upload call", srgbTexUploads > 0L)

            // Warmup JIT
            repeat(30) {
                blackhole.consume(runProbeAndMirrorBatch(iterations = 200))
                blackhole.consume(runBrdfLutBatch())
                blackhole.consume(runPostBloomUniformsBatch(iterations = 100))
                blackhole.consume(runEepV2ExposureAndPostPolicyBatch(iterations = 1_000))
                blackhole.consume(runInteriorLightingWithLocalProbeBatch(iterations = 500))
                blackhole.consume(runSrgbMediaTextureSetupBatch(iterations = 8))
                blackhole.consume(runParticleSoftFadeBatch(iterations = 50_000))
            }

            val samples = 30
            val probeMirrorSamplesNs = LongArray(samples)
            val brdfLutSamplesNs = LongArray(samples)
            val postBloomSamplesNs = LongArray(samples)
            val eepV2PolicySamplesNs = LongArray(samples)
            val localProbeInteriorSamplesNs = LongArray(samples)
            val srgbMediaSamplesNs = LongArray(samples)
            val particleSoftFadeSamplesNs = LongArray(samples)
            val eepRepeatsPerSample = 24
            val localProbeRepeatsPerSample = 4
            val particleFadeRepeatsPerSample = 10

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

            for (s in 0 until samples) {
                val t3 = System.nanoTime()
                var eepAcc = 0L
                repeat(eepRepeatsPerSample) {
                    eepAcc += runEepV2ExposureAndPostPolicyBatch(iterations = 1_000)
                }
                eepV2PolicySamplesNs[s] = System.nanoTime() - t3
                blackhole.consume(eepAcc)
            }

            for (s in 0 until samples) {
                val tLocal = System.nanoTime()
                var localAcc = 0L
                repeat(localProbeRepeatsPerSample) {
                    localAcc += runInteriorLightingWithLocalProbeBatch(iterations = 2_000)
                }
                localProbeInteriorSamplesNs[s] = System.nanoTime() - tLocal
                blackhole.consume(localAcc)
            }

            for (s in 0 until samples) {
                val t4 = System.nanoTime()
                val mediaAcc = runSrgbMediaTextureSetupBatch(iterations = 50)
                srgbMediaSamplesNs[s] = System.nanoTime() - t4
                blackhole.consume(mediaAcc)
            }

            for (s in 0 until samples) {
                val t5 = System.nanoTime()
                var fadeAcc = 0L
                repeat(particleFadeRepeatsPerSample) {
                    fadeAcc += runParticleSoftFadeBatch(iterations = 50_000)
                }
                particleSoftFadeSamplesNs[s] = System.nanoTime() - t5
                blackhole.consume(fadeAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 7L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordAllocations(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "probe_crossfade_and_planar_mirror_alloc_bytes",
                sampleCount = samples,
                warmupPasses = 6,
                maxAllowedBytes = 4_096L,
            ) {
                blackhole.consume(runProbeAndMirrorBatch(iterations = 1))
            }
            BenchmarkReporter.recordAllocations(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "eep_v2_exposure_and_offscreen_post_policy_alloc_bytes",
                sampleCount = samples,
                warmupPasses = 6,
                maxAllowedBytes = 4_096L,
            ) {
                blackhole.consume(runEepV2ExposureAndPostPolicyBatch(iterations = 1))
            }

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
            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "eep_v2_exposure_and_offscreen_post_policy_1000_frames",
                samplesNanos = eepV2PolicySamplesNs,
                scaleDivisor = 1_000_000.0 * eepRepeatsPerSample,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "sync_interior_lighting_with_local_probe_2000_frames",
                samplesNanos = localProbeInteriorSamplesNs,
                scaleDivisor = 1_000_000.0 * localProbeRepeatsPerSample,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "srgb_media_texture_setup_50_frames",
                samplesNanos = srgbMediaSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "GlesRenderPassesBenchmarkTest",
                metric = "particle_soft_fade_classification_50000_batches",
                samplesNanos = particleSoftFadeSamplesNs,
                scaleDivisor = 1_000_000.0 * particleFadeRepeatsPerSample,
            )
        } finally {
            mediaTextureCache.clearMediaTextures()
            mediaPool.shutdown()
            mediaScope.cancel()
        }
    }
}
