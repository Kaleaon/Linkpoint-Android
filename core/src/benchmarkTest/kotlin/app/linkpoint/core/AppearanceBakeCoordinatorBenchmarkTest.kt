package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.LegacyBakeHasher
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic JVM benchmark for Bakes on Mesh (BoM) multi-layer RGBA compositing
 * ([AvatarLayerCompositor.compositeToRgba], [LegacyBakeHasher.computeAllHashes]) and
 * [AppearanceBakeCoordinator] Server-Side Appearance (SSA) bake coordination and version-mismatch
 * retry handling.
 */
class AppearanceBakeCoordinatorBenchmarkTest {

    private fun patternedImage(width: Int, height: Int, r: Int, g: Int, b: Int, a: Int): J2kImage {
        val pixels = ByteArray(width * height * 4)
        var out = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val checker = if (((x shr 3) xor (y shr 3)) and 1 == 0) 18 else -18
                pixels[out++] = (r + checker + (x and 15)).coerceIn(0, 255).toByte()
                pixels[out++] = (g + checker + (y and 15)).coerceIn(0, 255).toByte()
                pixels[out++] = (b - checker).coerceIn(0, 255).toByte()
                pixels[out++] = a.coerceIn(0, 255).toByte()
            }
        }
        return J2kImage(width = width, height = height, components = 4, data = pixels)
    }

    @Test
    fun benchmarkBomCompositingAndBakeCoordination() = runBlocking {
        val skinImg = patternedImage(128, 128, 220, 180, 150, 255)
        val tattooImg = patternedImage(128, 128, 40, 30, 30, 160)
        val shirtImg = patternedImage(128, 128, 180, 45, 55, 220)
        val jacketImg = patternedImage(128, 128, 45, 70, 160, 200)
        val alphaMaskImg = patternedImage(128, 128, 255, 255, 255, 240)

        val bomLayers = listOf(
            BakedTextureLayer.HEAD to listOf(
                AvatarLayerCompositor.LayerInput(skinImg),
                AvatarLayerCompositor.LayerInput(tattooImg, tintR = 0.9f, tintG = 0.85f, tintB = 0.85f),
            ),
            BakedTextureLayer.UPPER to listOf(
                AvatarLayerCompositor.LayerInput(skinImg),
                AvatarLayerCompositor.LayerInput(tattooImg),
                AvatarLayerCompositor.LayerInput(shirtImg, tintR = 0.8f, tintG = 0.9f, tintB = 1.0f),
                AvatarLayerCompositor.LayerInput(jacketImg),
                AvatarLayerCompositor.LayerInput(alphaMaskImg, isAlphaMask = true),
            ),
            BakedTextureLayer.LOWER to listOf(
                AvatarLayerCompositor.LayerInput(skinImg),
                AvatarLayerCompositor.LayerInput(jacketImg, tintR = 0.7f, tintG = 0.75f, tintB = 0.9f),
                AvatarLayerCompositor.LayerInput(alphaMaskImg, isAlphaMask = true),
            ),
            BakedTextureLayer.LEFTARM to listOf(
                AvatarLayerCompositor.LayerInput(skinImg),
                AvatarLayerCompositor.LayerInput(tattooImg),
            ),
            BakedTextureLayer.LEFTLEG to listOf(
                AvatarLayerCompositor.LayerInput(skinImg),
                AvatarLayerCompositor.LayerInput(tattooImg),
            ),
            BakedTextureLayer.AUX1 to listOf(
                AvatarLayerCompositor.LayerInput(shirtImg),
                AvatarLayerCompositor.LayerInput(alphaMaskImg, isAlphaMask = true),
            ),
        )

        val wearables = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, UUID(1, 1), UUID(1, 2), "Skin")),
            WearableType.TATTOO to listOf(WornWearable(WearableType.TATTOO, UUID(2, 1), UUID(2, 2), "Tattoo")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, UUID(3, 1), UUID(3, 2), "Shirt")),
            WearableType.JACKET to listOf(WornWearable(WearableType.JACKET, UUID(4, 1), UUID(4, 2), "Jacket")),
            WearableType.UNIVERSAL to listOf(WornWearable(WearableType.UNIVERSAL, UUID(5, 1), UUID(5, 2), "BoM Universal")),
            WearableType.ALPHA to listOf(WornWearable(WearableType.ALPHA, UUID(6, 1), UUID(6, 2), "Alpha")),
        )
        val visualParams = ByteArray(218) { i -> ((i * 7 + 13) and 0xFF).toByte() }

        val warmupRounds = 10
        val sampleCount = 40

        fun runBomCompositePass(): Long {
            var acc = 0L
            val hashes = LegacyBakeHasher.computeAllHashes(wearables, visualParams)
            acc += hashes.size
            for ((layer, inputs) in bomLayers) {
                val rgba = AvatarLayerCompositor.compositeToRgba(layer, inputs, bakeSize = 256)
                acc += (rgba[0].toInt() and 0xFF) + (rgba[rgba.size / 2].toInt() and 0xFF) + rgba.size
            }
            return acc
        }

        val okBakeXml = Llsd.toXml(mapOf("success" to true, "cof_version" to 10)).toByteArray(Charsets.UTF_8)
        val mismatchBakeXml = Llsd.toXml(mapOf("success" to false, "expected" to 10, "error" to "version mismatch")).toByteArray(Charsets.UTF_8)

        suspend fun runSsaCoordinationPass(cycles: Int): Long {
            val cofVersion = AtomicInteger(9)
            val postCount = AtomicInteger(0)
            val http = object : Http {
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
                ): HttpResponse {
                    val call = postCount.incrementAndGet()
                    // Every 5th cycle simulates a COF version mismatch followed by immediate refresh + retry.
                    return if (call % 6 == 1 && cofVersion.get() < 10) {
                        HttpResponse(200, mismatchBakeXml)
                    } else {
                        HttpResponse(200, okBakeXml)
                    }
                }
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val coordinator = AppearanceBakeCoordinator(
                http = http,
                scope = scope,
                cofVersionProvider = { cofVersion.get() },
                refreshCof = {
                    cofVersion.set(10)
                    10
                },
                sendLegacyAppearance = {},
                isConnected = { true },
                debounceMs = 0L,
                retryBaseDelayMs = 0L,
                maxRetryDelayMs = 0L,
            )
            val _ = coordinator.configureRegion(
                updateAvatarAppearanceUrl = "https://bench.sim.invalid:12043/cap/update-avatar-appearance",
                centralBakeVersion = 1,
            )
            var successes = 0L
            try {
                repeat(cycles) { cycle ->
                    coordinator.runCofMutationAndSync(triggerSync = false) {
                        if (cycle % 5 == 0) cofVersion.set(9) else cofVersion.set(10)
                    }
                    val ok = coordinator.requestBakeAndAwait(emitBakeState = true)
                    assertTrue("Expected SSA bake cycle $cycle to succeed", ok)
                    successes++
                }
            } finally {
                coordinator.onDisconnected()
                scope.cancel()
            }
            assertEquals(cycles.toLong(), successes)
            return successes + postCount.get()
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        repeat(warmupRounds) {
            val comp = runBomCompositePass()
            assertTrue(comp > 0L)
            blackhole.consume(comp)
        }

        val compositeSamplesNs = LongArray(sampleCount)
        val coordinationSamplesNs = LongArray(sampleCount)
        var checksum = 0L

        for (s in 0 until sampleCount) {
            val tComp0 = System.nanoTime()
            val comp = runBomCompositePass()
            compositeSamplesNs[s] = System.nanoTime() - tComp0
            blackhole.consume(comp)
            checksum += comp
        }

        // Warm up SSA bake coordination separately after BOM compositing so large RGBA allocations
        // do not trigger GC pauses during SSA coordination samples.
        repeat(20) {
            val coord = runSsaCoordinationPass(cycles = 25)
            assertTrue(coord > 0L)
            blackhole.consume(coord)
        }

        for (s in 0 until sampleCount) {
            val tCoord0 = System.nanoTime()
            val coord = runSsaCoordinationPass(cycles = 25)
            coordinationSamplesNs[s] = System.nanoTime() - tCoord0
            blackhole.consume(coord)
            checksum += coord
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected blackhole to consume bake results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "AppearanceBakeCoordinatorBenchmarkTest",
            metric = "bom_composite_rgba_6_layers",
            samplesNanos = compositeSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "AppearanceBakeCoordinatorBenchmarkTest",
            metric = "ssa_bake_coordination_25_cycles",
            samplesNanos = coordinationSamplesNs,
            unit = "ms",
        )
    }
}
