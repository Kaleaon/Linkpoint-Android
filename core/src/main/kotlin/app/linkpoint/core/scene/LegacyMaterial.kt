package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Legacy Blinn-Phong diffuse alpha modes (`LLMaterial::eDiffuseAlphaMode` / LSL
 * `PRIM_ALPHA_MODE_*`), decoded from the `RenderMaterials` capability.
 */
enum class LegacyAlphaMode(val wireValue: Int) {
    /** `PRIM_ALPHA_MODE_NONE` (0): ignore diffuse texture alpha channel. */
    NONE(0),
    /** `PRIM_ALPHA_MODE_BLEND` (1): standard alpha blending from diffuse alpha channel. */
    BLEND(1),
    /** `PRIM_ALPHA_MODE_MASK` (2): binary alpha cutout using `AlphaMaskCutoff / 255`. */
    MASK(2),
    /** `PRIM_ALPHA_MODE_EMISSIVE` (3): diffuse alpha channel drives emissive mask, not transparency. */
    EMISSIVE(3),
    ;

    companion object {
        fun fromWire(value: Int): LegacyAlphaMode = entries.firstOrNull { it.wireValue == value } ?: NONE

        fun fromLlsd(value: Any?): LegacyAlphaMode? = when (value) {
            is Number -> fromWire(value.toInt())
            is String -> when (value.uppercase()) {
                "NONE", "PRIM_ALPHA_MODE_NONE" -> NONE
                "BLEND", "PRIM_ALPHA_MODE_BLEND" -> BLEND
                "MASK", "PRIM_ALPHA_MODE_MASK" -> MASK
                "EMISSIVE", "PRIM_ALPHA_MODE_EMISSIVE" -> EMISSIVE
                else -> value.toIntOrNull()?.let(::fromWire)
            }
            else -> null
        }
    }
}

/**
 * Alpha-routing subset of a legacy Blinn-Phong material decoded from the simulator's
 * `RenderMaterials` capability. Full normal/specular shading is intentionally out of scope.
 */
data class LegacyMaterial(
    val diffuseAlphaMode: LegacyAlphaMode = LegacyAlphaMode.BLEND,
    /** Raw 0..255 cutoff from `AlphaMaskCutoff`. */
    val alphaMaskCutoff: Int = 0,
) {
    /** Normalized alpha mask threshold in `[0f, 1f]` (`alphaMaskCutoff / 255f`). */
    val normalizedAlphaCutoff: Float
        get() = alphaMaskCutoff.coerceIn(0, 255) / 255f

    /** Stable non-zero fingerprint so renderers detect async material arrival. */
    fun fingerprint(): Int = 31 * (diffuseAlphaMode.ordinal + 1) + alphaMaskCutoff.coerceIn(0, 255)
}

/**
 * Wire codec for the Second Life `RenderMaterials` capability (POST request of zlib-compressed
 * binary LLSD material IDs; response of LLSD XML or binary containing `"Zipped"` or an entry list).
 */
object LegacyMaterialCodec {
    private const val MAX_DECOMPRESSED_BYTES: Int = 4 * 1024 * 1024

    fun uuidToBytes(id: UUID): ByteArray {
        val out = ByteArray(16)
        val msb = id.mostSignificantBits
        val lsb = id.leastSignificantBits
        for (i in 0 until 8) out[i] = ((msb ushr (56 - i * 8)) and 0xFF).toByte()
        for (i in 0 until 8) out[8 + i] = ((lsb ushr (56 - i * 8)) and 0xFF).toByte()
        return out
    }

    fun bytesToUuid(bytes: ByteArray): UUID? {
        if (bytes.size != 16) return null
        var msb = 0L
        var lsb = 0L
        for (i in 0 until 8) msb = (msb shl 8) or (bytes[i].toLong() and 0xFF)
        for (i in 8 until 16) lsb = (lsb shl 8) or (bytes[i].toLong() and 0xFF)
        return UUID(msb, lsb)
    }

