package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight [Http] wrapper recording per-request latency samples for live capabilities
 * (`EventQueueGet`, `GetTexture`, `GetMesh2`/`GetMesh`, and `InventoryAPIv3`/`AIS3`).
 *
 * Capability URLs are matched verbatim (scheme preserved, never rewritten or upgraded) and can be
 * refreshed via [updateCapabilities] or subsequent seed capability responses across region changes.
 */
class CapabilityTimingHttp(
    private val delegate: Http,
    private val monotonicNs: () -> Long = System::nanoTime,
) : Http {
    val seedUrl = AtomicReference<String?>(null)
    val eventQueueUrl = AtomicReference<String?>(null)
    val getTextureUrl = AtomicReference<String?>(null)
    val getMesh2Url = AtomicReference<String?>(null)
    val ais3Url = AtomicReference<String?>(null)

    val eventQueueSamplesMs = CopyOnWriteArrayList<Long>()
    val eventQueueSamplesNs = CopyOnWriteArrayList<Long>()
    val getTextureSamplesMs = CopyOnWriteArrayList<Long>()
    val getMesh2SamplesMs = CopyOnWriteArrayList<Long>()
    val ais3SamplesMs = CopyOnWriteArrayList<Long>()

    /** Updates tracked capability URLs verbatim from the active region's capability map. */
    fun updateCapabilities(capabilities: Map<String, String>) {
        capabilities["EventQueueGet"]?.takeIf { it.isNotBlank() }?.let { eventQueueUrl.set(it) }
        capabilities["GetTexture"]?.takeIf { it.isNotBlank() }?.let { getTextureUrl.set(it) }
        (capabilities["GetMesh2"] ?: capabilities["GetMesh"])?.takeIf { it.isNotBlank() }?.let { getMesh2Url.set(it) }
        capabilities["InventoryAPIv3"]?.takeIf { it.isNotBlank() }?.let { ais3Url.set(it) }
    }

    private fun recordIfMatched(url: String, elapsedNs: Long) {
        val elapsedMs = LiveLatencyRecorder.nanosToSampleMs(elapsedNs)
        val eq = eventQueueUrl.get()
        if (eq != null && url.startsWith(eq)) {
            eventQueueSamplesMs += elapsedMs
            eventQueueSamplesNs += elapsedNs.coerceAtLeast(0L)
            return
        }
        val tex = getTextureUrl.get()
        if (tex != null && url.startsWith(tex)) {
            getTextureSamplesMs += elapsedMs
            return
        }
        val mesh = getMesh2Url.get()
        if (mesh != null && url.startsWith(mesh)) {
            getMesh2SamplesMs += elapsedMs
            return
        }
        val ais = ais3Url.get()
        if (ais != null && url.startsWith(ais)) {
            ais3SamplesMs += elapsedMs
        }
    }

    private fun captureCapabilitiesFromSeed(url: String, response: HttpResponse) {
        if (!response.ok || url != seedUrl.get()) return
        val map = runCatching { Llsd.parseXml(response.body).asLlsdMap() }.getOrNull() ?: return
        val stringCaps = LinkedHashMap<String, String>()
        for ((key, value) in map) {
            val capUrl = (value as? String)?.takeIf { it.isNotBlank() }
            if (capUrl != null) {
                stringCaps[key] = capUrl
            }
        }
        updateCapabilities(stringCaps)
    }

    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.get(url, headers, timeoutMs, maxResponseBytes)
        recordIfMatched(url, monotonicNs() - startNs)
        return response
    }

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
        val elapsedNs = monotonicNs() - startNs
        captureCapabilitiesFromSeed(url, response)
        // Exclude HTTP 499/502 idle EventQueueGet long-poll timeouts (~25-30s) from latency samples.
        if (response.ok) {
            recordIfMatched(url, elapsedNs)
        }
        return response
    }

    override suspend fun postWithQueuedHook(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
        onQueued: () -> Unit,
    ): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.postWithQueuedHook(url, body, contentType, headers, timeoutMs, maxResponseBytes, onQueued)
        val elapsedNs = monotonicNs() - startNs
        captureCapabilitiesFromSeed(url, response)
        if (response.ok) {
            recordIfMatched(url, elapsedNs)
        }
        return response
    }

    override suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.put(url, body, contentType, headers, timeoutMs, maxResponseBytes)
        recordIfMatched(url, monotonicNs() - startNs)
        return response
    }

    override suspend fun delete(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.delete(url, headers, timeoutMs, maxResponseBytes)
        recordIfMatched(url, monotonicNs() - startNs)
        return response
    }

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.request(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
        recordIfMatched(url, monotonicNs() - startNs)
        return response
    }

    override suspend fun requestNoRedirect(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        val startNs = monotonicNs()
        val response = delegate.requestNoRedirect(method, url, body, contentType, headers, timeoutMs, maxResponseBytes)
        recordIfMatched(url, monotonicNs() - startNs)
        return response
    }

    override fun evictIdleConnections() = delegate.evictIdleConnections()
}
