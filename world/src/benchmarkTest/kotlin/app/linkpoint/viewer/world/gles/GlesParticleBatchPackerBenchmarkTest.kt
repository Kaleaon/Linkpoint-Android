package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CategoryBeacon
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleSpriteBuffer
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [GlesParticleBatchPacker] using a no-op
 * [GlesParticleDrawSink] to time per-frame particle back-to-front sorting, billboard/ribbon
 * vertex packing, beacon culling, and batched draw dispatch.
 */
class GlesParticleBatchPackerBenchmarkTest {
    private class NoOpParticleDrawSink : GlesParticleDrawSink {
        var totalIndexCount: Long = 0L
        var totalUploadBytes: Long = 0L

        override fun orphanVbo(capacityBytes: Int) = Unit

        override fun uploadVbo(
            offsetBytes: Int,
            sizeBytes: Int,
            data: ByteBuffer,
        ) {
            totalUploadBytes += sizeBytes.toLong()
        }

        override fun drawParticleBatch(
            textureId: UUID,
            blendMode: Int,
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            totalIndexCount += indexCount.toLong()
        }

        override fun drawBeacons(
            indexCount: Int,
            indexByteOffset: Int,
        ) {
            totalIndexCount += indexCount.toLong()
        }
    }

    @Test
    fun benchmarkParticleBatchPackAndDispatch() {
        val packer = GlesParticleBatchPacker()
        val vertexBuffer = ByteBuffer
            .allocateDirect(packer.vertexBufferCapacityBytes)
            .order(ByteOrder.nativeOrder())
        val sink = NoOpParticleDrawSink()

        val textureIds = Array(6) { idx -> UUID(0x7100L + idx, 0x8200L + idx) }
        val blendModes = intArrayOf(
            ParticleParams.DEFAULT_BLEND_MODE,
            ParticleParams.packBlendMode(ParticleParams.BF_ONE, ParticleParams.BF_ONE),
            ParticleParams.packBlendMode(ParticleParams.BF_SOURCE_ALPHA, ParticleParams.BF_ONE),
        )

        // Build 1,024 mixed particles: standard billboards, follow-velocity sprites, and ribbon chains.
        val batches = ParticleBatchSet()
        for (b in 0 until 6) {
            val texId = textureIds[b]
            val blendMode = blendModes[b % blendModes.size]
            val buf = batches.getOrCreate(texId, blendMode, expectedAdditionalSprites = 176)
            val isRibbonBatch = (b == 5)
            val count = if (isRibbonBatch) 164 else 172
            for (i in 0 until count) {
                val angle = (b * 1.1f) + (i * 0.13f)
                val dist = 6f + ((i * 7 + b * 13) % 48).toFloat()
                val followVel = !isRibbonBatch && (i % 3 == 0)
                val ribbonStart = isRibbonBatch && (i % 16 == 0)
                val flags =
                    (if (i % 2 == 0) ParticleSpriteBuffer.FLAG_EMISSIVE else 0) or
                        (if (followVel) ParticleSpriteBuffer.FLAG_FOLLOW_VELOCITY else 0) or
                        (if (isRibbonBatch) ParticleSpriteBuffer.FLAG_RIBBON else 0) or
                        (if (ribbonStart) ParticleSpriteBuffer.FLAG_RIBBON_START else 0)
                buf.addWithPackedFlags(
                    x = 128f + cos(angle) * dist,
                    y = 128f + sin(angle) * dist,
                    z = 22f + (i % 12) * 0.4f,
                    r = 0.9f,
                    g = 0.65f,
                    b = 0.35f,
                    a = 0.75f,
                    sizeX = 0.6f + (i % 5) * 0.15f,
                    sizeY = 0.8f + (i % 4) * 0.2f,
                    glow = if (i % 4 == 0) 0.3f else 0f,
                    packedFlags = flags,
                    vx = if (followVel) cos(angle) * 2.5f else 0f,
                    vy = if (followVel) sin(angle) * 2.5f else 0f,
                    vz = if (followVel) 0.8f else 0f,
                )
            }
        }

        val worldBeacon = WorldBeacon(position = Vec3(128f, 160f, 22f), label = "Target")
        val categories = BeaconCategory.entries
        val categoryBeacons = List(32) { idx ->
            val angle = idx * 0.2f
            val dist = 10f + (idx % 12) * 5f
            CategoryBeacon(
                localId = 50_000L + idx.toLong(),
                category = categories[idx % categories.size],
                position = Vec3(128f + cos(angle) * dist, 128f + sin(angle) * dist, 22f),
                distanceSq = dist * dist,
            )
        }
        val frustumCuller = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(128f, 120f, 26f),
                center = Vec3(128f, 148f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 192f,
        )

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        fun runPackAndDispatchBatch(iterations: Int): Long {
            var acc = 0L
            for (i in 0 until iterations) {
                val quads = packer.packFrame(
                    outBuffer = vertexBuffer,
                    particleBatches = batches,
                    beacon = worldBeacon,
                    categoryBeacons = categoryBeacons,
                    rx = 1f,
                    ry = 0f,
                    rz = 0f,
                    ux = 0f,
                    uy = 0f,
                    uz = 1f,
                    frustumCuller = frustumCuller,
                    camX = 128f + (i and 3) * 0.25f,
                    camY = 120f,
                    camZ = 26f,
                )
                packer.dispatch(vertexBuffer, sink)
                acc += quads.toLong() + packer.particleBatchCount.toLong() + sink.totalIndexCount
            }
            return acc
        }

        // Warmup JIT
        repeat(15) {
            blackhole.consume(runPackAndDispatchBatch(iterations = 4))
        }
        assertTrue("Expected packed quads > 900", packer.totalQuads > 900)
        assertTrue("Expected multiple particle batches", packer.particleBatchCount >= 4)

        val samples = 30
        val packSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc = runPackAndDispatchBatch(iterations = 10)
            packSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "GlesParticleBatchPackerBenchmarkTest",
            metric = "pack_and_dispatch_1024_particles_32_beacons_10_frames",
            samplesNanos = packSamplesNs,
        )
    }
}
