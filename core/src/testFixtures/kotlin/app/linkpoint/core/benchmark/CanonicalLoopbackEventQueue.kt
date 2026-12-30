package app.linkpoint.core.benchmark

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared per-region EventQueueGet mailbox and LLSD event payload builder for loopback servers
 * (`BenchmarkWorkloadServer` and `AndroidLoopbackMultiRegionGrid`).
 *
 * Allows tests and benchmarks to queue protocol-accurate `EnableSimulator` and `CrossedRegion`
 * events on any region's `/eq?region=N` endpoint, waking long-polling clients immediately instead
 * of returning empty event arrays.
 */
class CanonicalLoopbackEventQueue {
    private val closed = AtomicBoolean(false)
    private val queuesByRegion = ConcurrentHashMap<Int, LinkedBlockingQueue<Map<String, Any>>>()

    private fun queueFor(regionIndex: Int): LinkedBlockingQueue<Map<String, Any>> = queuesByRegion.computeIfAbsent(regionIndex) { LinkedBlockingQueue() }

    /** Enqueues a single LLSD event map onto [regionIndex]'s EventQueueGet stream. */
    fun enqueue(regionIndex: Int, event: Map<String, Any>) {
        if (closed.get()) return
        val _ = queueFor(regionIndex).offer(event)
    }

    /**
     * Drains queued events for [regionIndex]. When [waitTimeoutMs] > 0 and no event is immediately
     * queued, blocks until at least one event arrives, [waitTimeoutMs] elapses, or [close] is called.
     */
    fun pollEvents(regionIndex: Int, waitTimeoutMs: Long = 0L): List<Map<String, Any>> {
        if (closed.get()) return emptyList()
        val queue = queueFor(regionIndex)
        val events = ArrayList<Map<String, Any>>()
        val _ = queue.drainTo(events)
        if (events.isNotEmpty() || waitTimeoutMs <= 0L) {
            return events
        }
        val first = try {
            queue.poll(waitTimeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
        if (first != null && first !== SHUTDOWN_SENTINEL) {
            val _ = events.add(first)
            val _ = queue.drainTo(events)
        }
        return events.filter { it !== SHUTDOWN_SENTINEL }
    }

    /** Wakes any threads currently blocked in [pollEvents] and prevents further enqueues. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        for (queue in queuesByRegion.values) {
            val _ = queue.offer(SHUTDOWN_SENTINEL)
        }
    }

    companion object {
        private val SHUTDOWN_SENTINEL: Map<String, Any> = emptyMap()

        /** Encodes a 64-bit region handle into an 8-byte big-endian LLSD binary payload. */
        fun encodeRegionHandleBigEndian(regionHandle: Long): ByteArray = ByteBuffer.allocate(8)
            .order(ByteOrder.BIG_ENDIAN)
            .putLong(regionHandle)
            .array()

        /** Builds an `EnableSimulator` EventQueue LLSD event matching Second Life / OpenSim wire format. */
        fun enableSimulatorEvent(
            ipBytes: ByteArray,
            port: Int,
            regionHandle: Long,
            circuitCode: Int,
            regionSizeX: Int = 256,
            regionSizeY: Int = 256,
        ): Map<String, Any> = mapOf(
            "message" to "EnableSimulator",
            "body" to mapOf(
                "SimulatorInfo" to listOf(
                    mapOf(
                        "Handle" to encodeRegionHandleBigEndian(regionHandle),
                        "IP" to ipBytes.copyOf(),
                        "Port" to port,
                        "CircuitCode" to circuitCode,
                        "RegionSizeX" to regionSizeX,
                        "RegionSizeY" to regionSizeY,
                    ),
                ),
            ),
        )

        /** Builds a `CrossedRegion` EventQueue LLSD event matching Second Life / OpenSim wire format. */
        fun crossedRegionEvent(
            ipBytes: ByteArray,
            port: Int,
            seedCapability: String,
            position: Vec3 = Vec3(4f, 128f, 26f),
            lookAt: Vec3 = Vec3(1f, 0f, 0f),
            regionSizeX: Int = 256,
            regionSizeY: Int = 256,
        ): Map<String, Any> = mapOf(
            "message" to "CrossedRegion",
            "body" to mapOf(
                "RegionData" to listOf(
                    mapOf(
                        "SimIP" to ipBytes.copyOf(),
                        "SimPort" to port,
                        "SeedCapability" to seedCapability,
                        "RegionSizeX" to regionSizeX,
                        "RegionSizeY" to regionSizeY,
                    ),
                ),
                "Info" to listOf(
                    mapOf(
                        "Position" to listOf(position.x.toDouble(), position.y.toDouble(), position.z.toDouble()),
                        "LookAt" to listOf(lookAt.x.toDouble(), lookAt.y.toDouble(), lookAt.z.toDouble()),
                    ),
                ),
            ),
        )

        /** Encodes an EventQueueGet HTTP response body (`id` + `events`) as LLSD XML bytes. */
        fun encodeEventQueueResponse(pollId: Int, events: List<Map<String, Any>>): ByteArray = Llsd.toXml(mapOf("id" to pollId, "events" to events)).toByteArray(Charsets.UTF_8)
    }
}
