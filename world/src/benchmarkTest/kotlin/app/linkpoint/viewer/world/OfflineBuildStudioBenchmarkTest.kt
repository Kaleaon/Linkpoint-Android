package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic JVM microbenchmark for [OfflineBuildStudioRenderer] and [BuildStudioResourceBudget]
 * pure-Kotlin hot paths:
 * - [BuildStudioCameraState] orbit/pan/zoom/focus camera transforms + [evaluateBuildStudioPreFlight]
 * - [collectActiveBuildStudioTextureIds] and [selectBuildStudioPrimsForUpload] tier-capped prioritization
 * - [BuildStudioTextureBudgetController] missing-ID selection and eviction accounting
 */
class OfflineBuildStudioBenchmarkTest {
    @Test
    fun benchmarkBuildStudioCameraBudgetAndUploadSelection() {
        val scene = SceneStore()
        val textureIds = List(64) { idx ->
            UUID(0x1700_0000_0000_0000L + idx.toLong(), 0x1800_0000_0000_0000L + idx.toLong())
        }
        val primCount = 600
        val whiteColor = floatArrayOf(1f, 1f, 1f, 1f)
        for (idx in 0 until primCount) {
            val defaultTex = textureIds[idx % textureIds.size]
            val faceTex = textureIds[(idx * 7 + 3) % textureIds.size]
            scene.putObject(
                SimObject(
                    localId = (idx + 1).toLong(),
                    fullId = UUID(0x1900_0000_0000_0000L + idx.toLong(), idx.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3((idx % 24) * 0.75f, (idx / 24) * 0.75f, 0.5f + (idx % 5) * 0.3f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    params = PrimParams(),
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = defaultTex,
                            color = whiteColor,
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = mapOf(
                            0 to FaceAppearance(
                                textureId = faceTex,
                                color = whiteColor,
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0f,
                            ),
                        ),
                    ),
                ),
            )
        }
        val objects = scene.snapshot()
        val selectedIds = listOf(1L, 2L, 3L, 42L, 99L)
        val cameraTarget = Vec3(6f, 8f, 1f)
        val vulkanInfo = VulkanCapabilityInfo(supported = true, major = 1, minor = 3, sdkInt = 34)

        val textureCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val budgetController = BuildStudioTextureBudgetController(textureCache)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runCameraAndPreflightBatch(iterations: Int): Long {
            var cam = BuildStudioCameraState()
            var acc = 0L
            for (i in 0 until iterations) {
                cam = cam.orbit(deltaX = 4.5f, deltaY = if ((i and 1) == 0) 2.0f else -2.0f)
                cam = cam.pan(deltaX = 1.25f, deltaY = -0.75f)
                cam = cam.zoom(scaleFactor = if ((i and 1) == 0) 1.04f else 0.96f)
                if ((i and 15) == 0) {
                    cam = cam.focusOn(center = Vec3(2f, 3f, 1.5f), radiusMeters = 1.25f)
                }
                val eye = cam.eyePosition()
                val decision = evaluateBuildStudioPreFlight(
                    vulkanCapability = vulkanInfo,
                    glesMajor = 3,
                    glesMinor = 2,
                )
                acc += eye.x.toBits().toLong() + eye.y.toBits().toLong() + decision.activeBackend.ordinal.toLong()
            }
            return acc
        }

        fun runPrimSelectionAndTextureBudgetBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val activeTextures = collectActiveBuildStudioTextureIds(objects)
                val selectedPrims = selectBuildStudioPrimsForUpload(
                    scene = scene,
                    selectedLocalIds = selectedIds,
                    cameraTarget = cameraTarget,
                    deviceTier = DeviceTier.CONSTRAINED,
                    objects = objects,
                )
                val missing = budgetController.selectMissingIdsToLoad(
                    activeTextureIds = activeTextures,
                    deviceTier = DeviceTier.STANDARD,
                )
                acc += activeTextures.size.toLong() + selectedPrims.size.toLong() + missing.size.toLong()
            }
            return acc
        }

        // Warmup JIT
        repeat(10) {
            blackhole.consume(runCameraAndPreflightBatch(iterations = 200))
            blackhole.consume(runPrimSelectionAndTextureBudgetBatch(iterations = 10))
        }

        val samples = 30
        val cameraSamplesNs = LongArray(samples)
        val budgetSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val camAcc = runCameraAndPreflightBatch(iterations = 2_000)
            cameraSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(camAcc)

            val t1 = System.nanoTime()
            val budgetAcc = runPrimSelectionAndTextureBudgetBatch(iterations = 40)
            budgetSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(budgetAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "OfflineBuildStudioBenchmarkTest",
            metric = "camera_and_preflight_2000_steps",
            samplesNanos = cameraSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "OfflineBuildStudioBenchmarkTest",
            metric = "select_600_prims_and_texture_budget_x40",
            samplesNanos = budgetSamplesNs,
        )
    }
}
