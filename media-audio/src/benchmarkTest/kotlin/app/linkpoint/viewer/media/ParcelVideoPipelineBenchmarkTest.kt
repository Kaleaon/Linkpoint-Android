package app.linkpoint.viewer.media

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID

/**
 * Deterministic JVM microbenchmarks for the in-world parcel video capture and queueing hot paths:
 * - Strided RGBA8 plane unpacking with [ParcelVideoRgbaUnpacker] and [BoundedRgbaBufferPool] reuse.
 * - Pooled frame submission, coalescing, draining, and release through [ViewerSession].
 */
class ParcelVideoPipelineBenchmarkTest {

    private fun dummyHttp(): Http = object : Http {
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

    @Test
    fun benchmarkStridedRgba8UnpackAndPooledFrameQueueing() {
        val width = 640
        val height = 360
        val rowBytes = width * 4
        val rowStride = rowBytes + 64
        val rawPlane = ByteArray(rowStride * height) { idx -> (idx * 31 and 0xFF).toByte() }
        val planeBuffer = ByteBuffer.wrap(rawPlane)

        val unpacker = ParcelVideoRgbaUnpacker(BoundedRgbaBufferPool(maxPooledBuffers = 3))
        val blackhole = BenchmarkBlackhole()
        val initialBlackhole = blackhole.flush()

        // Warm up pool and verify steady-state buffer identity reuse.
        val probe1 = unpacker.unpackPlane(width, height, rowStride, 4, planeBuffer)
        assertNotNull(probe1)
        val probeBytes = probe1!!.rgba
        probe1.release()
        val probe2 = unpacker.unpackPlane(width, height, rowStride, 4, planeBuffer)
        assertNotNull(probe2)
        assertSame("Expected pooled RGBA buffer reuse after warmup", probeBytes, probe2!!.rgba)
        probe2.release()

        fun runStridedUnpackBatch(): Int {
            var checksum = 0
            repeat(4) { iter ->
                rawPlane[0] = (iter and 0xFF).toByte()
                val frame = unpacker.unpackPlane(width, height, rowStride, 4, planeBuffer)!!
                checksum += frame.rgba[0].toInt() + frame.rgba[frame.rgba.lastIndex].toInt()
                frame.release()
            }
            blackhole.consume(checksum)
            return checksum
        }

        val warmupRounds = 30
        repeat(warmupRounds) {
            val _ = runStridedUnpackBatch()
        }

        val samples = 40
        val unpackSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val checksum = runStridedUnpackBatch()
            blackhole.consume(checksum)
            unpackSamplesNs[s] = System.nanoTime() - t0
        }
        assertEquals("Pool should retain exactly 1 idle buffer after serial unpacks", 1, unpacker.idleBufferCount)

        // Benchmark pooled frame submit + coalesce + drain + release through ViewerSession.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val queueUnpacker = ParcelVideoRgbaUnpacker(BoundedRgbaBufferPool(maxPooledBuffers = 3))
        try {
            val session = ViewerSession(
                http = dummyHttp(),
                scope = scope,
                maxMediaFrameQueueBytes = 16L * 1024L * 1024L,
            )
            val smallW = 128
            val smallH = 72
            val smallRowBytes = smallW * 4
            val smallRaw = ByteArray(smallRowBytes * smallH) { idx -> (idx and 0xFF).toByte() }
            val smallBuf = ByteBuffer.wrap(smallRaw)
            val mediaIdA = UUID(0xAA01L, 1L)
            val mediaIdB = UUID(0xBB02L, 2L)

            fun runPooledQueueCycle(): Int {
                var drainedCount = 0
                repeat(32) { i ->
                    val targetId = if ((i and 1) == 0) mediaIdA else mediaIdB
                    val f1 = queueUnpacker.unpackPlane(smallW, smallH, smallRowBytes, 4, smallBuf)!!
                    val f2 = queueUnpacker.unpackPlane(smallW, smallH, smallRowBytes, 4, smallBuf)!!
                    // Second submit for the same mediaId coalesces and releases f1 immediately.
                    val _ = session.submitParcelVideoFrame(targetId, f1, clearFirst = i == 0)
                    val _ = session.submitParcelVideoFrame(targetId, f2, clearFirst = false)
                    val drained = session.drainParcelVideoFrames()
                    for (ev in drained) {
                        drainedCount++
                        blackhole.consume(ev.frame.rgba[0].toInt())
                        ev.frame.release()
                    }
                }
                return drainedCount
            }

            repeat(warmupRounds) {
                val _ = runPooledQueueCycle()
            }

            val queueSamplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val drained = runPooledQueueCycle()
                blackhole.consume(drained)
                queueSamplesNs[s] = System.nanoTime() - t0
            }

            assertTrue("Expected pooled buffers returned to queueUnpacker", queueUnpacker.idleBufferCount >= 1)
            val flushed = blackhole.flush()
            assertTrue("Expected blackhole to consume benchmark results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge", flushed != initialBlackhole)

            BenchmarkReporter.recordNanos(
                suite = "ParcelVideoPipelineBenchmarkTest",
                metric = "rgba8_strided_unpack_pooled_640x360",
                samplesNanos = unpackSamplesNs,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "ParcelVideoPipelineBenchmarkTest",
                metric = "pooled_frame_submit_coalesce_and_drain_64_frames",
                samplesNanos = queueSamplesNs,
                unit = "ms",
            )
        } finally {
            queueUnpacker.close()
            unpacker.close()
            scope.cancel()
        }
    }
}
