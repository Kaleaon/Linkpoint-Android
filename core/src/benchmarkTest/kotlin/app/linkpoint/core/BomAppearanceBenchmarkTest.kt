package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.appearance.LegacyBakeHasher
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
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
 * Pure-JVM benchmark for Bakes-on-Mesh (BoM) appearance across all 11 [BakedTextureLayer]
 * channels (including all 5 `isBomOnly = true` channels: `LEFTARM`, `LEFTLEG`, `AUX1`, `AUX2`,
 * `AUX3`) and [AppearanceBakeCoordinator] SSA/COF coordination cycles.
 */
class BomAppearanceBenchmarkTest {

    private fun buildPatternImage(seed: Int, size: Int = 64, alphaValue: Int = 220): J2kImage {
        val pixels = ByteArray(size * size * 4)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = (y * size + x) * 4
                pixels[idx] = ((x * 3 + seed * 19) and 0xFF).toByte()
                pixels[idx + 1] = ((y * 5 + seed * 31) and 0xFF).toByte()
                pixels[idx + 2] = (((x xor y) * 7 + seed * 13) and 0xFF).toByte()
                pixels[idx + 3] = alphaValue.toByte()
            }
        }
        return J2kImage(width = size, height = size, components = 4, data = pixels)
    }

    @Test
    fun benchmarkBomAllElevenChannelsAndBakeCoordinator() = runBlocking {
        // Verify all 11 BakedTextureLayer channels including 5 BoM-only channels are present.
        val allLayers = BakedTextureLayer.entries
        assertEquals(11, allLayers.size)
        val bomOnlyLayers = allLayers.filter { it.isBomOnly }
        assertEquals(5, bomOnlyLayers.size)

        val wearables: Map<WearableType, List<WornWearable>> = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, UUID(1, 1), UUID(2, 1))),
            WearableType.EYES to listOf(WornWearable(WearableType.EYES, UUID(1, 2), UUID(2, 2))),
            WearableType.HAIR to listOf(WornWearable(WearableType.HAIR, UUID(1, 3), UUID(2, 3))),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, UUID(1, 4), UUID(2, 4))),
            WearableType.PANTS to listOf(WornWearable(WearableType.PANTS, UUID(1, 5), UUID(2, 5))),
            WearableType.SKIRT to listOf(WornWearable(WearableType.SKIRT, UUID(1, 6), UUID(2, 6))),
            WearableType.TATTOO to listOf(WornWearable(WearableType.TATTOO, UUID(1, 7), UUID(2, 7))),
            WearableType.UNIVERSAL to listOf(
                WornWearable(WearableType.UNIVERSAL, UUID(1, 8), UUID(2, 8)),
                WornWearable(WearableType.UNIVERSAL, UUID(1, 9), UUID(2, 9)),
            ),
            WearableType.ALPHA to listOf(WornWearable(WearableType.ALPHA, UUID(1, 10), UUID(2, 10))),
        )
        val visualParams = ByteArray(218) { i -> ((i * 11 + 7) and 0xFF).toByte() }

        val layerInputs: Map<BakedTextureLayer, List<AvatarLayerCompositor.LayerInput>> =
            allLayers.associateWith { layer ->
                listOf(
                    AvatarLayerCompositor.LayerInput(
                        image = buildPatternImage(seed = layer.bakeIndex * 2 + 1, size = 64, alphaValue = 255),
                        tintR = 0.95f,
                        tintG = 0.90f,
                        tintB = 0.85f,
                    ),
                    AvatarLayerCompositor.LayerInput(
                        image = buildPatternImage(seed = layer.bakeIndex * 2 + 2, size = 64, alphaValue = 180),
                        tintR = 0.80f,
                        tintG = 0.85f,
                        tintB = 1.0f,
                    ),
                )
            }

        fun runBomElevenLayerComposite(): Int {
            val hashes = LegacyBakeHasher.computeAllHashes(wearables, visualParams)
            assertEquals(11, hashes.size)
            val bakedIds = LinkedHashMap<Int, UUID>(11)
            var bytesComposited = 0
            for (layer in allLayers) {
                val rgba = AvatarLayerCompositor.compositeToRgba(
                    layer = layer,
                    inputs = layerInputs.getValue(layer),
                    bakeSize = 128,
                )
                bytesComposited += rgba.size
                bakedIds[layer.bakeIndex] = hashes[layer.bakeIndex].second
            }
            val te = AvatarLayerCompositor.buildBakedTextureEntry(bakedIds, hasSkirt = true)
            assertEquals(11, te.explicitFaces.size)
            return bytesComposited
        }

        // Benchmark 2: AppearanceBakeCoordinator SSA & COF mutation + version-mismatch retry cycle
        val cofVersion = AtomicInteger(10)
        val ssaRequests = AtomicInteger(0)
        val ssaHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val reqMap = Llsd.parseXml(body).asLlsdMap().orEmpty()
                val sentVer = (reqMap["cof_version"] as? Number)?.toInt() ?: 0
                val callNum = ssaRequests.incrementAndGet()
                // Every 3rd call simulates a COF version mismatch so the retry+refresh path is exercised.
                return if (callNum % 3 == 1) {
                    val expected = sentVer + 1
                    val resp = Llsd.toXml(
                        mapOf(
                            "success" to false,
                            "expected" to expected,
                            "error" to "cof_version mismatch",
                        ),
                    ).toByteArray(Charsets.UTF_8)
                    HttpResponse(200, resp)
                } else {
                    val resp = Llsd.toXml(
                        mapOf(
                            "success" to true,
                            "cof_version" to sentVer,
                        ),
                    ).toByteArray(Charsets.UTF_8)
                    HttpResponse(200, resp)
                }
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = AppearanceBakeCoordinator(
                http = ssaHttp,
                scope = scope,
                cofVersionProvider = { cofVersion.get() },
                refreshCof = { cofVersion.incrementAndGet() },
                sendLegacyAppearance = {},
                isConnected = { true },
                debounceMs = 0L,
                retryBaseDelayMs = 0L,
                maxRetryDelayMs = 0L,
                maxRetries = 3,
            )
            val _ = coordinator.configureRegion(
                updateAvatarAppearanceUrl = "https://ssa.bench.invalid/cap/UpdateAvatarAppearance",
                centralBakeVersion = 1,
                appearanceServiceUrl = "https://appearance.bench.invalid",
            )
            assertTrue(coordinator.isSsaEnabled)

            suspend fun runSsaCoordinatorCycle(): Int {
                var successes = 0
                repeat(4) {
                    coordinator.runCofMutationAndSync(triggerSync = false) {
                        val _ = cofVersion.incrementAndGet()
                    }
                    val ok = coordinator.requestBakeAndAwait(emitBakeState = true)
                    assertTrue("Expected SSA bake cycle to succeed", ok)
                    successes++
                }
                return successes
            }

            val warmup = 4
            val samples = 25

            repeat(warmup) {
                val _ = runBomElevenLayerComposite()
                val _ = runSsaCoordinatorCycle()
            }

            val bomSamplesNs = LongArray(samples)
            val ssaSamplesNs = LongArray(samples)
            var checksum = 0

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                checksum += runBomElevenLayerComposite()
                bomSamplesNs[s] = System.nanoTime() - t0

                val t1 = System.nanoTime()
                checksum += runSsaCoordinatorCycle()
                ssaSamplesNs[s] = System.nanoTime() - t1
            }

            assertTrue("Expected positive BoM checksum", checksum > 0)
            assertTrue("Expected SSA requests executed", ssaRequests.get() > 0)

            BenchmarkReporter.recordNanos(
                suite = "BomAppearanceBenchmarkTest",
                metric = "bom_11_layer_hash_and_composite",
                samplesNanos = bomSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "BomAppearanceBenchmarkTest",
                metric = "appearance_bake_coordinator_ssa_cycle",
                samplesNanos = ssaSamplesNs,
                unit = "ms",
            )
        } finally {
            scope.cancel()
        }
    }
}