    /** Encode a `RenderMaterials` POST request body for the given legacy material IDs. */
    fun encodeRequest(ids: List<UUID>): ByteArray {
        val binaryIds = ids.map(::uuidToBytes)
        val zipped = zlibCompress(LlsdBinary.encode(binaryIds))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    /**
     * Decode a `RenderMaterials` LLSD response (XML or binary, with `"Zipped"` zlib payload or
     * direct uncompressed entry list) into a map of material hash [UUID] to [LegacyMaterial].
     */
    fun decodeResponse(bytes: ByteArray): Map<UUID, LegacyMaterial> {
        if (bytes.isEmpty()) return emptyMap()
        val root = parseLlsdAuto(bytes) ?: return emptyMap()
        val entries: List<*> = when (root) {
            is Map<*, *> -> {
                val zipped = root["Zipped"] as? ByteArray
                if (zipped != null) {
                    val inflated = zlibDecompress(zipped)
                    (parseLlsdAuto(inflated) as? List<*>) ?: emptyList<Any?>()
                } else if (root.containsKey("ID") && root.containsKey("Material")) {
                    listOf(root)
                } else {
                    emptyList<Any?>()
                }
            }
            is List<*> -> root
            else -> emptyList<Any?>()
        }
        val out = LinkedHashMap<UUID, LegacyMaterial>(entries.size)
        for (entry in entries) {
            val map = entry as? Map<*, *> ?: continue
            val id = parseId(map["ID"]) ?: continue
            val materialMap = map["Material"] as? Map<*, *> ?: continue
            out[id] = decodeMaterialMap(materialMap)
        }
        return out
    }

    /** Decode `DiffuseAlphaMode` and `AlphaMaskCutoff` from a single LLSD `Material` map. */
    fun decodeMaterialMap(map: Map<*, *>): LegacyMaterial {
        val mode = LegacyAlphaMode.fromLlsd(map["DiffuseAlphaMode"]) ?: LegacyAlphaMode.BLEND
        val cutoff = ((map["AlphaMaskCutoff"] as? Number)?.toInt() ?: 0).coerceIn(0, 255)
        return LegacyMaterial(diffuseAlphaMode = mode, alphaMaskCutoff = cutoff)
    }

    private fun parseId(raw: Any?): UUID? = when (raw) {
        is UUID -> raw
        is ByteArray -> bytesToUuid(raw)
        is String -> runCatching { UUID.fromString(raw) }.getOrNull()
        else -> null
    }

    private fun parseLlsdAuto(bytes: ByteArray): Any? {
        var i = 0
        while (i < bytes.size && (bytes[i] == ' '.code.toByte() || bytes[i] == '\n'.code.toByte() || bytes[i] == '\r'.code.toByte() || bytes[i] == '\t'.code.toByte())) {
            i++
        }
        if (i >= bytes.size) return null
        if (bytes[i] == '<'.code.toByte()) {
            val headLen = minOf(32, bytes.size - i)
            val head = String(bytes, i, headLen, Charsets.US_ASCII).lowercase()
            if (!head.contains("llsd/binary")) {
                return Llsd.parseXml(bytes)
            }
        }
        return LlsdBinary.parse(bytes, i).value
    }

    internal fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(maxOf(64, input.size))
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    internal fun zlibDecompress(input: ByteArray): ByteArray {
        val inflater = Inflater()
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(maxOf(64, input.size * 2))
            val buf = ByteArray(2048)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    require(total <= MAX_DECOMPRESSED_BYTES) { "RenderMaterials payload exceeds $MAX_DECOMPRESSED_BYTES bytes" }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}

/**
 * Bounded, request-deduplicating fetcher for legacy Blinn-Phong materials over the simulator's
 * `RenderMaterials` capability. Coalesces concurrent per-frame face requests into batched POSTs
 * so avatar streaming never stalls on per-face HTTP round trips.
 */
class LegacyMaterialFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    private val maxEntries: Int = DEFAULT_MAX_CACHE_ENTRIES,
    maxConcurrent: Int = 2,
    private val batchDelayMs: Long = 16L,
    private val maxBatchSize: Int = 64,
    private val dispatcher: CoroutineContext = EmptyCoroutineContext,
) {
    private data class CacheSlot(val material: LegacyMaterial?)

    private val lock = Any()
    private val generation = java.util.concurrent.atomic.AtomicLong(0L)
    private val lru = LinkedHashMap<UUID, CacheSlot>(128, 0.75f, true)
    private val inFlight = HashSet<UUID>()
    private val pendingQueue = LinkedHashSet<UUID>()
    private var flushScheduled = false
    private var drainJob: kotlinx.coroutines.Job? = null
    private val gate = Semaphore(maxConcurrent)

    /** Return the cached [LegacyMaterial] if available, or null if pending, absent, or unknown. */
    fun peek(id: UUID): LegacyMaterial? {
        if (id == FaceAppearance.NULL_ID) return null
        return synchronized(lock) { lru[id]?.material }
    }

    /** True while [id] is queued or actively being fetched from `RenderMaterials`. */
    fun isPending(id: UUID): Boolean {
        if (id == FaceAppearance.NULL_ID) return false
        return synchronized(lock) { id in inFlight }
    }

    /** Number of entries currently retained in the bounded LRU cache. */
    val cachedCount: Int
        get() = synchronized(lock) { lru.size }

    /**
     * Request [id] from `RenderMaterials` if not already cached or in-flight. Safe to call every
     * frame from render loops; duplicate requests are O(1) no-ops.
     */
    fun request(id: UUID) {
        if (id == FaceAppearance.NULL_ID) return
        if (capability() == null) return
        val shouldSchedule: Boolean
        val batchGen: Long
        synchronized(lock) {
            if (lru.containsKey(id) || id in inFlight) return
            batchGen = generation.get()
            inFlight.add(id)
            pendingQueue.add(id)
            if (!flushScheduled) {
                flushScheduled = true
                shouldSchedule = true
            } else {
                shouldSchedule = false
            }
        }
        if (shouldSchedule) {
            val job = scope.launch(dispatcher) {
                if (batchDelayMs > 0L) delay(batchDelayMs)
                drainBatches(batchGen)
            }
            synchronized(lock) {
                if (generation.get() == batchGen) {
                    drainJob = job
                } else {
                    job.cancel()
                }
            }
        }
    }

    private suspend fun drainBatches(batchGen: Long) {
        while (generation.get() == batchGen) {
            val batch: List<UUID> = synchronized(lock) {
                if (generation.get() != batchGen || pendingQueue.isEmpty()) {
                    if (generation.get() == batchGen) flushScheduled = false
                    return
                }
                val chunk = ArrayList<UUID>(minOf(pendingQueue.size, maxBatchSize))
                val it = pendingQueue.iterator()
                while (it.hasNext() && chunk.size < maxBatchSize) {
                    chunk.add(it.next())
                    it.remove()
                }
                chunk
            }
            val capUrl = capability()
            if (capUrl == null) {
                synchronized(lock) {
                    if (generation.get() == batchGen) {
                        inFlight.removeAll(batch.toSet())
                    }
                }
                continue
            }
            val decoded = gate.withPermit {
                if (generation.get() != batchGen) return
                runCatching {
                    val body = LegacyMaterialCodec.encodeRequest(batch)
                    val resp = http.post(
                        capUrl,
                        body,
                        "application/llsd+xml",
                        mapOf("Accept" to "application/llsd+xml"),
                        30_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                    if (!resp.ok) throw java.io.IOException("RenderMaterials HTTP ${resp.status}")
                    LegacyMaterialCodec.decodeResponse(resp.body)
                }.getOrNull()
            }
            synchronized(lock) {
                if (generation.get() != batchGen) return
                for (id in batch) {
                    inFlight.remove(id)
                    if (decoded != null) {
                        putBoundedLocked(id, CacheSlot(decoded[id]))
                    } else {
                        // Negative-cache failed requests for the session to avoid retry storms.
                        putBoundedLocked(id, CacheSlot(null))
                    }
                }
            }
        }
    }

    private fun putBoundedLocked(id: UUID, slot: CacheSlot) {
        if (maxEntries <= 0) return
        lru[id] = slot
        while (lru.size > maxEntries) {
            val oldestKey = lru.keys.firstOrNull() ?: break
            lru.remove(oldestKey)
        }
    }

    fun trimMemory() {
        synchronized(lock) {
            lru.clear()
        }
    }

    fun clear() {
        generation.incrementAndGet()
        val jobToCancel: kotlinx.coroutines.Job?
        synchronized(lock) {
            jobToCancel = drainJob
            drainJob = null
            lru.clear()
            inFlight.clear()
            pendingQueue.clear()
            flushScheduled = false
        }
        jobToCancel?.cancel()
    }

    companion object {
        const val DEFAULT_MAX_CACHE_ENTRIES: Int = 2048
    }
}
