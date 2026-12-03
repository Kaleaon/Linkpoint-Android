package app.linkpoint.core.cache

import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse

/**
 * Caching [Http] wrapper backed by a [DiskByteCache] for idempotent `GET` downloads.
 *
 * Stateful/real-time endpoints (login, EventQueueGet long-polls, ExtEnvironment parcel weather,
 * voice signaling, and any `POST` call) explicitly bypass the cache so live simulator state is
 * never served stale.
 */
class CachingHttp(
    private val delegate: Http,
    private val diskCache: DiskByteCache,
    private val keyPrefix: String = "http_get:",
    private val maxCacheableEntryBytes: Int = 32 * 1024 * 1024,
) : Http {

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse {
        val cacheable = isCacheableGet(url, headers)
        val cacheKey = "$keyPrefix$url"
        if (cacheable) {
            diskCache.get(cacheKey)?.let { cached ->
                return HttpResponse(200, cached)
            }
        }
        val response = delegate.get(url, headers, timeoutMs)
        if (cacheable && response.ok && response.body.isNotEmpty() && response.body.size <= maxCacheableEntryBytes) {
            diskCache.put(cacheKey, response.body)
        }
        return response
    }

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = delegate.post(url, body, contentType, headers, timeoutMs)

    override suspend fun put(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = delegate.put(url, body, contentType, headers, timeoutMs)

    override suspend fun delete(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = delegate.delete(url, headers, timeoutMs)

    override suspend fun request(
        method: String,
        url: String,
        body: ByteArray?,
        contentType: String?,
        headers: Map<String, String>,
        timeoutMs: Int,
    ): HttpResponse = when (method.uppercase()) {
        "GET" -> get(url, headers, timeoutMs)
        "POST" -> post(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs)
        "PUT" -> put(url, body ?: ByteArray(0), contentType ?: "application/octet-stream", headers, timeoutMs)
        "DELETE" -> delete(url, headers, timeoutMs)
        else -> delegate.request(method, url, body, contentType, headers, timeoutMs)
    }

    companion object {
        internal fun isCacheableGet(url: String, headers: Map<String, String>): Boolean {
            if (headers["Cache-Control"]?.contains("no-store", ignoreCase = true) == true) return false
            val lower = url.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
            // Never cache live grid RPCs, event queues, parcel weather, search, or voice caps.
            if ("eventqueue" in lower) return false
            if ("extenvironment" in lower) return false
            if ("parcel_id=" in lower && "environment" in lower) return false
            if ("get_grid_info" in lower) return false
            if ("voice" in lower && ("provision" in lower || "signal" in lower || "moderation" in lower)) return false
            return true
        }
    }
}
