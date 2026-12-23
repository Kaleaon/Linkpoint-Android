package app.linkpoint.core.util

import java.text.Collator
import java.util.Locale

/**
 * Pure-JVM, locale-aware string collation helpers backed by [Collator] at [Collator.SECONDARY]
 * strength (case-insensitive, accent-aware ordering).
 *
 * [Collator] instances are mutable and not thread-safe, so [LocaleCollation] caches instances per
 * thread keyed by [Locale] via [ThreadLocal] instead of sharing them across threads, while
 * [newCollator] continues to return a fresh uncached instance for callers that need one. Every
 * function resolves [Locale.getDefault] at call time so runtime locale switches take effect
 * immediately.
 */
object LocaleCollation {
    private const val MAX_CACHED_LOCALES_PER_THREAD = 16

    private class ThreadCollatorCache {
        var lastLocale: Locale? = null
        var lastCollator: Collator? = null
        var byLocale: HashMap<Locale, Collator>? = null

        fun get(locale: Locale): Collator {
            if (locale == lastLocale) {
                lastCollator?.let { return it }
            }
            val map = byLocale ?: HashMap<Locale, Collator>(4).also { byLocale = it }
            var collator = map[locale]
            if (collator == null) {
                if (map.size >= MAX_CACHED_LOCALES_PER_THREAD) {
                    map.clear()
                }
                collator = newCollator(locale)
                map[locale] = collator
            }
            lastLocale = locale
            lastCollator = collator
            return collator
        }
    }

    private val threadCache: ThreadLocal<ThreadCollatorCache> = ThreadLocal.withInitial { ThreadCollatorCache() }

    private fun threadLocalCollator(locale: Locale): Collator = threadCache.get()!!.get(locale)

    /**
     * Creates a fresh [Collator] configured with [Collator.SECONDARY] strength for [locale].
     */
    fun newCollator(locale: Locale = Locale.getDefault()): Collator = Collator.getInstance(locale).apply {
        strength = Collator.SECONDARY
    }

    /**
     * Compares two non-null strings using [locale] collation rules at [Collator.SECONDARY] strength.
     *
     * Returns `0` when [a] and [b] compare equal under secondary strength so callers can apply
     * deterministic tie-breakers (such as UUID or exact string comparison).
     */
    fun compare(
        a: String,
        b: String,
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Int = compareWith(threadLocalCollator(locale), a, b, descending)

    /**
     * Compares two nullable strings using [locale] collation rules at [Collator.SECONDARY] strength,
     * trimming whitespace and always placing `null` or blank values last (regardless of [descending]).
     *
     * Returns `0` when both values are blank or compare equal under secondary strength so callers
     * can apply deterministic tie-breakers.
     */
    fun compareNullableBlankLast(
        a: String?,
        b: String?,
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Int = compareNullableBlankLastWith(threadLocalCollator(locale), a, b, descending)

    /**
     * Returns a single-sort-pass [Comparator] for non-null strings backed by a thread-local
     * [Collator] for [locale]. Do not share the returned [Comparator] concurrently across threads.
     */
    fun stringComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<String> {
        val collator = threadLocalCollator(locale)
        return Comparator { a, b -> compareWith(collator, a, b, descending) }
    }

    /**
     * Returns a single-sort-pass [Comparator] for nullable strings backed by a thread-local
     * [Collator] for [locale], trimming whitespace and always placing `null` or blank values last
     * (regardless of [descending]). Do not share the returned [Comparator] concurrently across threads.
     */
    fun nullableBlankLastComparator(
        locale: Locale = Locale.getDefault(),
        descending: Boolean = false,
    ): Comparator<String?> {
        val collator = threadLocalCollator(locale)
        return Comparator { a, b -> compareNullableBlankLastWith(collator, a, b, descending) }
    }

    private fun compareWith(
        collator: Collator,
        a: String,
        b: String,
        descending: Boolean,
    ): Int = if (descending) {
        collator.compare(b, a)
    } else {
        collator.compare(a, b)
    }

    private fun compareNullableBlankLastWith(
        collator: Collator,
        a: String?,
        b: String?,
        descending: Boolean,
    ): Int {
        val normA = a?.trim().orEmpty()
        val normB = b?.trim().orEmpty()
        val blankA = normA.isEmpty()
        val blankB = normB.isEmpty()
        if (blankA != blankB) return if (blankA) 1 else -1
        if (blankA) return 0
        return if (descending) {
            collator.compare(normB, normA)
        } else {
            collator.compare(normA, normB)
        }
    }
}
