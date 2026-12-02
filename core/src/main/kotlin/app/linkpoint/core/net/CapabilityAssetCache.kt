package app.linkpoint.core.net

import app.linkpoint.core.cache.DiskByteCache
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.completedValueOrNull(): T? =
    if (isCompleted && !isCancelled) getCompleted().getOrNull() else null

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.completedFailureOrNull(): Throwable? =
    if (isCompleted && !isCancelled) getCompleted().exceptionOrNull() else null

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <T> Deferred<Result<T>>.isCompletedSuccess(): Boolean =
    isCompleted && !isCancelled && getCompleted().isSuccess

internal fun capabilityAssetUrl(capabilityUrl: String, queryParam: String, id: UUID): String {
    val sep = if (capabilityUrl.contains('?')) '&' else '?'
    return "$capabilityUrl$sep$queryParam=$id"
}

/**
 * Session-scoped capability download gate and cache shared by `:core` asset fetchers.
 *
 * Each unique [UUID] is downloaded at most once per session (or loaded from [diskCache] when
 * present), gated by a [Semaphore] of [maxConcurrent] permits, with losing `putIfAbsent` race
 * jobs cancelled before starting.
 */
internal class CapabilityAssetCache<T>(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    private val queryParam: String,
    private val label: String,
    maxConcurrent: Int = 4,
    private val headers: Map<String, String> = emptyMap(),
    private val timeoutMs: Int = 60_000,
    private val dispatcher: CoroutineContext = EmptyCoroutineContext,
    private val diskCache: DiskByteCache? = null,
    private val cacheKeyPrefix: String = queryParam,
    private val decode: (ByteArray) -> T,
) {
    private val gate = Semaphore(maxConcurrent)
    private val cache = ConcurrentHashMap<UUID, Deferred<Result<T>>>()

    fun peek(id: UUID): T? = cache[id]?.completedValueOrNull()

    fun failure(id: UUID): Throwable? = cache[id]?.completedFailureOrNull()

    fun completedEntries(): Map<UUID, T> {
        val result = LinkedHashMap<UUID, T>()
        for ((id, deferred) in cache.entries) {
            val value = deferred.completedValueOrNull()
            if (value != null) result[id] = value
        }
        return result
    }

    fun release(id: UUID) {
        val d = cache[id] ?: return
        if (d.isCompletedSuccess()) cache.remove(id, d)
    }

    val pending: Int get() = cache.values.count { !it.isCompleted }

    fun request(id: UUID): Deferred<Result<T>>? {
        cache[id]?.let {
            it.start()
            return it
        }
        val cacheKey = "${cacheKeyPrefix}_$id"
        val cap = capability()
        if (cap == null && diskCache?.contains(cacheKey) != true) return null
        val job = scope.async(dispatcher, start = CoroutineStart.LAZY) {
            gate.withPermit {
                runCatching {
                    val body = diskCache?.get(cacheKey) ?: run {
                        val activeCap = cap ?: capability()
                            ?: throw IOException("No capability for $label $id")
                        val r = http.get(capabilityAssetUrl(activeCap, queryParam, id), headers, timeoutMs)
                        if (!r.ok) throw IOException("$label $id: HTTP ${r.status}")
                        diskCache?.put(cacheKey, r.body)
                        r.body
                    }
                    decode(body)
                }
            }
        }
        val prior = cache.putIfAbsent(id, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return prior
        }
        job.start()
        return job
    }

    fun clear() {
        cache.clear()
    }
}
