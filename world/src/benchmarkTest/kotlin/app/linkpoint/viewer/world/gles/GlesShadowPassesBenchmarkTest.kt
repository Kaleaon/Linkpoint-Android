package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-Kotlin JVM microbenchmarks for GLES 3.0 sun shadow cascade atlas layout,
 * texel-snapped light-view matrix derivation, and nearest-first caster collection in
 * `GlesShadowPasses.kt`.
 */
class GlesShadowPassesBenchmarkTest {
    @Test
    fun benchmarkSunShadowCascadeAtlasAndCasterCollection() {
        val tiers = arrayOf(DeviceTier.CONSTRAINED, DeviceTier.STANDARD, DeviceTier.HIGH_END)
        val lightView = FloatArray(16)

        val itemCount = 600
        val opaqueItems = ArrayList<GlesDrawItem<Int>>(itemCount)
        for (i in 0 until itemCount) {
            val angle = i * 2.399963f
            val radius = 2f + (i % 120).toFloat()
            val x = 128f + cos(angle) * radius
            val y = 128f + sin(angle) * radius
            val z = 22f + (i % 12) * 1.25f
            val model = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                x, y, z, 1f,
            )
            val isRigged = (i % 15) == 0
            val isTiny = !isRigged && (i % 5) == 1
            val isFaded = (i % 19) == 0
            val boundingRadius = when {
                isRigged -> 1.1f
                isTiny -> 0.18f
                else -> 0.8f + (i % 6) * 0.45f
            }
            val _ = opaqueItems.add(
                GlesDrawItem(
                    localId = 1_000L + i.toLong(),
                    mesh = 1 + (i % 24),
                    modelMatrix = model,
                    textureGlId = 100 + (i % 32),
                    colorR = 0.85f,
                    colorG = 0.85f,
                    colorB = 0.85f,
                    colorA = if (isFaded) 0.3f else 1f,
                    isRigged = isRigged,
                    distSq = radius * radius,
                    castShadows = (i % 17) != 0,
                    worldBoundingRadius = boundingRadius,
                ),
            )
        }
        val outCasters = ArrayList<GlesDrawItem<Int>>(itemCount)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runAtlasAndLightViewBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val tier = tiers[i % tiers.size]
                val reduction = i and 1
                val layout = resolveGlesSunShadowAtlasLayout(
                    viewportWidth = 1920,
                    viewportHeight = 1080,
                    shadowDetail = 2,
                    shadowResolutionScale = 1.0f,
                    maxTextureSize = 4096,
                    gpuOverloaded = (i and 7) == 7,
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    sunCascadeReduction = reduction,
                    thermalThrottling = (i and 15) == 15,
                )
                val policy = resolveGlesSunShadowCasterPolicy(
                    deviceTier = tier,
                    sunCascadeReduction = reduction,
                )
                val theta = (i and 63) * 0.05f
                val dirX = cos(theta) * 0.6f
                val dirY = sin(theta) * 0.6f
                val dirZ = 0.8f
                for (c in 0 until layout.cascadeCount) {
                    val rect = resolveGlesSunShadowTileRect(layout, c)
                    val halfExtent = if (c == 0) layout.nearHalfExtent else layout.farHalfExtent
                    val lightDist = resolveGlesSunShadowLightDist(halfExtent)
                    val farPlane = resolveGlesSunShadowFarPlane(lightDist)
                    buildGlesSunShadowLightView(
                        focusX = 128f + (i and 3) * 0.5f,
                        focusY = 128f - (i and 3) * 0.25f,
                        focusZ = 25f,
                        dirX = dirX,
                        dirY = dirY,
                        dirZ = dirZ,
                        shadowSize = layout.tileSize,
                        outLightView = lightView,
                        halfExtent = halfExtent,
                        lightDist = lightDist,
                    )
                    acc += rect.x.toLong() +
                        rect.clampedMaxU.toBits().toLong() +
                        farPlane.toBits().toLong() +
                        lightView[12].toBits().toLong() +
                        policy.maxCasters.toLong()
                }
            }
            return acc
        }

        val fullPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        val balancedPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 1)
        val casterPolicies = arrayOf(fullPolicy, balancedPolicy)

        fun runCollectCastersBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val policy = casterPolicies[i and 1]
                val theta = (i and 31) * 0.1f
                val lightDist = resolveGlesSunShadowLightDist(policy.halfExtent)
                val farPlane = resolveGlesSunShadowFarPlane(lightDist)
                buildGlesSunShadowLightView(
                    focusX = 128f,
                    focusY = 128f,
                    focusZ = 25f,
                    dirX = cos(theta) * 0.6f,
                    dirY = sin(theta) * 0.6f,
                    dirZ = 0.8f,
                    shadowSize = 1024,
                    outLightView = lightView,
                    halfExtent = policy.halfExtent,
                    lightDist = lightDist,
                )
                val count = collectGlesSunShadowCasters(
                    opaqueItems = opaqueItems,
                    lightView = lightView,
                    policy = policy,
                    outCasters = outCasters,
                    far = farPlane,
                )
                acc += count.toLong() + if (count > 0) outCasters[0].localId else 0L
            }
            return acc
        }

        // Sanity check that caster collection populates eligible casters.
        val sanityCasters = runCollectCastersBatch(iterations = 2)
        assertTrue("Expected eligible sun shadow casters", sanityCasters > 0L)
        assertTrue("Expected non-empty caster output list", outCasters.isNotEmpty())

        // Warmup JIT
        repeat(35) {
            blackhole.consume(runAtlasAndLightViewBatch(iterations = 2_000))
            blackhole.consume(runCollectCastersBatch(iterations = 20))
        }

        val samples = 40
        val atlasSamplesNs = LongArray(samples)
        val casterSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val atlasAcc = runAtlasAndLightViewBatch(iterations = 2_000)
            atlasSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(atlasAcc)

            val t1 = System.nanoTime()
            val casterAcc = runCollectCastersBatch(iterations = 40)
            casterSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(casterAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesShadowPassesBenchmarkTest",
            metric = "sun_shadow_atlas_layout_and_light_view_2000_frames",
            samplesNanos = atlasSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "GlesShadowPassesBenchmarkTest",
            metric = "collect_sun_shadow_casters_600_items_x40",
            samplesNanos = casterSamplesNs,
        )
    }
}
