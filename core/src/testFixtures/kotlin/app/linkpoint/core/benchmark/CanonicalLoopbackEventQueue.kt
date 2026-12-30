package app.linkpoint.core.benchmark

import app.linkpoint.core.scene.Vec3
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared thread-safe per-region EventQueue broker and LLSD event payload builder for
 * `:macrobenchmark` (`BenchmarkWorkloadServer`) and `:app` `androidTest`
 * (`AndroidLoopbackMultiRegionGrid`).
 *
 * Delivers queued server-pushed events (such as `EnableSimulator` and `CrossedRegion`)
 * immediately on `/eq` instead of returning empty arrays, while preserving fast first-poll
 * behavior and bounded long-poll waiting when idle.
 */
class CanonicalLoopbackEventQueue(
    private val idlePollTimeoutMs: Long = DEFAULT_IDLE_POLL_TIMEOUT_MS,
) {
    private val queuesByRegion = ConcurrentHashMap<Int, LinkedBlockingQueue<Map<String, Any>>>()
    private val pollsByRegion = ConcurrentHashMap<Int, AtomicInteger>()

    private fun queueFor(regionIndex: Int): LinkedBlockingQueue<Map<String, Any>> = queuesByRegion.computeIfAbsent(regionIndex) { LinkedBlockingQueue() }

    fun enqueue(regionIndex: Int, event: Map<String, Any>) {
        val _ = queueFor(regionIndex).offer(event)
    }

    fun pendingCount(regionIndex: Int): Int = queuesByRegion[regionIndex]?.size ?: 0

    fun pollCount(regionIndex: Int): Int = pollsByRegion[regionIndex]?.get() ?: 0

    /**
     * Polls `/eq` for [regionIndex] and returns the LLSD response map `{"id": ..., "events": [...]}`.
     *
     * Any already-queued events are drained and returned immediately without sleeping. When the
     * queue is empty, the first poll returns immediately so initial capability setup is non-blocking,
     * and subsequent polls block up to [idlePollTimeoutMs] (waking immediately when an event is
     * enqueued or [wakeAll] is invoked).
     */
    fun pollResponse(
        regionIndex: Int,
        isRunning: () -> Boolean = { true },
    ): Map<String, Any> {
        val pollIndex = pollsByRegion.computeIfAbsent(regionIndex) { AtomicInteger(0) }.getAndIncrement()
        val queue = queueFor(regionIndex)
        val events = ArrayList<Map<String, Any>>()
        val _ = queue.drainTo(events)
        if (events.isEmpty() && pollIndex > 0 && isRunning()) {
            val first = try {
                queue.poll(idlePollTimeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
            if (first != null && first !== WAKE_SENTINEL) {
                val _ = events.add(first)
                val _ = queue.drainTo(events)
            }
        }
        val filtered = events.filter { it !== WAKE_SENTINEL }
        return mapOf(
            "id" to (pollIndex + 1),
            "events" to filtered,
        )
    }

    /** Wakes any threads currently blocked in [pollResponse] so shutdown completes promptly. */
    fun wakeAll() {
        for (queue in queuesByRegion.values) {
            val _ = queue.offer(WAKE_SENTINEL)
        }
    }

    companion object {
        const val DEFAULT_IDLE_POLL_TIMEOUT_MS: Long = 2_500L
        private val WAKE_SENTINEL: Map<String, Any> = mapOf("__wake__" to true)

        fun regionHandleToBigEndianBytes(handle: Long): ByteArray = ByteArray(8) { index ->
            ((handle ushr ((7 - index) * 8)) and 0xFFL).toByte()
        }

        fun enableSimulatorEvent(
            ip: String,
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
                        "IP" to InetAddress.getByName(ip).address,
                        "Port" to port,
                        "Handle" to regionHandleToBigEndianBytes(regionHandle),
                        "CircuitCode" to circuitCode,
                        "RegionSizeX" to regionSizeX,
                        "RegionSizeY" to regionSizeY,
                    ),
                ),
            ),
        )

        fun crossedRegionEvent(
            ip: String,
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
                        "SimIP" to InetAddress.getByName(ip).address,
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
    }
}
