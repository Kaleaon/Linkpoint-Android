package app.linkpoint.core.net

import app.linkpoint.core.image.J2kException
import kotlinx.coroutines.CancellationException
import java.io.IOException

internal enum class FailureKind {
    HTTP_STATUS,
    HTTP_RESPONSE_TOO_LARGE,
    ENDPOINT_BLOCKED,
    IO,
    J2K,
    ILLEGAL_ARGUMENT,
    ILLEGAL_STATE,
    OTHER,
}

/**
 * Lightweight, stackless failure record stored in [BoundedFailureCache].
 *
 * Preserves the failure type and message needed by `failure()` callers while discarding coroutine
 * state, cause chains, and full stack traces so failed asset fetches cannot pin heap memory.
 */
internal data class FailureTombstone(
    val kind: FailureKind,
    val message: String,
    val httpStatus: Int = 0,
    val maxBytes: Int = 0,
    val declaredLength: Long = -1L,
) {
    fun toThrowable(): Throwable {
        val error: Throwable = when (kind) {
            FailureKind.HTTP_STATUS -> HttpStatusException(httpStatus, message)
            FailureKind.HTTP_RESPONSE_TOO_LARGE -> HttpResponseTooLargeException(maxBytes, declaredLength, message)
            FailureKind.ENDPOINT_BLOCKED -> EndpointBlockedException(message)
            FailureKind.IO -> IOException(message)
            FailureKind.J2K -> J2kException(message)
            FailureKind.ILLEGAL_ARGUMENT -> IllegalArgumentException(message)
            FailureKind.ILLEGAL_STATE -> IllegalStateException(message)
            FailureKind.OTHER -> IOException(message)
        }
        error.stackTrace = EMPTY_STACK_TRACE
        return error
    }

    companion object {
        private val EMPTY_STACK_TRACE = emptyArray<StackTraceElement>()

        fun isCacheable(error: Throwable): Boolean = error !is CancellationException && error !is NoCapabilityException

        fun from(error: Throwable): FailureTombstone? {
            if (!isCacheable(error)) return null
            val msg = error.message ?: error.javaClass.simpleName
            return when (error) {
                is HttpStatusException -> FailureTombstone(
                    kind = FailureKind.HTTP_STATUS,
                    message = msg,
                    httpStatus = error.status,
                )

                is HttpResponseTooLargeException -> FailureTombstone(
                    kind = FailureKind.HTTP_RESPONSE_TOO_LARGE,
                    message = msg,
                    maxBytes = error.maxBytes,
                    declaredLength = error.declaredLength,
                )

                is EndpointBlockedException -> FailureTombstone(
                    kind = FailureKind.ENDPOINT_BLOCKED,
                    message = msg,
                )

                is IOException -> FailureTombstone(
                    kind = FailureKind.IO,
                    message = msg,
                )

                is J2kException -> FailureTombstone(
                    kind = FailureKind.J2K,
                    message = msg,
                )

                is IllegalArgumentException -> FailureTombstone(
                    kind = FailureKind.ILLEGAL_ARGUMENT,
                    message = msg,
                )

                is IllegalStateException -> FailureTombstone(
                    kind = FailureKind.ILLEGAL_STATE,
                    message = msg,
                )

                else -> FailureTombstone(
                    kind = FailureKind.OTHER,
                    message = msg,
                )
            }
        }
    }
}

/**
 * Thread-safe LRU cache of lightweight [FailureTombstone] records bounded by [maxEntries].
 *
 * Shared by `:core` asset fetchers so failed assets short-circuit repeated requests without
 * retaining completed failed `Deferred` jobs or full `Throwable` stack traces on the heap.
 */
internal class BoundedFailureCache<K : Any>(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
) {
    private class Entry(
        val tombstone: FailureTombstone,
        val failedAtMs: Long,
        val attempts: Int,
    )

    private val ceiling: Int = maxEntries.coerceAtLeast(1)
    private val lock = Any()
    private val map = object : LinkedHashMap<K, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry>?): Boolean = size > ceiling
    }

    val maxEntries: Int get() = ceiling
    val size: Int get() = synchronized(lock) { map.size }

    /**
     * Cooldown before a tombstoned failure may be retried: [retryAfterMs]
     * doubling per recorded attempt, capped at [MAX_RETRY_AFTER_MS] (the same
     * shape mesh downloads use). Tombstones used to never expire, so one
     * transient texture/mesh failure greyed the asset for the whole session;
     * region re-entry and the passage of the cooldown both allow a retry now.
     * The entry (and its attempt count) is retained while expired so repeated
     * failures keep backing off instead of resetting to the base delay.
     */
    internal fun cooldownMs(attempts: Int): Long {
        val base = retryAfterMs.coerceAtLeast(0L)
        if (base == 0L) return 0L
        val cap = maxOf(MAX_RETRY_AFTER_MS, base)
        val shift = (attempts - 1).coerceIn(0, 30)
        val factor = 1L shl shift
        return if (base > cap / factor) cap else (base * factor).coerceAtMost(cap)
    }

    private fun Entry.isCoolingDown(nowMs: Long): Boolean =
        nowMs - failedAtMs < cooldownMs(attempts)

    fun record(key: K, error: Throwable): FailureTombstone? {
        val tombstone = FailureTombstone.from(error) ?: return null
        synchronized(lock) {
            val prevAttempts = map[key]?.attempts ?: 0
            map[key] = Entry(tombstone, clock(), prevAttempts + 1)
        }
        return tombstone
    }

    /** The tombstoned failure while its cooldown is running, else null (retry allowed). */
    fun get(key: K): Throwable? = synchronized(lock) {
        map[key]?.takeIf { it.isCoolingDown(clock()) }?.tombstone?.toThrowable()
    }

    fun contains(key: K): Boolean = synchronized(lock) {
        map[key]?.isCoolingDown(clock()) == true
    }

    fun firstMatching(predicate: (K) -> Boolean): Throwable? = synchronized(lock) {
        val nowMs = clock()
        for ((k, v) in map.entries) {
            if (predicate(k) && v.isCoolingDown(nowMs)) return v.tombstone.toThrowable()
        }
        null
    }

    fun remove(key: K) {
        synchronized(lock) {
            val _ = map.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 512
        const val DEFAULT_RETRY_AFTER_MS: Long = 30_000L
        const val MAX_RETRY_AFTER_MS: Long = 300_000L
    }
}
