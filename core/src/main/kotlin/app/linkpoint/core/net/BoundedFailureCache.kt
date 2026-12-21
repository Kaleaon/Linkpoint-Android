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
) {
    private val ceiling: Int = maxEntries.coerceAtLeast(1)
    private val lock = Any()
    private val map = object : LinkedHashMap<K, FailureTombstone>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, FailureTombstone>?): Boolean = size > ceiling
    }

    val maxEntries: Int get() = ceiling
    val size: Int get() = synchronized(lock) { map.size }

    fun record(key: K, error: Throwable): FailureTombstone? {
        val tombstone = FailureTombstone.from(error) ?: return null
        synchronized(lock) {
            map[key] = tombstone
        }
        return tombstone
    }

    fun get(key: K): Throwable? = synchronized(lock) {
        map[key]?.toThrowable()
    }

    fun contains(key: K): Boolean = synchronized(lock) {
        map.containsKey(key)
    }

    fun firstMatching(predicate: (K) -> Boolean): Throwable? = synchronized(lock) {
        for ((k, v) in map.entries) {
            if (predicate(k)) return v.toThrowable()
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
    }
}
