package app.linkpoint.core

/**
 * Thread-safe access-ordered LRU map with synchronized snapshot export so simulator packet
 * writers and UI readers never race on `LinkedHashMap` structural updates during `toMap()`.
 */
internal class SynchronizedLruMap<K, V>(
    maxEntries: Int,
) {
    private val lock = Any()

    @Volatile
    private var maxEntries: Int = maxEntries.coerceAtLeast(1)

    private val map = object : LinkedHashMap<K, V>(minOf(64, this.maxEntries.coerceAtLeast(16)), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > this@SynchronizedLruMap.maxEntries
    }

    val capacity: Int get() = maxEntries

    /** Update the maximum entry count in place and immediately evict oldest entries over the new cap. */
    fun updateMaxEntries(newMaxEntries: Int) {
        val clamped = newMaxEntries.coerceAtLeast(1)
        synchronized(lock) {
            maxEntries = clamped
            if (map.size > clamped) {
                val it = map.entries.iterator()
                while (map.size > clamped && it.hasNext()) {
                    val _ = it.next()
                    it.remove()
                }
            }
        }
    }

    val size: Int get() = synchronized(lock) { map.size }

    operator fun get(key: K): V? = synchronized(lock) { map[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) {
            val _ = map.put(key, value)
        }
    }

    fun put(key: K, value: V): V? = synchronized(lock) { map.put(key, value) }

    fun putIfAbsent(key: K, value: V): V? = synchronized(lock) { map.putIfAbsent(key, value) }

    fun putAll(from: Map<out K, V>) {
        synchronized(lock) { map.putAll(from) }
    }

    fun putAllIfChanged(from: Map<out K, V>): Boolean = synchronized(lock) {
        var changed = false
        for ((key, value) in from) {
            if (map[key] != value) {
                val _ = map.put(key, value)
                changed = true
            }
        }
        changed
    }

    fun containsKey(key: K): Boolean = synchronized(lock) { map.containsKey(key) }

    fun compute(key: K, remappingFunction: (K, V?) -> V?): V? = synchronized(lock) { map.compute(key, remappingFunction) }

    fun computeIfPresent(key: K, remappingFunction: (K, V) -> V?): V? = synchronized(lock) { map.computeIfPresent(key, remappingFunction) }

    fun remove(key: K): V? = synchronized(lock) { map.remove(key) }

    fun removeWhere(predicate: (K, V) -> Boolean): Boolean = synchronized(lock) {
        var removed = false
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (predicate(entry.key, entry.value)) {
                iterator.remove()
                removed = true
            }
        }
        removed
    }

    fun trimToSize(
        targetMaxEntries: Int,
        keepEntry: ((K, V) -> Boolean)? = null,
    ): Boolean = synchronized(lock) {
        val safeTarget = targetMaxEntries.coerceAtLeast(0)
        if (map.size <= safeTarget) return@synchronized false
        var removed = false
        val iterator = map.entries.iterator()
        while (iterator.hasNext() && map.size > safeTarget) {
            val entry = iterator.next()
            if (keepEntry != null && keepEntry(entry.key, entry.value)) continue
            iterator.remove()
            removed = true
        }
        removed
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    fun firstValueOrNull(predicate: (V) -> Boolean): V? = synchronized(lock) {
        map.values.firstOrNull(predicate)
    }

    fun toMap(): Map<K, V> = synchronized(lock) { LinkedHashMap(map) }
}

/**
 * Thread-safe access-ordered LRU set backed by a bounded [LinkedHashMap] with synchronized
 * snapshot export via [toSet].
 */
internal class SynchronizedLruSet<E>(
    maxEntries: Int,
) {
    private val lock = Any()

    @Volatile
    private var maxEntries: Int = maxEntries.coerceAtLeast(1)

    private val map = object : LinkedHashMap<E, Boolean>(minOf(64, this.maxEntries.coerceAtLeast(16)), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<E, Boolean>?): Boolean = size > this@SynchronizedLruSet.maxEntries
    }

    val capacity: Int get() = maxEntries

    /** Update the maximum entry count in place and immediately evict oldest entries over the new cap. */
    fun updateMaxEntries(newMaxEntries: Int) {
        val clamped = newMaxEntries.coerceAtLeast(1)
        synchronized(lock) {
            maxEntries = clamped
            if (map.size > clamped) {
                val it = map.entries.iterator()
                while (map.size > clamped && it.hasNext()) {
                    val _ = it.next()
                    it.remove()
                }
            }
        }
    }

    val size: Int get() = synchronized(lock) { map.size }

    fun add(element: E): Boolean = synchronized(lock) { map.put(element, true) == null }

    fun remove(element: E): Boolean = synchronized(lock) { map.remove(element) != null }

    operator fun contains(element: E): Boolean = synchronized(lock) { map.containsKey(element) }

    fun removeWhere(predicate: (E) -> Boolean): Boolean = synchronized(lock) {
        var removed = false
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (predicate(entry.key)) {
                iterator.remove()
                removed = true
            }
        }
        removed
    }

    fun trimToSize(
        targetMaxEntries: Int,
        keepEntry: ((E) -> Boolean)? = null,
    ): Boolean = synchronized(lock) {
        val safeTarget = targetMaxEntries.coerceAtLeast(0)
        if (map.size <= safeTarget) return@synchronized false
        var removed = false
        val iterator = map.entries.iterator()
        while (iterator.hasNext() && map.size > safeTarget) {
            val entry = iterator.next()
            if (keepEntry != null && keepEntry(entry.key)) continue
            iterator.remove()
            removed = true
        }
        removed
    }

    fun clear() {
        synchronized(lock) { map.clear() }
    }

    fun toSet(): Set<E> = synchronized(lock) { LinkedHashSet(map.keys) }
}

/**
 * Thread-safe bounded LRU [MutableSet] backed by [SynchronizedLruSet] with snapshot iteration so
 * concurrent readers never observe `ConcurrentModificationException`.
 */
internal class BoundedSynchronizedLruSet<E>(
    maxEntries: Int,
) : AbstractMutableSet<E>() {
    private val backing = SynchronizedLruSet<E>(maxEntries)

    val capacity: Int get() = backing.capacity

    override val size: Int get() = backing.size

    fun updateMaxEntries(newMaxEntries: Int) = backing.updateMaxEntries(newMaxEntries)

    fun removeWhere(predicate: (E) -> Boolean): Boolean = backing.removeWhere(predicate)

    fun trimToSize(
        targetMaxEntries: Int,
        keepEntry: ((E) -> Boolean)? = null,
    ): Boolean = backing.trimToSize(targetMaxEntries, keepEntry)

    override fun add(element: E): Boolean = backing.add(element)

    override fun remove(element: E): Boolean = backing.remove(element)

    override operator fun contains(element: E): Boolean = backing.contains(element)

    override fun clear() = backing.clear()

    override fun iterator(): MutableIterator<E> {
        val snapshot = backing.toSet().iterator()
        return object : MutableIterator<E> {
            private var last: E? = null
            private var hasLast = false

            override fun hasNext(): Boolean = snapshot.hasNext()

            override fun next(): E {
                val next = snapshot.next()
                last = next
                hasLast = true
                return next
            }

            override fun remove() {
                check(hasLast) { "next() has not been called" }
                val target = last
                hasLast = false
                if (target != null) {
                    val _ = backing.remove(target)
                }
            }
        }
    }
}
